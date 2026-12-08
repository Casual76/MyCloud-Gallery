package dev.pampa.mycloudgallery.ai

import dev.pampa.mycloudgallery.core.ai.contract.TextReadingConsent
import dev.pampa.mycloudgallery.core.ai.contract.TextReadingState
import dev.pampa.mycloudgallery.core.ai.contract.TextReadingSwitch
import dev.pampa.mycloudgallery.core.common.files.StateFiles
import dev.pampa.mycloudgallery.core.personal.contract.TextReadingChoice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Cio' che questo dispositivo ricorda della lettura del testo fra un processo e l'altro (D41; Migrazione R35 Fase 5
 * `D-R35-1`), in un file di `noBackupFilesDir`:
 *
 * Con il passaggio al motore OCR 100% locale offline (Tesseract 5 `ita+eng`, zero Google/ML Kit, zero telemetria),
 * **il valore predefinito quando il file e' assente e' attivo in locale** (`OnForAccount(current)`, `excluded = false`,
 * `noticeVersion = current`). L'utente puo' comunque escludere questo dispositivo ("Non su questo dispositivo") o
 * spegnere la lettura per l'account per risparmiare CPU/batteria.
 */
class TextReadingMemory(
  private val file: File,
  /** La versione corrente delle informazioni locali; usata anche per testare gli aggiornamenti di versione (LT-3). */
  private val current: Int = TextReadingSwitch.CURRENT_TEXT_VERSION,
) {
  private val lock = Any()

  @Volatile var choice: TextReadingChoice = TextReadingChoice.OnForAccount(current)
    private set

  @Volatile var excluded: Boolean = false
    private set

  @Volatile var noticeVersion: Int = current
    private set

  /** La scelta di [choice] e' dell'utente, fatta qui, e il registro non l'ha ancora (vedi [AppTextReadingSwitch.syncPending]). */
  @Volatile var unsynced: Boolean = false
    private set

  /** Il file non dice cio' che la memoria sa (l'ultima scrittura o cancellazione non e' riuscita): si riprova alla prossima chiamata. */
  private var pending = false

  init {
    read()
  }

  fun state(): TextReadingState = stateFor(choice, excluded, noticeVersion)

  /** Lo stato di [choice], [excluded] e dell'avviso visto qui ([seen]) con [current]. */
  fun stateFor(choice: TextReadingChoice, excluded: Boolean, seen: Int): TextReadingState = stateOf(choice, excluded, seen, current)

  /** L'ultima scelta dell'account vista nel registro. Ignorata finche' una scelta fatta qui non e' arrivata al registro. */
  fun saveSeen(seen: TextReadingChoice) = update { if (!unsynced) choice = seen }

  /** Una scelta dell'utente, fatta qui: vale subito e resta finche' il registro non la raggiunge. */
  fun chooseLocally(chosen: TextReadingChoice) = update {
    choice = chosen
    unsynced = true
  }

  /** La scelta fatta qui e' nel registro: da adesso conta quello che dice il registro. */
  fun markSynced() = update { unsynced = false }

  fun setExcluded(value: Boolean) = update { excluded = value }

  /** La versione informativa [version] e' stata vista/confermata qui. */
  fun acceptNotice(version: Int) = update { noticeVersion = maxOf(noticeVersion, version) }

  /**
   * Dimentica tutto e toglie il file (azzeramento dei dati dell'account, AZ-2): il prossimo account riparte dai
   * valori predefiniti (OCR locale attivo, nessuna esclusione). Vero se il file non c'e' piu'.
   */
  fun reset(): Boolean = synchronized(lock) {
    choice = TextReadingChoice.OnForAccount(current)
    excluded = false
    noticeVersion = current
    unsynced = false
    val removed = StateFiles.delete(file)
    pending = !removed
    removed
  }

  private fun update(block: () -> Unit) = synchronized(lock) {
    val before = listOf(choice, excluded, noticeVersion, unsynced)
    block()
    // Si scrive solo se qualcosa e' cambiato: una chiamata che non cambia niente non fa rinascere un file tolto (I13).
    if (listOf(choice, excluded, noticeVersion, unsynced) != before || pending) write()
  }

  /** Tutto com'e' se il file non ci fosse: non c'e' niente da ricordare, e un file di soli default non si scrive. */
  private fun isDefault(): Boolean =
    choice == TextReadingChoice.OnForAccount(current) && !excluded && noticeVersion == current && !unsynced

  private fun write() {
    if (isDefault()) {
      pending = !StateFiles.delete(file)
      return
    }
    val version = (choice as? TextReadingChoice.OnForAccount)?.acceptedTextVersion ?: 0
    try {
      StateFiles.writeText(file, "$VERSION\n$version\n${if (excluded) 1 else 0}\n$noticeVersion\n${if (unsynced) 1 else 0}\n")
      pending = false
    } catch (_: IOException) {
      // Resta in memoria e si riprova alla prossima chiamata.
      pending = true
    }
  }

  private fun read() {
    if (!file.exists()) return
    // Il file di memoria esiste: in caso di I/O fallito, file incompleto, corrotto o formato sconosciuto fallisce
    // chiuso su Off (il default locale attivo vale solo quando il file e' assente).
    val lines = try {
      StateFiles.readLines(file)
    } catch (_: IOException) {
      null
    }
    if (lines == null || lines.size < 3) {
      failClosedOff()
      return
    }
    // Versione 1/2 (pre-R35, con ML Kit spento di default) e versione 3 (R35, Tesseract offline attivo di default).
    val format = lines.firstOrNull()
    val version = lines[1].toIntOrNull()
    if ((format != "1" && format != "2" && format != "3") || version == null) {
      failClosedOff()
      return
    }
    excluded = lines[2] == "1"
    val parsedNotice = if (format != "1" && lines.size >= 5) lines[3].toIntOrNull()?.coerceAtLeast(0) ?: 0 else 0
    val parsedUnsynced = if (format != "1" && lines.size >= 5) lines[4] == "1" else false
    if (format == "3") {
      choice = if (version > 0) TextReadingChoice.OnForAccount(version) else TextReadingChoice.Off
      noticeVersion = parsedNotice
      unsynced = parsedUnsynced
    } else {
      // Aggiornamento da installazione precedente (v1/v2, pre-R35): se il file esiste con version == 0 preserva
      // esplicitamente Off (anche se gia' sincronizzato con il registro, unsynced == false) cosi' al riavvio con
      // registro non disponibile non riaccende l'OCR contro la scelta dell'utente. Il default locale attivo vale
      // solo quando il file di memoria e' assente.
      choice = if (version > 0) TextReadingChoice.OnForAccount(version) else TextReadingChoice.Off
      noticeVersion = if (format == "1") version.coerceAtLeast(0) else parsedNotice
      unsynced = parsedUnsynced
    }
  }

  private fun failClosedOff() {
    choice = TextReadingChoice.Off
    noticeVersion = 0
    unsynced = false
  }

  companion object {
    const val FILE = "text-reading"
    private const val VERSION = "3"

    /**
     * Lo stato visto da QUESTO dispositivo. Nell'ordine:
     *  1. Se l'account l'ha spenta esplicitamente -> [TextReadingState.Off].
     *  2. Se questo dispositivo si e' escluso -> [TextReadingState.OnForAccount] con `thisDevice = false`.
     *  3. Se la versione accettata e' piu' vecchia di [current] -> [TextReadingState.OnForAccount] con `thisDevice = false`.
     *  4. Se [noticeVersion] e' minore della versione accettata -> [TextReadingState.AwaitingNotice].
     *  5. Altrimenti e' attiva qui (`thisDevice = true`).
     */
    fun stateOf(
      choice: TextReadingChoice,
      excluded: Boolean,
      noticeVersion: Int = Int.MAX_VALUE,
      current: Int = TextReadingSwitch.CURRENT_TEXT_VERSION,
    ): TextReadingState = when (choice) {
      TextReadingChoice.Off -> TextReadingState.Off
      is TextReadingChoice.OnForAccount -> when {
        excluded -> TextReadingState.OnForAccount(thisDevice = false)
        choice.acceptedTextVersion < current -> TextReadingState.OnForAccount(thisDevice = false)
        noticeVersion < choice.acceptedTextVersion -> TextReadingState.AwaitingNotice(choice.acceptedTextVersion)
        else -> TextReadingState.OnForAccount(thisDevice = true)
      }
    }
  }
}

/**
 * L'INTERRUTTORE DELLA LETTURA DEL TESTO (D41, Q13; Migrazione R35 Fase 5 `D-R35-1`) sopra l'impostazione personale
 * sincronizzata `text_reading` e l'esclusione locale di questo dispositivo. Con Tesseract 5 100% locale offline
 * non esiste piu' nessuna telemetria Google/DataTransport; [onRelease] rilascia subito il motore locale allo
 * spegnimento o all'esclusione di questo dispositivo.
 */
class AppTextReadingSwitch(
  scope: CoroutineScope,
  private val choice: StateFlow<TextReadingChoice?>,
  private val setChoice: suspend (TextReadingChoice) -> Boolean,
  private val memory: TextReadingMemory,
  private val onRelease: () -> Unit = {},
) : TextReadingSwitch {

  private val job = SupervisorJob(scope.coroutineContext[Job])
  private val own = CoroutineScope(scope.coroutineContext + job)

  private val excluded = MutableStateFlow(memory.excluded)
  private val disabling = MutableStateFlow(false)
  private val notice = MutableStateFlow(memory.noticeVersion)

  /** La scelta fatta qui e non ancora nel registro (null = niente in sospeso). */
  private val local = MutableStateFlow<TextReadingChoice?>(if (memory.unsynced) memory.choice else null)
  private val deliveryLock = Mutex()

  @Volatile private var stopped = false

  private fun compute(registry: TextReadingChoice?, pending: TextReadingChoice?, excludedHere: Boolean, seen: Int, off: Boolean): TextReadingState {
    if (stopped) return TextReadingState.Off
    if (off) return TextReadingState.Disabling
    return memory.stateFor(pending ?: registry ?: memory.choice, excludedHere, seen)
  }

  override fun currentState(): TextReadingState = compute(choice.value, local.value, excluded.value, notice.value, disabling.value)

  private val mutableState = MutableStateFlow(currentState())
  override val state: StateFlow<TextReadingState> = mutableState.asStateFlow()

  override val excludedHere: StateFlow<Boolean> = excluded.asStateFlow()

  private val pendingSync = MutableStateFlow(local.value != null)
  override val syncPending: StateFlow<Boolean> = pendingSync.asStateFlow()

  init {
    own.launch {
      combine(choice, local, excluded, notice, disabling) { registry, pending, ex, seen, off -> compute(registry, pending, ex, seen, off) }
        .collect { mutableState.value = it }
    }
    // Cio' che il registro dice si ricorda per l'avvio dopo (finche' non c'e' una scelta fatta qui che il registro non ha ancora).
    own.launch {
      choice.filterNotNull().collect { seen ->
        if (local.value == null) memory.saveSeen(seen) else deliver()
      }
    }
    // Ogni volta che "attiva qui" passa a falso il motore OCR locale si rilascia subito.
    own.launch {
      var wasActive = mutableState.value.activeHere
      mutableState.collect { s ->
        if (wasActive && !s.activeHere && s !is TextReadingState.Disabling) runCatching { onRelease() }
        wasActive = s.activeHere
      }
    }
  }

  override suspend fun enableForAccount(consent: TextReadingConsent) {
    memory.setExcluded(false)
    excluded.value = false
    memory.acceptNotice(consent.textVersion)
    notice.value = maxOf(notice.value, consent.textVersion)
    val account = local.value ?: choice.value ?: memory.choice
    if (account is TextReadingChoice.OnForAccount && account.acceptedTextVersion >= consent.textVersion) return
    chooseAndDeliver(TextReadingChoice.OnForAccount(consent.textVersion))
  }

  override suspend fun excludeThisDevice() {
    memory.setExcluded(true)
    excluded.value = true
    runCatching { onRelease() }
  }

  override suspend fun includeThisDevice() {
    memory.setExcluded(false)
    excluded.value = false
  }

  override suspend fun disable() {
    disabling.value = true
    try {
      choose(TextReadingChoice.Off)
      runCatching { onRelease() }
      deliver()
    } finally {
      disabling.value = false
    }
  }

  private suspend fun chooseAndDeliver(chosen: TextReadingChoice) {
    choose(chosen)
    deliver()
  }

  private fun choose(chosen: TextReadingChoice) {
    memory.chooseLocally(chosen)
    local.value = chosen
    pendingSync.value = true
  }

  /** Porta nel registro dei dati personali la scelta fatta qui, se il registro c'e'. Altrimenti resta in sospeso e riparte quando c'e'. */
  private suspend fun deliver() {
    deliveryLock.withLock {
      val wanted = local.value ?: return
      val delivered = try {
        setChoice(wanted)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        false
      }
      if (delivered && local.value == wanted) {
        memory.markSynced()
        local.value = null
        pendingSync.value = false
      }
    }
  }

  /** Ferma l'interruttore prima dell'azzeramento (I13): niente piu' emissioni che riscrivano `text-reading`. Lo stato resta spento. */
  fun stop() {
    stopped = true
    job.cancel()
    mutableState.value = TextReadingState.Off
  }

  /**
   * L'azzeramento dei dati dell'account (AZ-2): scelta, esclusione e file si dimenticano.
   * Se il file non si toglie lancia `IOException` **dopo** aver dimenticato la memoria (R11).
   */
  fun forget() {
    val removed = memory.reset()
    local.value = null
    excluded.value = false
    notice.value = memory.noticeVersion
    disabling.value = false
    pendingSync.value = false
    mutableState.value = if (stopped) TextReadingState.Off else currentState()
    if (!removed) throw IOException("file della lettura del testo non tolto")
  }
}
