package dev.pampa.mycloudgallery.feature.people.crops

import android.graphics.Bitmap
import dev.pampa.mycloudgallery.core.faces.contract.FaceCropGate
import dev.pampa.mycloudgallery.core.model.FaceLocator
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.people.contract.PeopleCrops
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Le copertine e i ritagli come li vuole la Fase 8 (docs/fase8-progetto.md D25, D28, §2.6 "Copertine e ritagli"): [source] ritaglia **al
 * momento** dalla migliore immagine gia' sul dispositivo (l'originale del telefono con la decodifica della sola regione, l'HQ della replica,
 * l'anteprima del buffer, la miniatura M); questa classe aggiunge le due regole che chi lega la porta deve rispettare:
 *
 *  1. **solo da un media mostrabile**: prima di ogni ritaglio (anche se l'immagine e' in cache) il cancello [gate] dice se il volto sta in un
 *     media che si puo' mostrare adesso. Un media nascosto un attimo fa non da' una copertina, e il suo ritaglio gia' in memoria non esce. WA-Fix-1
 *     (B4): un ritaglio appena fatto si ricontrolla col cancello intero **dopo** la decodifica (una foto nascosta mentre si decodificava non esce
 *     e non entra in cache);
 *  2. **mai su disco**: i ritagli stanno in una cache **in memoria** da [CACHE_BYTES] (LRU), che si svuota con [clear] (lo fa `:app` quando
 *     Persone si spegne o quando si cancella: una ragione di privacy) o con [trim] (a `onTrimMemory`: solo memoria). Nessun file, nessun database,
 *     nessun `cacheDir`.
 *
 * I6 (fase I, rifinitura, con la review CG-I1): **ogni svuotamento apre una generazione nuova**, e un ritaglio cominciato prima non rientra nella
 * cache svuotata. Se nel frattempo c'e' stata una **revoca** ([clear]) il ritaglio non torna nemmeno a chi l'aveva chiesto.
 *
 * Wave A4 (Audit P4 2.4):
 *  - **la cache prima delle letture ripetute**: un ritaglio in memoria ricorda le celle da cui era mostrabile, e al ritorno basta il percorso rapido del
 *    cancello ([FaceCropGate.stillShown]: l'istantanea della Libreria in memoria e **sempre** il filtro finale dei Nascosti) invece di rileggere le celle
 *    del volto e la Libreria visibile a ogni avatar. Se il percorso rapido non sa dire (celle uscite dall'istantanea, un media nascosto, Persone spenta)
 *    si rifa' il cancello intero, che decide; un cancello senza percorso rapido si chiede intero ogni volta, come prima;
 *  - **tetto piu' alto**: [CACHE_BYTES] (24 MB), [CACHE_BYTES_LOW] (12 MB) sui telefoni con poca memoria ([cacheBytesFor]);
 *  - **taglie a gradini** ([bucketOf]): un avatar da 132 px e uno da 144 px usano lo stesso ritaglio (192 px; i gradini sono 64, 96, 128, 192,
 *    256, 384, 512, 768, 1024, poi multipli di 256), invece di ritagliare e tenere in memoria una copia per ogni taglia in dp convertita in pixel.
 *
 * Le bitmap non vengono riciclate qui: possono essere ancora sullo schermo. Mai un ritaglio, un volto o un id nei log (D37).
 */
class GuardedPeopleCrops(
  private val source: PeopleCrops,
  private val gate: FaceCropGate,
  cacheBytes: Long = CACHE_BYTES,
) : PeopleCrops {

  /** Un ritaglio in cache e le celle da cui era mostrabile (null: il cancello non le dice). */
  private class Held(val bitmap: Bitmap, @Volatile var origins: Set<MediaId>?)

  private val cache: ByteLru<String, Held> = ByteLru(cacheBytes) { it.bitmap.allocationByteCount }

  /** Un ritaglio dato e le celle mostrabili da cui viene ([origins] null: il cancello non le dice). */
  class Shown(val bitmap: Bitmap, val origins: Set<MediaId>?) {
    override fun toString(): String = "Shown"
  }

  /** Il permesso del cancello: le celle mostrabili (null: mostrabile, celle non dette). */
  private class Pass(val cells: Set<MediaId>?)

  /** Tiene insieme la generazione, lo svuotamento e la pubblicazione nella cache. */
  private val lock = Any()

  /** Quante volte la cache e' stata svuotata ([trim] o [clear]); sotto [lock]. */
  private var generation = 0L

  private val producedCount = AtomicLong()

  override suspend fun crop(face: FaceLocator, sizePx: Int): Bitmap? = shown(face, sizePx)?.bitmap

  /**
   * Come [crop], ma con le celle mostrabili da cui viene il ritaglio (le Raccolte e la ricerca le tengono accanto al volto): una sola passata dal
   * cancello invece di due. La taglia si porta al gradino di [bucketOf]: la bitmap puo' essere un po' piu' grande di [sizePx] (chi la mostra la scala).
   */
  suspend fun shown(face: FaceLocator, sizePx: Int): Shown? {
    if (sizePx <= 0) return null
    val key = keyOf(face, bucketOf(sizePx))
    // Il segno delle revoche all'inizio: se cambia mentre il cancello o la sorgente lavorano, il ritaglio non vale piu'.
    val revocation = clearsFlow.value
    val held = cache.get(key)
    if (held != null) {
      // Gia' in memoria: il percorso rapido del cancello (mai senza il filtro finale dei Nascosti), o il cancello intero se non sa dire.
      val pass = confirm(face, held.origins)
      if (pass == null) {
        cache.remove(key)
        return null
      }
      if (clearsFlow.value != revocation) return null
      held.origins = pass.cells
      return Shown(held.bitmap, pass.cells)
    }
    val pass = admit(face)
    if (pass == null) {
      cache.remove(key)
      return null
    }
    // La generazione si legge sotto il lock prima di avviare la sorgente: uno svuotamento da qui in poi tiene il risultato fuori dalla cache.
    val startedIn = synchronized(lock) { generation }
    producedCount.incrementAndGet()
    val bitmap = source.crop(face, bucketOf(sizePx)) ?: return null
    // WA-Fix-1 (B4): la decodifica puo' durare (l'originale del telefono, la replica): la foto puo' essersi nascosta nel frattempo. Il cancello intero
    // si richiede **dopo**, prima di mettere il ritaglio in cache e prima di restituirlo; le celle che valgono sono quelle di adesso.
    val after = admit(face)
    if (after == null) {
      cache.remove(key)
      return null
    }
    synchronized(lock) {
      // Una revoca mentre la sorgente lavorava: il ritaglio non torna a nessuno e non entra in cache (la privacy prima del segnaposto).
      if (clearsFlow.value != revocation) return null
      // Uno svuotamento per memoria mentre la sorgente lavorava: il ritaglio vale (torna a chi l'ha chiesto) ma la cache liberata resta libera.
      if (generation == startedIn) cache.put(key, Held(bitmap, after.cells))
    }
    return Shown(bitmap, after.cells)
  }

  /** Il cancello intero: null se rifiuta. */
  private suspend fun admit(face: FaceLocator): Pass? {
    val cells = gate.shownCells(face) ?: return Pass(null)
    return if (cells.isEmpty()) null else Pass(cells)
  }

  /**
   * Per un ritaglio gia' in memoria: il percorso rapido con le celle note, il cancello intero se non ci sono o se non sa dire. WA-Fix-1 (B4): del percorso
   * rapido valgono solo le celle **note** (quelle da cui il ritaglio era mostrabile): una cella in piu' detta dal cancello non allarga mai il permesso.
   */
  private suspend fun confirm(face: FaceLocator, known: Set<MediaId>?): Pass? {
    if (!known.isNullOrEmpty()) {
      val still = gate.stillShown(face, known)?.filterTo(HashSet()) { it in known }
      if (!still.isNullOrEmpty()) return Pass(still)
    }
    return admit(face)
  }

  /**
   * Svuota la cache per una ragione di **privacy** (Persone spenta, cancellazione): cambia [clears], e chi tiene una copia dei ritagli (le Raccolte)
   * la butta. Un ritaglio in corso non esce.
   */
  fun clear() {
    synchronized(lock) {
      generation++
      cache.clear()
      clearsFlow.value = clearsFlow.value + 1
    }
  }

  /**
   * I6: svuota la cache **per memoria** (`onTrimMemory`) e apre una generazione nuova, senza cambiare [clears]. La privacy non c'entra: i ritagli gia'
   * dati restano validi (una foto nascosta li toglie gia' dalla vista, Persone spenta o la cancellazione passano da [clear]), quindi le Raccolte non
   * buttano e non rifanno i volti che hanno, e nessuno chiede ritagli per lo svuotamento.
   */
  fun trim() {
    synchronized(lock) {
      generation++
      cache.clear()
    }
  }

  private val clearsFlow = MutableStateFlow(0L)

  /**
   * CU-19 (fase H, giro 3): quante volte la cache e' stata svuotata per privacy. Chi tiene una copia dei ritagli fuori da qui (le righe delle
   * Raccolte) la butta quando cambia: una cancellazione o Persone spenta non passano dalla vista del catalogo.
   */
  val clears: StateFlow<Long> get() = clearsFlow

  /** Quanti byte di ritagli tiene in memoria adesso (per le prove: mai oltre il tetto). */
  val cachedBytes: Long get() = cache.weight

  /** I6: quante volte la sorgente ha cominciato un ritaglio (per le prove: uno svuotamento per memoria non fa ritagliare niente). */
  val produced: Long get() = producedCount.get()

  private fun keyOf(face: FaceLocator, bucketPx: Int): String = face.encode() + "@" + bucketPx

  companion object {
    /** D25, Wave A4 (Audit P4 2.4): 24 MB (erano 8: una pagina Persone e le Raccolte non ci stavano e si ritagliava di continuo). */
    const val CACHE_BYTES: Long = 24L * 1024 * 1024

    /** Wave A4: sui telefoni con poca memoria la meta', 12 MB. */
    const val CACHE_BYTES_LOW: Long = 12L * 1024 * 1024

    /** Wave A4: i gradini delle taglie (pixel), ognuno 1,33-1,5 volte il precedente: al peggio un ritaglio pesa 2,25 volte quello chiesto. */
    private val BUCKETS: IntArray = intArrayOf(64, 96, 128, 192, 256, 384, 512, 768, 1024)

    /** Oltre l'ultimo gradino, multipli di 256 px. */
    const val BUCKET_STEP: Int = 256

    /** Il tetto della cache per un telefono con poca memoria ([lowMemory]) o no. */
    fun cacheBytesFor(lowMemory: Boolean): Long = if (lowMemory) CACHE_BYTES_LOW else CACHE_BYTES

    /** Il gradino della taglia [sizePx]: il primo di [BUCKETS] che la contiene, oltre l'ultimo il multiplo di 256 px che la contiene. */
    fun bucketOf(sizePx: Int): Int {
      for (bucket in BUCKETS) if (sizePx <= bucket) return bucket
      return (sizePx + BUCKET_STEP - 1) / BUCKET_STEP * BUCKET_STEP
    }
  }
}
