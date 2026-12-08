package dev.pampa.mycloudgallery.core.backup.free

import dev.pampa.mycloudgallery.core.backup.contract.BackupClock
import dev.pampa.mycloudgallery.core.backup.contract.BackupFence
import dev.pampa.mycloudgallery.core.backup.contract.BackupGate
import dev.pampa.mycloudgallery.core.backup.contract.BackupGateState
import dev.pampa.mycloudgallery.core.backup.contract.BackupStore
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpace
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceBlock
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceItem
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceKind
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpacePlan
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRules
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunId
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.GuardReport
import dev.pampa.mycloudgallery.core.backup.contract.GuardScope
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmation
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmationCheck
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmationRules
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhonePlanHash
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRowNow
import dev.pampa.mycloudgallery.core.backup.contract.PrivateCopyGuardian
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.TrashBatch
import dev.pampa.mycloudgallery.core.backup.contract.TrashItem
import dev.pampa.mycloudgallery.core.backup.contract.TrashMode
import dev.pampa.mycloudgallery.core.backup.contract.TrashOutcome
import dev.pampa.mycloudgallery.core.backup.contract.VersionKeeper
import dev.pampa.mycloudgallery.core.backup.safety.NasRereader
import dev.pampa.mycloudgallery.core.backup.safety.Reread
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.NasAreaLookup
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * **"Libera spazio"** (Fase 5B, P9; `docs/fase5-progetto.md` §2.5, D21, D22, D31, E-B8, E-B9, E-B14, E-B22, E-S11, L39): l'unico flusso
 * dell'app che toglie copie dal telefono. **Nessun media lascia il telefono se la sua copia sul NAS non e' stata riletta per intero** (dal
 * backup, `verified_at`, o qui): un hash dell'indice non basta (F4-D8, L28).
 *
 * **Cantiere 4, decisione A2 di Alessio (`docs/decisioni.md` D21 aggiornata).** Fiducia piena nella verifica del backup: una copia privata con
 * `verified_at` il cui **timbro sul NAS e' ancora quello registrato** (dimensione, data, `fileId`, in blocco per cartella: [FolderStamps]) non si
 * rilegge. La rilettura completa (SHA-256) resta solo per una copia il cui timbro e' cambiato, per una copia senza `verified_at`, per le copie
 * appena fatte dal guardiano e per "Libera subito" (definitivo: niente cestino di Android a fare da rete). La rete di sicurezza del giro normale e'
 * il cestino di Android (30 giorni). La verifica **non scade piu'** (niente 6 ore, niente riavvio): ogni lotto si ricontrolla comunque subito
 * prima del dialogo (L39). Il piano e' **istantaneo**: domande in blocco al catalogo e al diario del backup, e "oggi" approssimato se il NAS non e'
 * ancora stato contattato (solo per i filtri di comodo "ultimi 30 giorni" e "piu' vecchi di un anno").
 *
 * I passi (uno per metodo del contratto [FreeSpace]):
 * 1. [plan]: dal **catalogo locale** ([FreeSpaceCatalog]) le copie del telefono liberabili, con gli esclusi per motivo ([FreeSpaceEvaluator]).
 *    Non legge il NAS (E-S11): il NAS fa solo da cancello, puo' togliere un elemento, mai aggiungerlo. Di default tutto il sicuro tranne
 *    gli ultimi 30 giorni (Q9);
 * 2. [verify]: la conferma ([PhoneConfirmation]) si controlla contro il piano che l'utente ha visto (impronta, 10 minuti, due tocchi per
 *    "Libera subito") e il giro prende solo i suoi elementi che il piano **ricalcolato adesso** ha ancora identici (LS-13: mai uno in piu');
 *    poi il giro si scrive nel diario ([FreeSpaceDiary]), con l'istante monotono e il conteggio dei riavvii (la validita');
 * 3. il guardiano ([PrivateCopyGuardian]) per i media con la sola copia comune (D9, E-B14); quelli che non riescono escono;
 * 4. la **verifica del giro** (A2): ogni copia privata da proteggere, verificata dal backup e con il timbro di adesso uguale a quello registrato
 *    ([FolderStamps]: un elenco per cartella), passa senza leggere un byte; le altre si rileggono per intero ([NasRereader]: SHA-256 adesso,
 *    timbro uguale prima e dopo) e lo SHA-256 letto va al catalogo ([FreeSpaceCatalog.markVerified], E-B8); una copia che non torna fa uscire
 *    l'elemento;
 * 5. [nextBatch]: **subito prima di ogni dialogo**, il timbro di ogni copia controllata (in blocco per cartella) e la riga del telefono (stessa riga, stesso
 *    timbro: un file modificato sul telefono e' una versione nuova, non al sicuro); un lotto di al massimo 2.000 elementi scritto nel diario
 *    come `IN_DIALOG` **prima** di arrivare alla UI;
 * 6. [recordOutcome]: cio' che Android ha confermato diventa `FREED` (il diario lo sa prima della lettura del telefono); un esito
 *    sconosciuto (app uccisa durante il dialogo) si risolve **solo con una prova**: la riga non c'e' piu' = liberata, c'e' = rimasta,
 *    altrimenti "in dubbio" finche' la lettura del telefono non lo dice. Mai un elemento dato per liberato senza prova.
 *
 * **La validita'** (A2, prima D21 e D31): un giro **non scade** (ne' dopo 6 ore ne' dopo un riavvio dell'app o del telefono): un media verificato con
 * il timbro invariato resta idoneo, e il controllo finale di ogni lotto (riga del telefono, timbro di ogni copia) vale comunque. L'orologio
 * monotono e il conteggio dei riavvii ([BootCounter]) servono solo a sapere se il dialogo di sistema di un processo morto puo' ancora rispondere
 * (D-10, [FreeSpaceRules.DIALOG_WINDOW_MS]). Un giro scritto da un diario che non conserva la riga del telefono non riprende dopo la morte del
 * processo (`EXPIRED`, si rifa' dal piano: adesso e' istantaneo).
 *
 * **Scritture sul telefono: nessuna.** Il telefono si legge soltanto ([PhoneBytes]); l'unico effetto e' un [TrashBatch] che la UI traduce nel
 * dialogo di sistema (`createTrashRequest`, o `createDeleteRequest` per "Libera subito"). **Sul NAS: solo letture** (il guardiano scrive
 * con le sue primitive in sola aggiunta).
 *
 * Nessuna eccezione per un errore del NAS o del telefono: il giro si ferma con il suo motivo. La morte del processo (un `Error`) non si
 * cattura mai: si riparte dal diario.
 */
class SafeFreeSpace(
  private val catalog: FreeSpaceCatalog,
  private val diary: FreeSpaceDiary,
  backupStore: BackupStore,
  versions: VersionKeeper,
  private val guardian: PrivateCopyGuardian,
  reader: NasMediaReader,
  private val phone: PhoneBytes,
  private val gate: BackupGate,
  private val clock: BackupClock,
  private val boot: BootCounter,
  /** L'account del dispositivo (proprietario dei media "miei"), null = nessuno. */
  private val account: () -> AccountId?,
  /** L'area privata del proprietario (`LocalDeviceProfile.privateShare`), null = nessuna. */
  private val privateShare: () -> String?,
  private val areas: () -> NasAreaLookup,
  /** D13: la recinzione del telefono (solo debug, account di prova); null = nessuna. */
  private val fence: BackupFence? = null,
  /** Android 11+: senza `createTrashRequest`/`createDeleteRequest` "Libera spazio" non esiste (D14). */
  private val systemDialogs: () -> Boolean = { true },
  /**
   * LS-11 della verifica funzionale 5B: l'ora del NAS vive solo in memoria e la mette la prima sessione SMB del processo. Senza, [verify] prova a
   * raggiungere il NAS (`:app`: una sessione sull'area privata, nessun file letto) prima di dire "il NAS non risponde": a casa, appena aperta
   * l'app, la verifica diceva "NAS non raggiungibile" solo perche' nessuno l'aveva ancora contattato.
   */
  private val reachNas: suspend () -> Unit = {},
  /** Il fuso per "oggi" (Q9); l'istante e' sempre l'ora del NAS. */
  private val zone: ZoneId = ZoneId.systemDefault(),
  /** Oggi, per i filtri "ultimi 30 giorni" e "piu' vecchi di un anno": dall'ora del NAS, mai dall'orologio del telefono. */
  private val today: () -> LocalDate? = { clock.nasNowMs()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } },
  purpose: Purpose = Purpose.BACKGROUND,
  private val pageSize: Int = DEFAULT_PAGE_SIZE,
  /**
   * Cantiere 4 (A2, piano istantaneo): un'ora **approssimata** (ms) per "oggi" quando l'ora del NAS non e' ancora nota (nessuna sessione in
   * questo processo). `:app` puo' passare l'ultima ora del NAS salvata o l'ora locale. Serve **solo** ai filtri di comodo del piano ("ultimi 30
   * giorni", "piu' vecchi di un anno"), mai a segnare una copia "verificata adesso" ne' a far partire un giro (che vuole l'ora del NAS, E-B9).
   * Senza, si usa l'ultima verifica del backup nel catalogo (un'ora del NAS gia' passata: i filtri sbagliano solo verso "resta sul telefono").
   */
  private val approxNasNowMs: () -> Long? = { null },
) : FreeSpace {

  init {
    require(pageSize > 0) { "Pagina fuori misura." }
  }

  private val mutex = Mutex()
  private val rules = FreeSpaceEvaluator(backupStore, versions)
  private val rereader = NasRereader(reader, purpose)

  /** A2: i timbri delle copie in blocco per cartella (verifica leggera e controllo finale prima di ogni dialogo). */
  private val folders = FolderStamps(reader, purpose)

  /**
   * I giri cominciati da questo processo e il loro inizio: senza il conteggio dei riavvii (o con un diario che non lo conserva) un dialogo di
   * sistema si sa aperto solo da qui (D-10).
   */
  private val liveRuns = HashMap<Long, FreeValidity>()

  /**
   * Cio' che questo processo ha scritto nel diario, per intero. Un diario che non conserva i campi facoltativi ([FreeItemRecord]: la riga e
   * il timbro del telefono, le copie rilette di tutte le versioni) li perde solo alla morte del processo: da li' il giro non va piu' avanti
   * (fallisce chiuso), ma la traccia delle righe consegnate ad Android resta.
   */
  private val written = HashMap<Long, HashMap<Int, FreeItemRecord>>()

  /** Perche' questo processo ha fermato un giro (un diario che non conserva il motivo lo perde solo alla morte del processo). */
  private val blockedRuns = HashMap<Long, FreeSpaceBlock>()

  /** Il lotto che questo processo ha consegnato alla UI e di cui aspetta la risposta, per giro. */
  private val pendingBatch = HashMap<Long, Int>()

  // --- 1. Il piano -------------------------------------------------------------------------------------------------------------

  /**
   * Il piano non tocca lo stato del motore (solo il catalogo locale): non aspetta una tappa di verifica in corso.
   *
   * D-10: chi chiede un piano e' l'utente, nella pagina dell'app. Il dialogo di sistema di un processo morto sta sopra l'app, nello stesso task:
   * se l'utente e' qui, quel dialogo non c'e' piu' e la sua risposta, se c'e' stata, e' gia' nel telefono. Prima del piano quindi gli esiti rimasti
   * in dubbio per un dialogo che poteva ancora rispondere si chiudono ([closeDeadDialogs]): la riga ancora sul telefono e' rimasta e si puo'
   * proporre di nuovo, quella sparita e' liberata.
   */
  override suspend fun plan(filter: FreeSpaceFilter, permanent: Boolean): FreeSpacePlan {
    closeDeadDialogs()
    return draft(filter, permanent, scene()).plan
  }

  /** D-10: gli esiti dei dialoghi dei processi morti, con il dialogo ormai chiuso. Solo se il lucchetto e' libero: il piano non aspetta. */
  private suspend fun closeDeadDialogs() {
    if (!mutex.tryLock()) return
    try {
      for (rec in diary.runsToSettle()) settleForeignDialog(rec, alsoInDoubt = true, dialogOver = true)
    } finally {
      mutex.unlock()
    }
  }

  /** Un elemento del piano con cio' che serve dopo (copie da rileggere, guardiano). */
  internal class DraftItem(val outcome: CopyOutcome.Ready) {
    val item: FreeSpaceItem get() = outcome.item
  }

  internal class Draft(val plan: FreeSpacePlan, val items: List<DraftItem>)

  /** Gli esiti delle regole per un media, prima dei filtri che dipendono da "oggi". */
  private class Seen(val id: MediaId, val localDay: Int?, val outcomes: List<CopyOutcome>)

  /**
   * Il piano di [filter] dal catalogo locale. **Istantaneo** (cantiere 4): il catalogo si scorre a pagine, il diario del backup si interroga una
   * volta sola ([OpenItems]) e "oggi" si decide dopo la scansione: dall'ora del NAS se c'e', altrimenti da un'ora approssimata ([approximateToday]),
   * cosi' all'apertura della pagina i GB liberabili ci sono subito invece di un piano vuoto ("tutto recente" senza l'ora del NAS).
   */
  private suspend fun draft(filter: FreeSpaceFilter, permanent: Boolean, scene: FreeSpaceScene): Draft {
    val items = ArrayList<DraftItem>()
    val excluded = LinkedHashMap<FreeSpaceExclusion, Int>()
    fun skip(reason: FreeSpaceExclusion) {
      excluded[reason] = (excluded[reason] ?: 0) + 1
    }
    val handed = diary.handedPhoneLocations()
    val open = rules.openItems()
    val seen = ArrayList<Seen>()
    var latestVerified: Long? = null

    suspend fun consider(fm: FreeSpaceMedia) {
      if (filter.kind == FreeSpaceKind.VIDEOS_ONLY && !fm.media.kind.isVideo) return
      for (loc in fm.media.locations) {
        val at = loc.verifiedAtMillis ?: continue
        latestVerified = maxOf(latestVerified ?: at, at)
      }
      // Le regole senza il filtro "ultimi giorni": quello (e "piu' vecchi di un anno") dipende da "oggi", che si decide dopo la scansione.
      seen += Seen(fm.id, fm.localDay, rules.evaluate(fm, scene, excludeRecentDays = 0, open = open))
    }

    val selection = filter.selection
    if (selection != null) {
      // La scelta dell'utente: al massimo quei media (un alias o un gruppo non allargano mai la scelta, I9 della revisione 5A).
      val found = catalog.media(selection).filter { it.id in selection }
      repeat(selection.size - found.map { it.id }.toSet().size) { skip(FreeSpaceExclusion.GONE_FROM_PHONE) }
      for (fm in found.sortedWith(NEWEST_FIRST)) consider(fm)
    } else {
      var after: FreeSpaceCursor? = null
      while (true) {
        val page = catalog.phoneMedia(after, pageSize)
        for (fm in page) consider(fm)
        if (page.size < pageSize) break
        val next = FreeSpaceCursor(page.last().sortTime, page.last().id)
        if (next == after) break
        after = next
      }
    }

    val today = scene.today ?: approximateToday(latestVerified)
    val guardedMedia = HashSet<MediaId>()
    var guardBytes = 0L
    for (media in seen) {
      if (filter.kind == FreeSpaceKind.OLDER_THAN_A_YEAR && !FreeSpaceEvaluator.isOlderThanAYear(media.localDay, today)) continue
      // Un media scelto dall'utente senza una copia sul telefono: non c'e' niente da liberare, e lo si dice.
      if (media.outcomes.isEmpty() && selection != null) skip(FreeSpaceExclusion.GONE_FROM_PHONE)
      for (outcome in media.outcomes) {
        when (outcome) {
          is CopyOutcome.Excluded -> skip(outcome.reason)
          is CopyOutcome.Ready -> {
            if (FreeSpaceEvaluator.isRecent(media.localDay, filter.excludeRecentDays, today)) {
              skip(FreeSpaceExclusion.RECENT)
              continue
            }
            // Gia' consegnata ad Android in un altro giro (dialogo aperto, esito in dubbio): non due volte. LS-12: con il suo motivo.
            if (outcome.phoneLocation in handed) {
              skip(FreeSpaceExclusion.AWAITING_PHONE)
              continue
            }
            if (outcome.guardVersions.isNotEmpty() && media.id !in guardedMedia) {
              // D9: il guardiano di un giro copia al massimo 20 GB; un solo media piu' grande parte da solo.
              if (guardBytes > 0 && guardBytes + outcome.guardBytes > FreeSpaceRules.GUARD_MAX_BYTES) {
                skip(if (outcome.item.versionId in outcome.guardVersions) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE)
                continue
              }
              guardedMedia += media.id
              guardBytes += outcome.guardBytes
            }
            items += DraftItem(outcome)
          }
        }
      }
    }
    val plan = FreeSpacePlan(
      filter = filter,
      permanent = permanent,
      items = items.map { it.item },
      excluded = excluded,
      needsGuardian = items.count { it.outcome.guardVersions.isNotEmpty() },
    )
    return Draft(plan, items)
  }

  /**
   * Cantiere 4 (A2): "oggi" quando l'ora del NAS non e' ancora nota. Prima l'ora approssimata di `:app` ([approxNasNowMs]); poi l'ultima verifica
   * del backup vista nel catalogo ([latestVerifiedNasMs], un'ora del NAS gia' passata: un "oggi" un po' indietro tiene sul telefono qualche media
   * in piu', mai uno in meno). Null = nessuna delle due: ogni media datato conta come recente (fallire chiusi, come prima).
   */
  private fun approximateToday(latestVerifiedNasMs: Long?): LocalDate? =
    (approxNasNowMs() ?: latestVerifiedNasMs)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

  // --- 2. La conferma, il giro, il guardiano e la verifica ------------------------------------------------------------------

  override suspend fun verify(plan: FreeSpacePlan, confirmation: PhoneConfirmation, budget: Duration): FreeSpaceRun {
    val deadline = deadlineOf(budget)
    // LS-11: senza l'ora del NAS (nessuna sessione ancora in questo processo) si prova a raggiungerlo, fuori dal lucchetto.
    if (clock.nasNowMs() == null) reachNasQuietly()
    return when (val begun = mutex.withLock { begin(plan, confirmation) }) {
      is Begun.Refused -> begun.run
      is Begun.Started -> drive(begun.rec.id, deadline) { unknownRun(begun.rec.id, begun.rec.planHash, begun.rec.permanent) }
    }
  }

  /** Com'e' andato l'inizio di un giro. */
  private sealed interface Begun {
    class Started(val rec: FreeRunRecord) : Begun

    /** Il giro non parte: e' nel diario, bloccato con il suo motivo. */
    class Refused(val run: FreeSpaceRun) : Begun
  }

  /**
   * La conferma e il giro, sotto il lucchetto.
   *
   * **LS-13 della verifica funzionale 5B.** La conferma vale per il piano **che l'utente ha visto** ([plan]: impronta, 10 minuti, due tocchi per
   * "Libera subito"), e il giro prende solo gli elementi di quel piano che il piano **ricalcolato adesso** ha ancora **identici** (stesso media,
   * versione, riga, dimensione e copia decisa): un elemento diventato al sicuro dopo il foglio non entra mai (la lista non cresce), uno cambiato o
   * uscito resta sul telefono. Prima ogni differenza rifiutava la conferma: durante il primo backup, con media che diventano al sicuro ogni
   * minuto, "Qualcosa e' cambiato" a ogni tentativo. La sicurezza non cambia: ogni elemento del giro e' stato confermato dall'utente **e** passa
   * le regole adesso, e poi la verifica sul momento lo rilegge per intero.
   */
  private suspend fun begin(plan: FreeSpacePlan, confirmation: PhoneConfirmation): Begun {
    val startedAt = clock.monotonicMs()
    if (!systemDialogs()) return Begun.Refused(blockedRun(plan, FreeSpaceBlock.NO_SYSTEM_DIALOG))
    val scene = scene()
    blockOf(scene)?.let { return Begun.Refused(blockedRun(plan, it)) }
    // E-B9: senza l'ora del NAS nessuna sessione l'ha mai raggiunto, e una copia non si segna "verificata adesso".
    if (clock.nasNowMs() == null) return Begun.Refused(blockedRun(plan, FreeSpaceBlock.NAS_UNREACHABLE))
    if (PhoneConfirmationRules.check(plan, confirmation, startedAt) != PhoneConfirmationCheck.Valid) {
      return Begun.Refused(blockedRun(plan, FreeSpaceBlock.CONFIRMATION_REJECTED))
    }
    val fresh = draft(plan.filter, plan.permanent, scene)
    val confirmed = plan.items.mapTo(HashSet(), ::keyOf)
    val kept = fresh.items.filter { keyOf(it.item) in confirmed }
    val records = kept.mapIndexed { index, d ->
      val o = d.outcome
      FreeItemRecord(
        index = index,
        state = if (o.guardVersions.isEmpty()) FreeItemState.PLANNED else FreeItemState.GUARD,
        mediaId = o.item.mediaId,
        versionId = o.item.versionId,
        phoneLocation = o.phoneLocation,
        phone = o.item.phone,
        phoneStamp = o.phoneStamp,
        mime = o.item.mime,
        size = o.item.size,
        needsGuardian = o.guardVersions.isNotEmpty(),
        plannedCopy = o.item.safeCopy,
      )
    }
    val state = when {
      records.isEmpty() -> FreeSpaceRunState.DONE
      records.any { it.state == FreeItemState.GUARD } -> FreeSpaceRunState.GUARDING
      else -> FreeSpaceRunState.VERIFYING
    }
    // Un giro alla volta: uno ancora aperto (un foglio di ieri, un doppio tocco) si chiude. Un suo lotto gia' nel dialogo resta tracciato:
    // la risposta si registra lo stesso, o la risolve la prova del telefono.
    for (old in diary.openRuns()) end(old, FreeSpaceRunState.EXPIRED)
    val validity = FreeValidity(startedAt, boot.current())
    // L'impronta del giro e' quella del piano confermato (LS-13): e' cio' che l'utente ha visto.
    val created = diary.create(
      NewFreeRun(state, plan.filter.kind, plan.filter.excludeRecentDays, plan.permanent, plan.hash, validity),
      records,
    )
    liveRuns[created.id.value] = validity
    remember(created.id, records)
    return Begun.Started(created)
  }

  override suspend fun resume(run: FreeSpaceRun, budget: Duration): FreeSpaceRun =
    drive(run.id, deadlineOf(budget)) { unknownRun(run.id, run.planHash, run.permanent) }

  /**
   * LS-2 della verifica funzionale 5B: il giro rimasto aperto (l'ultimo non finito), da riprendere all'apertura della pagina o dal lavoro avviato
   * dall'utente dopo la morte del processo. A2 (cantiere 4): **non scade** ne' dopo 6 ore ne' dopo un riavvio; ogni lotto si ricontrolla prima del
   * dialogo. Un giro che il diario non sa riprendere (la riga del telefono non conservata) si chiude qui (`EXPIRED`) e si rifa' dal piano.
   * Null = nessun giro aperto.
   */
  suspend fun active(): FreeSpaceRun? = mutex.withLock {
    val rec = diary.openRuns().lastOrNull() ?: return@withLock null
    runOf(checked(rec))
  }

  /**
   * LS-2: "Annulla" durante la verifica. Il giro si chiude (`CANCELLED`) e non si riprende piu' (ne' dalla pagina ne' dal lavoro): prima
   * restava aperto nel diario. Un suo lotto gia' consegnato ad Android resta tracciato. Null = giro sconosciuto.
   */
  suspend fun abandon(id: FreeSpaceRunId): FreeSpaceRun? = mutex.withLock {
    val rec = diary.run(id) ?: return@withLock null
    runOf(if (rec.state.terminal) rec else end(rec, FreeSpaceRunState.CANCELLED))
  }

  /** LS-13: cio' che rende "lo stesso" un elemento fra il piano confermato e quello di adesso (i campi dell'impronta del piano). */
  private data class ItemKey(
    val mediaId: MediaId,
    val versionId: dev.pampa.mycloudgallery.core.model.VersionId,
    val volume: String,
    val mediaStoreId: Long,
    val mediaStoreVersion: String,
    val size: Long,
    val copySize: Long?,
    val copyModifiedAt: Long?,
    val copyFileId: Long?,
  )

  private fun keyOf(item: FreeSpaceItem): ItemKey = ItemKey(
    item.mediaId, item.versionId, item.phone.volume, item.phone.mediaStoreId, item.phone.mediaStoreVersion, item.size,
    item.safeCopy?.size, item.safeCopy?.modifiedAtMillis, item.safeCopy?.fileId,
  )

  private fun deadlineOf(budget: Duration): Long = clock.monotonicMs() + budget.inWholeMilliseconds.coerceAtLeast(0)

  /** LS-11: una sessione del NAS (l'ora del NAS); un errore non esce di qui: senza l'ora, il giro dira' "il NAS non risponde". */
  private suspend fun reachNasQuietly() {
    try {
      reachNas()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Resta senza l'ora del NAS: [begin] lo dice.
    }
  }

  /**
   * Porta avanti il giro [id] fino a [deadline]: guardiano, poi verifica. Restituisce il giro com'e' ([unknown] se il diario non lo conosce).
   *
   * **LS-8 della verifica funzionale 5B.** Il guardiano aspetta il turno del backup (uno alla volta con il motore) e scrive le copie private:
   * gira **fuori** dal lucchetto di "Libera spazio". Prima lo teneva per tutta l'attesa (fino a 15 minuti con "Fai ora" in corso): intanto
   * `settle()` dopo la lettura del telefono, i lotti e "Annulla" aspettavano. Dopo, il giro si rilegge dal diario: se nel frattempo e' finito
   * (un giro nuovo, "Annulla") non si va avanti.
   */
  private suspend fun drive(id: FreeSpaceRunId, deadline: Long, unknown: () -> FreeSpaceRun): FreeSpaceRun {
    val waiting = mutex.withLock {
      val rec = checked(diary.run(id) ?: return unknown())
      if (rec.state != FreeSpaceRunState.GUARDING) return verifyNow(rec, deadline)
      itemsOf(rec.id).filter { it.state == FreeItemState.GUARD }
    }
    var report: GuardReport? = null
    if (waiting.isNotEmpty()) {
      val left = deadline - clock.monotonicMs()
      if (left <= 0) return mutex.withLock { runOf(diary.run(id) ?: return unknown()) }
      report = guardian.ensure(GuardScope.Media(waiting.mapTo(LinkedHashSet()) { it.mediaId }), left.milliseconds)
    }
    return mutex.withLock {
      var rec = diary.run(id) ?: return unknown()
      if (rec.state == FreeSpaceRunState.GUARDING) rec = guardStep(rec, report)
      verifyNow(rec, deadline)
    }
  }

  /**
   * Il giro com'e' prima di lavorarci: gli esiti di un processo morto, il cancello. A2: niente scadenza a 6 ore ne' dopo un riavvio; solo un giro
   * i cui elementi da consegnare non hanno piu' la riga del telefono (un diario che non la conserva, dopo la morte del processo) si chiude: nessun
   * suo elemento potrebbe passare il controllo finale.
   */
  private suspend fun checked(start: FreeRunRecord): FreeRunRecord {
    val rec = settleForeignDialog(start)
    if (rec.state.terminal) return rec
    if (expired(rec) || !resumable(rec)) return end(rec, FreeSpaceRunState.EXPIRED)
    blockOf(scene())?.let { return end(rec, FreeSpaceRunState.BLOCKED, it) }
    return rec
  }

  /** Ogni elemento ancora da consegnare sa la sua riga del telefono e il suo timbro (il controllo finale li vuole). */
  private suspend fun resumable(rec: FreeRunRecord): Boolean = itemsOf(rec.id).all { item ->
    when (item.state) {
      FreeItemState.GUARD, FreeItemState.PLANNED, FreeItemState.VERIFIED -> item.phone != null && item.phoneStamp != null
      else -> true
    }
  }

  /** La verifica sul momento, se il giro e' a quel punto; poi il giro com'e'. */
  private suspend fun verifyNow(rec: FreeRunRecord, deadline: Long): FreeSpaceRun =
    runOf(if (rec.state == FreeSpaceRunState.VERIFYING) verifyStep(rec, deadline) else rec)

  /**
   * 3. Il guardiano (D9, E-B14) ha lavorato ([report], null = niente da fare): ogni elemento che aspettava si rivaluta dal catalogo; chi non ha
   * ancora la copia privata esce.
   */
  private suspend fun guardStep(rec: FreeRunRecord, report: GuardReport?): FreeRunRecord {
    when (report?.stoppedBy) {
      // La tappa e' finita (o il turno del backup non si e' liberato): il guardiano riprende dal suo diario alla prossima.
      RunStop.BUDGET -> return rec
      RunStop.NAS -> return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
      // Finito, o il cancello non lo lascia scrivere (pausa, sola lettura): conta cio' che c'e' adesso nel catalogo.
      else -> Unit
    }
    val waiting = itemsOf(rec.id).filter { it.state == FreeItemState.GUARD }
    val scene = scene()
    val facts = catalog.media(waiting.map { it.mediaId }.toSet()).associateBy { it.id }
    val changed = waiting.map { item ->
      val ready = outcomeFor(item, facts[item.mediaId], scene)
      when {
        ready is CopyOutcome.Excluded -> item.dropped(ready.reason)
        ready !is CopyOutcome.Ready -> item.dropped(FreeSpaceExclusion.GONE_FROM_PHONE)
        !sameItem(item, ready) -> item.dropped(FreeSpaceExclusion.NOT_VERIFIED)
        // Il guardiano non ha fatto la copia privata: l'elemento resta sul telefono.
        ready.guardVersions.isNotEmpty() ->
          item.dropped(if (item.versionId in ready.guardVersions) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE)
        else -> item.copy(state = FreeItemState.PLANNED)
      }
    }
    val next = rec.copy(state = FreeSpaceRunState.VERIFYING)
    write(next, changed)
    return next
  }

  /** L'esito di una rilettura per la verifica sul momento. */
  private sealed interface CheckResult {
    class Passed(val check: FreeCheck) : CheckResult

    data object Failed : CheckResult

    data object NasDown : CheckResult
  }

  /**
   * 4. La verifica del giro (A2, cantiere 4). Le regole di nuovo, dal catalogo di adesso, con **una** domanda per tutti gli elementi; poi i timbri
   * delle copie fidate in blocco per cartella ([FolderStamps], nessun byte letto); la rilettura completa solo dove serve ([needsReread], timbro
   * cambiato). Ogni elemento si scrive nel diario appena deciso.
   */
  private suspend fun verifyStep(rec: FreeRunRecord, deadline: Long): FreeRunRecord {
    val items = itemsOf(rec.id)
    // Le copie gia' controllate in questo giro (altre copie del telefono dello stesso media, E-L3) non si ricontrollano.
    val cache = HashMap<LocationId, CheckResult>()
    for (done in items) {
      if (done.state != FreeItemState.VERIFIED) continue
      done.checks.orEmpty().forEach { cache[it.location] = CheckResult.Passed(it) }
    }
    val planned = items.filter { it.state == FreeItemState.PLANNED }
    if (planned.isNotEmpty()) {
      if (clock.monotonicMs() >= deadline) return rec
      val scene = scene()
      blockOf(scene)?.let { return end(rec, FreeSpaceRunState.BLOCKED, it) }
      if (clock.nasNowMs() == null) return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
      // Le regole di nuovo, dal catalogo di adesso: un caricamento partito, un errore, una versione nuova fanno uscire l'elemento.
      val open = rules.openItems()
      val facts = catalog.media(planned.mapTo(LinkedHashSet()) { it.mediaId }).associateBy { it.id }
      val decided = ArrayList<Pair<FreeItemRecord, CopyOutcome.Ready>>()
      val drops = ArrayList<FreeItemRecord>()
      for (item in planned) {
        val outcome = outcomeFor(item, facts[item.mediaId], scene, open)
        val ready = outcome as? CopyOutcome.Ready
        val reason = when {
          outcome is CopyOutcome.Excluded -> outcome.reason
          ready == null -> FreeSpaceExclusion.GONE_FROM_PHONE
          !sameItem(item, ready) || ready.guardVersions.isNotEmpty() -> FreeSpaceExclusion.NOT_VERIFIED
          // La copia confermata dall'utente non e' piu' quella che il catalogo conosce: non e' la copia decisa.
          item.plannedCopy != null && ready.checks.none { it.versionId == item.versionId && it.stamp.sameAs(item.plannedCopy) } ->
            FreeSpaceExclusion.NOT_VERIFIED
          else -> null
        }
        if (reason != null) drops += item.dropped(reason) else decided += item to ready!!
      }
      if (drops.isNotEmpty()) write(rec, drops)
      // A2: i timbri di adesso delle copie fidate, in blocco per cartella. Il NAS che non risponde ferma il giro (E-B9).
      val light = decided.flatMap { (item, ready) -> ready.checks.filter { !needsReread(rec, item, it) && it.location !in cache } }
        .distinctBy { it.location }
      val stamps: Map<FolderStamps.Copy, NasStamp?> = if (light.isEmpty()) {
        emptyMap()
      } else {
        folders.stampsOf(light.map { it.copy }) ?: return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
      }
      for ((item, ready) in decided) {
        if (clock.monotonicMs() >= deadline) return rec
        blockOf(scene())?.let { return end(rec, FreeSpaceRunState.BLOCKED, it) }
        val nasNow = clock.nasNowMs() ?: return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
        val passed = ArrayList<FreeCheck>()
        var failed: FreeSpaceExclusion? = null
        for (check in ready.checks) {
          val result = cache[check.location] ?: checkCopy(rec, item, check, stamps, nasNow).also { cache[check.location] = it }
          when (result) {
            is CheckResult.Passed -> passed += result.check
            CheckResult.Failed -> {
              failed = if (check.versionId == item.versionId) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE
              break
            }
            // E-B9: il NAS non risponde. L'elemento non e' verificato e il giro si ferma: niente di questo giro arriva a un dialogo.
            CheckResult.NasDown -> return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
          }
        }
        val updated = if (failed != null) item.dropped(failed) else item.copy(state = FreeItemState.VERIFIED, checks = passed)
        write(rec, listOf(updated))
      }
    }
    val after = itemsOf(rec.id)
    val next = rec.copy(state = if (after.any { it.state == FreeItemState.VERIFIED }) FreeSpaceRunState.READY else FreeSpaceRunState.DONE)
    write(next)
    return next
  }

  /**
   * A2: la copia [check] dell'elemento [item] va riletta per intero? Si' per "Libera subito" (definitivo: niente cestino di Android a fare da rete),
   * per le copie appena fatte dal guardiano (mai passate dalla verifica del backup) e per una copia senza `verified_at`. Altrimenti basta il timbro.
   */
  private fun needsReread(rec: FreeRunRecord, item: FreeItemRecord, check: PlannedCheck): Boolean =
    rec.permanent || item.needsGuardian || check.verifiedAtMillis == null

  /**
   * Il controllo di una copia. Fidata (verificata dal backup) e con il timbro di adesso ([stamps]) uguale a quello registrato: passa senza leggere
   * un byte (A2). Sparita: non passa. Con il timbro cambiato dopo il backup: rilettura completa, contro la versione. Da rileggere per
   * [needsReread]: rilettura completa che vuole il timbro registrato all'apertura, come prima.
   */
  private suspend fun checkCopy(
    rec: FreeRunRecord,
    item: FreeItemRecord,
    check: PlannedCheck,
    stamps: Map<FolderStamps.Copy, NasStamp?>,
    nasNow: Long,
  ): CheckResult {
    if (needsReread(rec, item, check) || check.copy !in stamps) return reread(check, nasNow, expectStamp = check.stamp)
    val now = stamps[check.copy] ?: return CheckResult.Failed
    if (now.sameAs(check.stamp)) return CheckResult.Passed(FreeCheck(check.versionId, check.location, check.share, check.path, now))
    // Il timbro e' cambiato dopo la verifica del backup (il PC l'ha toccata, riscritta): solo i byte riletti adesso dicono se e' ancora lei.
    return reread(check, nasNow, expectStamp = null)
  }

  /**
   * La rilettura completa di una copia: il timbro all'apertura dev'essere [expectStamp] (null = qualunque: il timbro e' gia' noto come cambiato),
   * la dimensione quella della versione, e dopo la lettura il file non deve essere cambiato. Lo SHA-256 letto va al catalogo **sempre** (uguale:
   * verificata adesso; diverso: fuori da "al sicuro" e il backup la rifa', E-B8). Assente, aperta dal PC o cambiata: non si sa, quindi non e'
   * verificata.
   */
  private suspend fun reread(check: PlannedCheck, nasNow: Long, expectStamp: NasStamp?): CheckResult =
    when (val read = rereader.reread(check.share, check.path, expectStamp = expectStamp, expectSize = check.size, stableAfter = true)) {
      is Reread.Ok -> {
        val marked = catalog.markVerified(check.location, read.sha, nasNow)
        if (read.sha == check.expected && marked) CheckResult.Passed(FreeCheck(check.versionId, check.location, check.share, check.path, read.stamp)) else CheckResult.Failed
      }
      is Reread.Fail -> CheckResult.NasDown
      Reread.Missing, Reread.Busy, Reread.Changed, Reread.Different -> CheckResult.Failed
    }

  // --- 5. I lotti ------------------------------------------------------------------------------------------------------------

  override suspend fun nextBatch(run: FreeSpaceRun): TrashBatch? = mutex.withLock {
    val start = diary.run(run.id) ?: return@withLock null
    var rec = settleForeignDialog(start)
    if (rec.state != FreeSpaceRunState.READY) return@withLock null
    // A2: il giro normale (cestino 30 gg) non scade; "Libera subito" (permanente) resta legato allo stesso avvio e alle 6 ore monotone.
    if (expired(rec) || !resumable(rec)) {
      end(rec, FreeSpaceRunState.EXPIRED)
      return@withLock null
    }
    // Un lotto gia' consegnato da questo processo e senza risposta (la UI l'ha perso): si ricontrolla e si ripropone, mai due lotti aperti.
    var reoffer = pendingBatch[rec.id.value] == rec.batchesDone + 1
    while (true) {
      val index = rec.batchesDone + 1
      val scene = scene()
      blockOf(scene)?.let {
        end(rec, FreeSpaceRunState.BLOCKED, it)
        return@withLock null
      }
      val chunk = if (reoffer) reofferable(rec, index) else itemsOf(rec.id).filter { it.state == FreeItemState.VERIFIED }.take(FreeSpaceRules.MAX_BATCH)
      if (chunk.isEmpty()) {
        if (reoffer) {
          // Il lotto di prima non ha piu' righe da riproporre: e' chiuso, si passa al prossimo.
          reoffer = false
          pendingBatch.remove(rec.id.value)
          rec = rec.copy(batchesDone = index)
          write(rec)
          continue
        }
        rec = rec.copy(state = FreeSpaceRunState.DONE)
        write(rec)
        return@withLock null
      }
      val checked = finalCheck(chunk, scene)
      if (checked == null) {
        // E-B9 al controllo finale: nessun dialogo con copie non ricontrollate.
        end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
        return@withLock null
      }
      val survivors = chunk.filter { it.index !in checked }.map { it.copy(state = FreeItemState.IN_DIALOG, batchIndex = index) }
      val drops = chunk.mapNotNull { item -> checked[item.index]?.let { item.copy(state = FreeItemState.DROPPED, reason = it, batchIndex = null) } }
      // Scritto PRIMA di consegnare il lotto: se il processo muore da qui in poi, il diario sa che queste righe sono (forse) nel dialogo.
      write(rec, drops + survivors)
      if (survivors.isEmpty()) continue
      pendingBatch[rec.id.value] = index
      val remaining = itemsOf(rec.id).count { it.state == FreeItemState.VERIFIED }
      return@withLock TrashBatch(
        runId = rec.id,
        index = index,
        of = index + batchesFor(remaining),
        mode = if (rec.permanent) TrashMode.DELETE_NOW else TrashMode.ANDROID_TRASH,
        items = survivors.map { TrashItem(it.mediaId, it.versionId, it.phone!!, it.mime, it.size) },
      )
    }
    @Suppress("UNREACHABLE_CODE")
    null
  }

  /**
   * Le righe del lotto [index] ancora da riproporre. Prima la prova del telefono: una riga che non c'e' piu' e' stata liberata da quel
   * dialogo (FREED, mai "uscita"); una riga che il telefono non sa dire resta in dubbio; solo quelle ancora presenti si ripropongono.
   */
  private suspend fun reofferable(rec: FreeRunRecord, index: Int): List<FreeItemRecord> {
    val open = itemsOf(rec.id).filter { it.state == FreeItemState.IN_DIALOG && it.batchIndex == index }
    val proofs = open.map { item -> item to item.phone?.let { phone.lookup(it) } }
    val settled = proofs.mapNotNull { (item, now) -> if (now is PhoneLookup.Present) null else provenBy(item, now) }
    if (settled.isNotEmpty()) {
      write(rec, settled)
      tellCatalog(settled)
    }
    return proofs.filter { it.second is PhoneLookup.Present }.map { it.first }
  }

  /**
   * 5. Il controllo finale di [chunk], subito prima del dialogo: per ogni elemento le regole dal catalogo di adesso (una domanda per tutto il
   * lotto), la riga del telefono (stessa riga, stesso timbro) e il **timbro** di ogni copia controllata dal giro (L39: uguale a quello visto dalla
   * verifica), chiesto **in blocco per cartella** ([FolderStamps]: un elenco della cartella invece di uno `stat` per copia). Restituisce gli
   * elementi che escono con il loro motivo, o null se il NAS non risponde (nessun dialogo).
   */
  private suspend fun finalCheck(chunk: List<FreeItemRecord>, scene: FreeSpaceScene): Map<Int, FreeSpaceExclusion>? {
    val out = HashMap<Int, FreeSpaceExclusion>()
    val open = rules.openItems()
    val facts = catalog.media(chunk.mapTo(LinkedHashSet()) { it.mediaId }).associateBy { it.id }
    val onNas = ArrayList<FreeItemRecord>()
    for (item in chunk) {
      val reason = localReason(item, facts[item.mediaId], scene, open)
      if (reason != null) {
        out[item.index] = reason
        continue
      }
      val ref = item.phone!!
      val phoneReason = when (val now = phone.lookup(ref)) {
        // Il file del telefono e' cambiato dopo il piano (Samsung "Salva"): quei byte sono una versione nuova, non al sicuro.
        is PhoneLookup.Present -> if (item.phoneStamp != null && now.stamp.looksUnchangedFrom(item.phoneStamp)) null else FreeSpaceExclusion.NOT_VERIFIED
        PhoneLookup.Gone, PhoneLookup.Stale, is PhoneLookup.Denied -> FreeSpaceExclusion.GONE_FROM_PHONE
      }
      if (phoneReason != null) {
        out[item.index] = phoneReason
        continue
      }
      onNas += item
    }
    if (onNas.isEmpty()) return out
    val stamps = folders.stampsOf(onNas.flatMap { item -> item.checks!!.map { FolderStamps.Copy(it.share, it.path) } }) ?: return null
    for (item in onNas) {
      // L39: la copia e' cambiata (o sparita) dopo la verifica.
      val changed = item.checks!!.any { check -> stamps[FolderStamps.Copy(check.share, check.path)]?.sameAs(check.stamp) != true }
      if (changed) out[item.index] = FreeSpaceExclusion.COPY_CHANGED
    }
    return out
  }

  /**
   * Le regole di adesso per un elemento verificato, dal catalogo: stessa copia del telefono e stessa versione, nessun caricamento o errore,
   * dentro la recinzione, e **ogni** versione da proteggere di adesso con una copia riletta in questo giro che il catalogo considera
   * ancora privata, presente e verificata (una versione nuova nata dopo la verifica fa uscire l'elemento). Null = puo' andare al controllo
   * del NAS.
   */
  private suspend fun localReason(item: FreeItemRecord, fm: FreeSpaceMedia?, scene: FreeSpaceScene, open: OpenItems): FreeSpaceExclusion? {
    val checks = item.checks
    if (item.phone == null || checks.isNullOrEmpty()) return FreeSpaceExclusion.NOT_VERIFIED
    return when (val outcome = outcomeFor(item, fm, scene, open)) {
      null -> FreeSpaceExclusion.GONE_FROM_PHONE
      is CopyOutcome.Excluded -> outcome.reason
      is CopyOutcome.Ready -> when {
        !sameItem(item, outcome) || outcome.guardVersions.isNotEmpty() -> FreeSpaceExclusion.NOT_VERIFIED
        outcome.required.any { v -> checks.none { c -> c.versionId == v && c.location in outcome.verifiedByVersion[v].orEmpty() } } ->
          if (checks.none { it.versionId == item.versionId && it.location in outcome.verifiedByVersion[item.versionId].orEmpty() }) {
            FreeSpaceExclusion.NOT_VERIFIED
          } else {
            FreeSpaceExclusion.VERSION_NOT_SAFE
          }
        else -> null
      }
    }
  }

  // --- "Elimina solo dal telefono" (D22, E-D14) -------------------------------------------------------------------------------

  /**
   * "Elimina solo dal telefono" per i media [ids]: che cosa propone il foglio per ognuno ([PhoneOnlyAssessment]), dalle stesse regole di
   * "Libera spazio" e dal catalogo locale (nessuna lettura del NAS). I media liberabili passano poi da [plan] con
   * [PhoneOnlyAssessment.freeFilter], [verify] e i lotti come ogni altro giro: guardiano, verifica sul momento, timbro, dialogo di sistema.
   */
  suspend fun assessPhoneOnly(ids: Set<MediaId>): PhoneOnlyAssessment {
    val scene = scene()
    val unavailable = blockOf(scene) == FreeSpaceBlock.NOT_AVAILABLE
    val found = catalog.media(ids).filter { it.id in ids }.associateBy { it.id }
    val handed = diary.handedPhoneLocations()
    val open = rules.openItems()
    val advice = LinkedHashMap<MediaId, PhoneOnlyAdvice>()
    for (id in ids) {
      val outcomes = found[id]?.let { rules.evaluate(it, scene, excludeRecentDays = 0, open = open) }.orEmpty()
        // Una copia gia' consegnata a un dialogo di sistema aspetta il suo esito.
        .map { if (it is CopyOutcome.Ready && it.phoneLocation in handed) CopyOutcome.Excluded(it.phoneLocation, FreeSpaceExclusion.AWAITING_PHONE) else it }
      advice[id] = PhoneOnlyAssessment.adviceOf(outcomes, unavailable)
    }
    return PhoneOnlyAssessment(advice)
  }

  // --- 6. Le risposte di Android -----------------------------------------------------------------------------------------------

  override suspend fun recordOutcome(batch: TrashBatch, outcome: TrashOutcome): FreeSpaceRun = mutex.withLock {
    val rec = diary.run(batch.runId) ?: return@withLock unknownRun(batch.runId, null, batch.mode == TrashMode.DELETE_NOW)
    val items = itemsOf(rec.id)
    // Solo le righe che il diario sa nel dialogo di quel lotto: una risposta ripetuta, o con righe di un altro lotto, non conta.
    val open = items.filter { it.batchIndex == batch.index && (it.state == FreeItemState.IN_DIALOG || it.state == FreeItemState.IN_DOUBT) }
    if (open.isEmpty()) return@withLock runOf(rec)
    val changed = when (outcome) {
      is TrashOutcome.Confirmed -> open.map { item ->
        when {
          item.phone == null -> item.copy(state = FreeItemState.IN_DOUBT)
          item.phone in outcome.confirmed -> item.copy(state = FreeItemState.FREED)
          else -> item.copy(state = FreeItemState.KEPT)
        }
      }
      TrashOutcome.Refused -> open.map { it.copy(state = FreeItemState.KEPT) }
      TrashOutcome.Unknown -> open.map { proven(it) }
    }
    val after = items.map { item -> changed.firstOrNull { it.index == item.index } ?: item }
    val state = when {
      rec.state.terminal -> rec.state
      outcome == TrashOutcome.Refused -> FreeSpaceRunState.CANCELLED
      after.any { it.state == FreeItemState.VERIFIED } -> FreeSpaceRunState.READY
      else -> FreeSpaceRunState.DONE
    }
    val next = rec.copy(state = state, batchesDone = if (batch.index == rec.batchesDone + 1) rec.batchesDone + 1 else rec.batchesDone)
    write(next, changed)
    if (pendingBatch[rec.id.value] == batch.index) pendingBatch.remove(rec.id.value)
    tellCatalog(changed)
    runOf(next)
  }

  /**
   * Risolve gli esiti in dubbio di tutti i giri (dopo la lettura del telefono, o all'avvio): un elemento consegnato a un dialogo di un
   * processo morto, o "in dubbio", diventa liberato se la sua riga non c'e' piu', rimasto se c'e'; altrimenti resta in dubbio. Restituisce
   * quanti elementi ha risolto. Lo chiama `:app` (P14) dopo la lettura del telefono.
   */
  suspend fun settle(): Int = mutex.withLock {
    var settled = 0
    // LS-15: solo i giri con righe consegnate e non risolte (prima tutta la storia dei giri, a ogni lettura del telefono).
    for (rec in diary.runsToSettle()) {
      val before = itemsOf(rec.id).count { it.state == FreeItemState.IN_DOUBT || it.state == FreeItemState.IN_DIALOG }
      if (before == 0) continue
      settleForeignDialog(rec, alsoInDoubt = true)
      settled += before - itemsOf(rec.id).count { it.state == FreeItemState.IN_DOUBT || it.state == FreeItemState.IN_DIALOG }
    }
    settled
  }

  /**
   * Gli elementi `IN_DIALOG` di un lotto che **questo** processo non ha consegnato (il processo di prima e' morto durante il dialogo o
   * subito dopo): si risolvono con la prova del telefono, mai dati per liberati senza.
   *
   * LS-12: anche il lotto di **questo** processo di un giro finito (scaduto, chiuso da un giro nuovo) la cui risposta non e' arrivata (il lavoro
   * della pagina chiuso prima di `recordOutcome`): nessuno lo riproporra' piu', e prima restava `IN_DIALOG` (fuori da ogni piano) fino alla
   * morte del processo. Ma il suo dialogo **puo' essere ancora aperto** e rispondere dopo (la risposta si registra anche a giro finito): per
   * questo vale solo la prova che la riga non c'e' piu' (liberata); una riga ancora sul telefono resta nel dialogo, con il suo motivo nel
   * riepilogo, finche' arriva la risposta o finche' il processo muore (allora e' un lotto "di un processo morto", qui sopra).
   */
  private suspend fun settleForeignDialog(rec: FreeRunRecord, alsoInDoubt: Boolean = false, dialogOver: Boolean = false): FreeRunRecord {
    val mine = pendingBatch[rec.id.value]
    val items = itemsOf(rec.id)
    val open = items.filter {
      (it.state == FreeItemState.IN_DIALOG && it.batchIndex != mine) || (alsoInDoubt && it.state == FreeItemState.IN_DOUBT)
    }
    val ownLeft = if (rec.state.terminal && mine != null) items.filter { it.state == FreeItemState.IN_DIALOG && it.batchIndex == mine } else emptyList()
    if (open.isEmpty() && ownLeft.isEmpty()) return rec
    // Un lotto consegnato da un processo morto e' chiuso: le righe che il telefono non sa dire passano a IN_DOUBT, mai piu' riproposte.
    val changed = open.map { afterDeadDialog(it, rec, dialogOver) }.filter { new -> open.first { it.index == new.index }.state != new.state } +
      ownLeft.map { proven(it) }.filter { it.state == FreeItemState.FREED }
    val closesBatch = open.any { it.state == FreeItemState.IN_DIALOG && it.batchIndex == rec.batchesDone + 1 }
    val after = items.map { item -> changed.firstOrNull { it.index == item.index } ?: item }
    val state = if (rec.state == FreeSpaceRunState.READY && after.none { it.state == FreeItemState.VERIFIED }) FreeSpaceRunState.DONE else rec.state
    val next = rec.copy(state = state, batchesDone = if (closesBatch) rec.batchesDone + 1 else rec.batchesDone)
    if (changed.isEmpty() && next == rec) return rec
    write(next, changed)
    tellCatalog(changed)
    return next
  }

  /** La prova del telefono per un elemento dal destino sconosciuto: assente = liberato, presente = rimasto, altrimenti in dubbio. */
  private suspend fun proven(item: FreeItemRecord): FreeItemRecord = provenBy(item, item.phone?.let { phone.lookup(it) })

  /**
   * **D-10** (prove sul campo): l'esito di un elemento consegnato al dialogo di un processo che non c'e' piu' (o rimasto in dubbio). Il dialogo
   * di sistema non muore con l'app: resta aperto, e l'utente puo' toccare "Consenti" dopo che il processo nuovo e' ripartito e ha gia' guardato
   * il telefono. Una riga ancora sul telefono quindi **non e' "rimasta" finche' quel dialogo puo' rispondere**: resta in dubbio (sempre fuori da
   * ogni altro dialogo, [FreeSpaceDiary.handedPhoneLocations]) e la lettura del telefono dopo la risolve: liberata se la riga se ne va. Diventa
   * rimasta quando il dialogo non conta piu': sono passate piu' di [FreeSpaceRules.DIALOG_WINDOW_MS] dall'inizio del giro, il telefono si e'
   * riavviato ([dialogMayAnswer]) o l'utente e' tornato nella pagina a chiedere un piano ([dialogOver], vedi [plan]).
   *
   * Prima diventava subito `KEPT`, che e' finale: sull'S25 il processo e' ripartito con il dialogo aperto, i 5 elementi sono finiti `kept`, poi
   * "Consenti" ha tolto i file dal telefono e il diario diceva "rimasti" per righe che non c'erano piu' (invariante 14). Niente si libera di piu':
   * qui si decide solo come contare cio' che Android ha gia' fatto.
   */
  private suspend fun afterDeadDialog(item: FreeItemRecord, rec: FreeRunRecord, dialogOver: Boolean): FreeItemRecord {
    val now = item.phone?.let { phone.lookup(it) }
    // La stessa riga e' ancora li': il dialogo di allora puo' ancora toglierla.
    if (now is PhoneLookup.Present && !dialogOver && dialogMayAnswer(rec)) return item.copy(state = FreeItemState.IN_DOUBT)
    return provenBy(item, now)
  }

  /**
   * L'esito di un elemento consegnato ad Android dalla riga del telefono adesso ([now], null = l'elemento non sa la sua riga).
   *
   * LS-12: una riga `Stale` (MediaStore ricostruito, `_ID` rinumerati) restava in dubbio per sempre. Adesso la risolve la lettura del telefono, con
   * la stessa ricetta del backup ([FreeSpaceCatalog.phoneRowOf]): la versione non ha piu' una riga presente dopo la rilettura completa del
   * volume = liberata; ha una riga presente con un altro `_ID` = rimasta; altrimenti (lettura non finita, catalogo in ritardo, non si sa) resta in
   * dubbio. Mai "liberata" senza una prova.
   */
  private suspend fun provenBy(item: FreeItemRecord, now: PhoneLookup?): FreeItemRecord {
    val ref = item.phone
    val state = when (now) {
      PhoneLookup.Gone -> FreeItemState.FREED
      is PhoneLookup.Present -> FreeItemState.KEPT
      PhoneLookup.Stale -> when (val row = ref?.let { catalog.phoneRowOf(item.mediaId, item.versionId, it) }) {
        PhoneRowNow.Absent -> FreeItemState.FREED
        is PhoneRowNow.At -> if (row.ref == ref) FreeItemState.IN_DOUBT else FreeItemState.KEPT
        PhoneRowNow.Rereading, null -> FreeItemState.IN_DOUBT
      }
      null, is PhoneLookup.Denied -> FreeItemState.IN_DOUBT
    }
    return item.copy(state = state)
  }

  private suspend fun tellCatalog(changed: List<FreeItemRecord>) {
    // D-3: con la riga consegnata, cosi' una posizione gia' ricollegata a un'altra riga (ripristinata dal Cestino di Galleria) resta presente.
    val freed = changed.filter { it.state == FreeItemState.FREED }.associate { it.phoneLocation to it.phone?.mediaStoreId }
    if (freed.isNotEmpty()) catalog.freedRowsFromPhone(freed)
  }

  // --- Regole comuni -----------------------------------------------------------------------------------------------------------

  private fun scene(): FreeSpaceScene {
    val share = privateShare()
    return FreeSpaceScene(account(), share, areas(), share?.let { gate.stateOf(it) }, fence, today())
  }

  /** Perche' un giro non puo' andare avanti adesso, o null. */
  private fun blockOf(scene: FreeSpaceScene): FreeSpaceBlock? = when (scene.gate) {
    // E-B22: area congelata o scritture ferme, finche' dura.
    BackupGateState.FROZEN, BackupGateState.WRITES_STOPPED -> FreeSpaceBlock.AREA_FROZEN
    null, BackupGateState.NO_PRIVATE_AREA, BackupGateState.NOT_READY, BackupGateState.TEST_ONLY -> FreeSpaceBlock.NOT_AVAILABLE
    BackupGateState.OPEN, BackupGateState.PAUSED, BackupGateState.READ_ONLY_AREA -> if (scene.me == null) FreeSpaceBlock.NOT_AVAILABLE else null
  }

  /**
   * A2: il giro normale (`permanent = false`, cestino 30 giorni) **non scade** mai (ne' dopo 6 ore ne' dopo un riavvio). "Libera subito"
   * (`permanent = true`, eliminazione definitiva senza cestino) invece pretende una verifica fresca nello stesso avvio e dentro
   * [FreeSpaceRules.VERIFICATION_VALID_MS] (6 ore monotone), esattamente come prima.
   */
  private fun expired(rec: FreeRunRecord): Boolean {
    if (!rec.permanent) return false
    val validity = rec.validity ?: liveRuns[rec.id.value] ?: return true
    val now = clock.monotonicMs()
    if (now < validity.startMonotonicMs || now - validity.startMonotonicMs > FreeSpaceRules.VERIFICATION_VALID_MS) return true
    val bootNow = boot.current()
    return if (validity.bootCount != null && bootNow != null) validity.bootCount != bootNow else rec.id.value !in liveRuns
  }

  /**
   * D-10: il dialogo di sistema consegnato da un processo che non c'e' piu' puo' ancora rispondere? Orologio **monotono** (mai indietro, al massimo
   * [FreeSpaceRules.DIALOG_WINDOW_MS] dall'inizio del giro) e **stesso avvio**: lo stesso conteggio dei riavvii, o, se non si legge, lo stesso
   * processo. A2: per il giro normale non e' piu' una scadenza della verifica (decide solo come contare una riga ancora sul telefono).
   */
  private fun dialogMayAnswer(rec: FreeRunRecord): Boolean {
    val validity = rec.validity ?: liveRuns[rec.id.value] ?: return false
    val now = clock.monotonicMs()
    if (now < validity.startMonotonicMs || now - validity.startMonotonicMs > FreeSpaceRules.DIALOG_WINDOW_MS) return false
    val bootNow = boot.current()
    return if (validity.bootCount != null && bootNow != null) validity.bootCount == bootNow else rec.id.value in liveRuns
  }

  /** Gli elementi del giro dal diario, completati con cio' che questo processo ha scritto (stesso stato, stesso lotto). */
  private suspend fun itemsOf(id: FreeSpaceRunId): List<FreeItemRecord> {
    val mine = written[id.value] ?: return diary.items(id)
    return diary.items(id).map { stored ->
      val full = mine[stored.index]?.takeIf { it.state == stored.state && it.batchIndex == stored.batchIndex } ?: return@map stored
      stored.copy(
        phone = stored.phone ?: full.phone,
        phoneStamp = stored.phoneStamp ?: full.phoneStamp,
        mime = stored.mime ?: full.mime,
        checks = if ((stored.checks?.size ?: 0) >= (full.checks?.size ?: 0)) stored.checks else full.checks,
        needsGuardian = stored.needsGuardian || full.needsGuardian,
        plannedCopy = full.plannedCopy ?: stored.plannedCopy,
      )
    }
  }

  /** Scrive nel diario (un passo solo) e ricorda per intero cio' che ha scritto. */
  private suspend fun write(run: FreeRunRecord, items: List<FreeItemRecord> = emptyList()) {
    diary.update(run, items)
    remember(run.id, items)
  }

  private fun remember(id: FreeSpaceRunId, items: List<FreeItemRecord>) {
    if (items.isEmpty()) return
    val map = written.getOrPut(id.value) { HashMap() }
    for (item in items) map[item.index] = item
  }

  private suspend fun outcomeFor(item: FreeItemRecord, fm: FreeSpaceMedia?, scene: FreeSpaceScene, open: OpenItems? = null): CopyOutcome? {
    if (fm == null || fm.id != item.mediaId) return null
    val outcomes = if (open == null) rules.evaluate(fm, scene, excludeRecentDays = 0) else rules.evaluate(fm, scene, excludeRecentDays = 0, open = open)
    return outcomes.firstOrNull { it.phoneLocation == item.phoneLocation }
  }

  /** La copia del telefono e' ancora quella del piano: stessa versione e stessa riga del MediaStore. */
  private fun sameItem(item: FreeItemRecord, ready: CopyOutcome.Ready): Boolean =
    ready.item.versionId == item.versionId && (item.phone == null || ready.item.phone == item.phone)

  private fun FreeItemRecord.dropped(reason: FreeSpaceExclusion): FreeItemRecord = copy(state = FreeItemState.DROPPED, reason = reason, batchIndex = null)

  /** Chiude il giro con [state] (un lotto gia' nel dialogo resta tracciato: la sua risposta si registra lo stesso). */
  private suspend fun end(rec: FreeRunRecord, state: FreeSpaceRunState, blocked: FreeSpaceBlock? = null): FreeRunRecord {
    val next = rec.copy(state = state, blocked = blocked)
    write(next)
    if (blocked != null) blockedRuns[rec.id.value] = blocked
    return next
  }

  /** Un giro che non parte: nel diario anche lui (con il suo id), senza elementi. */
  private suspend fun blockedRun(plan: FreeSpacePlan, reason: FreeSpaceBlock): FreeSpaceRun {
    val created = diary.create(
      NewFreeRun(FreeSpaceRunState.BLOCKED, plan.filter.kind, plan.filter.excludeRecentDays, plan.permanent, plan.hash, validity = null, blocked = reason),
      emptyList(),
    )
    blockedRuns[created.id.value] = reason
    return runOf(created)
  }

  /** Un giro che il diario non conosce (azzeramento dell'app): fermo, niente da fare. */
  private fun unknownRun(id: FreeSpaceRunId, hash: PhonePlanHash?, permanent: Boolean): FreeSpaceRun = FreeSpaceRun(
    id = id,
    planHash = hash ?: PhonePlanHash.builder("free-space-unknown").build(),
    state = FreeSpaceRunState.BLOCKED,
    permanent = permanent,
    guardedDone = 0, guardedTotal = 0, verifiedDone = 0, verifiedTotal = 0, verifiedBytes = 0,
    readyItems = 0, readyBytes = 0, batchesTotal = 0, batchesDone = 0, freedItems = 0, freedBytes = 0,
    blocked = FreeSpaceBlock.NOT_AVAILABLE,
  )

  /** Il giro come lo vede la UI (§1.5 `FreeSpaceState`): soli numeri e codici. */
  private suspend fun runOf(rec: FreeRunRecord): FreeSpaceRun {
    val items = itemsOf(rec.id)
    val ready = items.filter { it.state == FreeItemState.VERIFIED }
    val inDialog = items.count { it.state == FreeItemState.IN_DIALOG && (it.batchIndex ?: 0) > rec.batchesDone }
    val passed = items.filter { it.state == FreeItemState.VERIFIED || it.state.handedToAndroid }
    val freed = items.filter { it.state == FreeItemState.FREED }
    return FreeSpaceRun(
      id = rec.id,
      planHash = rec.planHash,
      state = rec.state,
      permanent = rec.permanent,
      guardedDone = items.count { it.needsGuardian && it.state != FreeItemState.GUARD },
      guardedTotal = items.count { it.needsGuardian },
      verifiedDone = items.count { it.state != FreeItemState.GUARD && it.state != FreeItemState.PLANNED },
      verifiedTotal = items.size,
      verifiedBytes = passed.sumOf { it.size },
      readyItems = ready.size,
      readyBytes = ready.sumOf { it.size },
      batchesTotal = rec.batchesDone + batchesFor(ready.size + inDialog),
      batchesDone = rec.batchesDone,
      freedItems = freed.size,
      freedBytes = freed.sumOf { it.size },
      dropped = items.filter { it.state == FreeItemState.DROPPED }.groupingBy { it.reason!! }.eachCount(),
      // A2: il giro normale (cestino) non scade; "Libera subito" (definitivo) scade dopo 6 ore monotone.
      validUntilMonotonicMs = if (rec.permanent) (rec.validity ?: liveRuns[rec.id.value])?.let { it.startMonotonicMs + FreeSpaceRules.VERIFICATION_VALID_MS } else null,
      blocked = rec.blocked ?: blockedRuns[rec.id.value],
      inDoubt = items.count { it.state == FreeItemState.IN_DOUBT },
      kept = items.count { it.state == FreeItemState.KEPT },
    )
  }

  companion object {
    const val DEFAULT_PAGE_SIZE: Int = 500

    private val NEWEST_FIRST: Comparator<FreeSpaceMedia> = compareByDescending<FreeSpaceMedia> { it.sortTime }.thenByDescending { it.id }

    private fun batchesFor(items: Int): Int = (items + FreeSpaceRules.MAX_BATCH - 1) / FreeSpaceRules.MAX_BATCH
  }
}
