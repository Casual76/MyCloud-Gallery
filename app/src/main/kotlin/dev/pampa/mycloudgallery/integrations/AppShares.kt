package dev.pampa.mycloudgallery.integrations

import android.content.Context
import android.content.Intent
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.share.ShareHolder
import dev.pampa.mycloudgallery.feature.integrations.share.ShareIntents
import dev.pampa.mycloudgallery.feature.integrations.quick.QuickShareChoice
import dev.pampa.mycloudgallery.feature.integrations.quick.QuickShareSummary
import dev.pampa.mycloudgallery.feature.integrations.quick.RecentShareTargets
import dev.pampa.mycloudgallery.feature.integrations.quick.ShareTarget
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import dev.pampa.mycloudgallery.feature.integrations.share.shareStopText
import dev.pampa.mycloudgallery.feature.library.library.LibraryShare
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuAction
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuCapabilities
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupShareUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// Correzioni 5B (R4, MC-1, MC-2, docs/review/5b-fase5b.md, docs/review/funzionale-5b.md): **ogni** "Condividi" dell'app passa da qui, con o senza il
// backup. Prima solo il viewer con il backup legato passava da `LocationFreeShare`: la selezione della Libreria e il viewer senza backup mandavano gli
// originali del MediaStore, con il GPS, anche con "Rimuovi la posizione" acceso. E la copia preparata si cancellava, con il permesso revocato, quando
// il viewer spegneva il suo avviso dopo 3,2 secondi, prima che WhatsApp o Telegram la leggessero.
//  - Due canali, uno per chi mostra l'avanzamento e il rifiuto: il viewer e la Libreria. Stessa preparazione (`LocationFreeShare`), stessa
//    impostazione, stesso foglio "Condivisione ferma" con "Condividi con la posizione" solo come scelta esplicita.
//  - La scelta dell'app la lancia un'activity viva (`ShareHostEffect`, alla radice della galleria, anche senza backup).
//  - Spegnere l'avviso e' solo lo stato ([Channel.hideNotice]); la copia consegnata passa al custode (`ShareHolder`), che la rilascia quando l'altra
//    app ha finito: al ritorno dell'utente nell'app (con un minuto di margine), comunque dopo mezz'ora, e all'avvio successivo.

// Wave 3 (decisione di Alessio del 9/12), l'invio rapido sotto «Condividi»: a copie pronte, se l'utente ha gia' scelto delle app da qui, prima della scelta
// dell'app di sistema c'e' il foglio con le ultime app (al piu' 4) e «Altre app…» ([SharePick], lo mostra `ShareHostEffect`). Le copie sono le stesse
// (anche quelle senza posizione): il foglio sceglie solo dove vanno. Senza app recenti si va dritti alla scelta di sistema, come prima. **Mai dai Nascosti**:
// se fra gli elementi c'e' un nascosto (o non si sa, fallisce chiuso) niente foglio e la scelta di sistema **senza** il ritorno dell'app scelta, cosi' una
// condivisione dai Nascosti non insegna niente all'invio rapido.

/** Chi ha chiesto la condivisione: chi ne mostra l'avanzamento e il rifiuto. */
enum class ShareOrigin { VIEWER, LIBRARY }

/**
 * La scelta dell'app da lanciare. La copia passa al custode solo se la scelta parte davvero. Cantiere 7: [target] e' l'app dell'invio rapido (un intento
 * esplicito, senza la scelta): se non parte (disinstallata), si dimentica.
 */
class ShareLaunch internal constructor(
  val intent: Intent,
  val origin: ShareOrigin,
  internal val lease: ShareLease,
  val serial: Long,
  internal val target: ShareTarget? = null,
) {
  override fun toString(): String = "ShareLaunch(${origin.name}, #$serial)"
}

/**
 * Wave 3: il foglio dell'invio rapido per una condivisione pronta. [choices] sono le ultime app scelte (gia' risolte fuori dal thread principale), [summary]
 * quanti elementi partono e se sono copie senza posizione. Le copie restano del foglio finche' l'utente non sceglie ([AppShares.pickTarget],
 * [AppShares.pickMore]) o chiude ([AppShares.dismissPick]): allora passano alla scelta dell'app, o si tolgono.
 */
class SharePick internal constructor(
  val origin: ShareOrigin,
  val choices: List<QuickShareChoice>,
  val summary: QuickShareSummary,
  internal val send: Intent,
  internal val lease: ShareLease,
  val serial: Long,
  /** Revisione della Wave 3 (N8): gli elementi che partono, per ricontrollare i Nascosti al tocco. */
  internal val ids: List<MediaId>,
) {
  override fun toString(): String = "SharePick(${origin.name}, ${choices.size} app, #$serial)"
}

/**
 * Le condivisioni dell'app. Una per processo (la tiene `IntegrationsGraph`).
 *
 * @param prepare la preparazione (`LocationFreeShare.prepare`): copia, togli la posizione, ricontrolla.
 * @param removeLocation "Rimuovi la posizione" (Impostazioni → Condivisioni).
 */
class AppShares(
  private val context: Context,
  private val prepare: suspend (List<MediaId>, Boolean, (Int, Int) -> Unit) -> SharePreparation,
  val removeLocation: StateFlow<Boolean>,
  private val holder: ShareHolder,
  private val scope: CoroutineScope,
  /**
   * Cantiere 7: la scelta dell'app per un intento di condivisione. `:app` lega `ShareChooser.chooser` (con il ritorno dell'app scelta, per l'invio rapido);
   * di serie la scelta semplice, come prima.
   */
  private val chooser: (Intent) -> Intent = { Intent.createChooser(it, null) },
  /** Cantiere 7: le ultime app scelte (l'invio rapido); null = nessun invio rapido. */
  val recentTargets: RecentShareTargets? = null,
  /**
   * Wave 3: le app del foglio dell'invio rapido per **questo** invio (le ultime scelte che si possono ancora avviare e che accettano la sua azione e il
   * suo tipo: revisione della Wave 3, M4). `:app` lega `QuickShareChoices.forSend` su `Dispatchers.IO` (legge l'archivio e il `PackageManager`); null, o
   * un elenco vuoto: niente foglio.
   */
  private val quickChoices: (suspend (send: Intent) -> List<QuickShareChoice>)? = null,
  /** Wave 3: i nascosti fra gli elementi da condividere. Null, o un errore: tutti nascosti (fallisce chiuso), quindi niente invio rapido. */
  private val hidden: HiddenMask? = null,
  /** Wave 3: la scelta dell'app **senza** il ritorno dell'app scelta, per una condivisione con un nascosto. */
  private val plainChooser: (Intent) -> Intent = { Intent.createChooser(it, null) },
  /**
   * Revisione della Wave 3 (M4): vero se l'app dell'invio rapido non si puo' piu' avviare (disinstallata, spenta). Solo allora un lancio fallito la fa
   * dimenticare: un'app che c'e' ma non ha accettato **quell'**invio resta fra le recenti. `:app` lega `QuickShareChoices.isGone` su `Dispatchers.IO`;
   * di serie si dimentica, come prima.
   */
  private val targetGone: suspend (ShareTarget) -> Boolean = { true },
) {

  private val launchFlow = MutableStateFlow<ShareLaunch?>(null)

  /** La scelta dell'app da lanciare: la lancia l'activity (`ShareHostEffect`), una volta, e risponde con [launched]. */
  val launches: StateFlow<ShareLaunch?> = launchFlow.asStateFlow()

  private val pickFlow = MutableStateFlow<SharePick?>(null)

  /** Wave 3: il foglio dell'invio rapido da mostrare (lo mostra `ShareHostEffect`); null = nessun foglio. */
  val picks: StateFlow<SharePick?> = pickFlow.asStateFlow()

  private var serial = 0L

  private fun next(): Long = synchronized(this) { ++serial }

  val viewer: Channel = Channel(ShareOrigin.VIEWER)

  val library: Channel = Channel(ShareOrigin.LIBRARY)

  /** Lo stato della condivisione della Libreria nei termini di feature-library. */
  val libraryProgress: StateFlow<LibraryShare> = library.state.map { state ->
    when (state) {
      is BackupShareUi.Preparing -> LibraryShare.Preparing(state.done, state.total)
      is BackupShareUi.Refused -> LibraryShare.Refused(state.message, state.canShareWithLocation)
      BackupShareUi.Idle, is BackupShareUi.Ready -> LibraryShare.Idle
    }
  }.stateIn(scope, SharingStarted.Eagerly, LibraryShare.Idle)

  /**
   * L'activity ha lanciato (o non ha potuto lanciare) [launch]. Partita: la copia passa al custode, che la tiene finche' l'altra app non ha finito.
   * Non partita: la copia si toglie subito.
   */
  fun launched(launch: ShareLaunch, ok: Boolean) {
    launchFlow.compareAndSet(launch, null)
    if (ok) {
      holder.hold(launch.lease)
      // Cantiere 7: l'invio rapido e' partito: quell'app torna in testa.
      launch.target?.let { recentTargets?.record(it) }
    } else {
      launch.lease.release()
      channel(launch.origin).idle()
      // Cantiere 7: un'app dell'invio rapido che non parte piu' (disinstallata) si dimentica. Revisione della Wave 3 (M4): solo se non c'e' piu'
      // davvero; un'app che ha rifiutato quell'invio (un tipo che non prende) resta fra le recenti.
      val target = launch.target
      val recent = recentTargets
      if (target != null && recent != null) {
        scope.launch {
          val gone = try {
            targetGone(target)
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            false
          }
          if (gone) recent.forget(target)
        }
      }
    }
  }

  /**
   * Wave 3: dal foglio, l'utente ha scelto [target]: le copie pronte vanno **esplicite** a quell'app (nessuna scelta di sistema). Un'app che non e' nel
   * foglio non riceve niente (le copie si tolgono).
   */
  fun pickTarget(pick: SharePick, target: ShareTarget) {
    if (!pickFlow.compareAndSet(pick, null)) return
    if (pick.choices.none { it.target == target }) {
      pick.lease.release()
      channel(pick.origin).idle()
      return
    }
    deliverPick(pick) { send -> ShareLaunch(Intent(send).setComponent(target.component), pick.origin, pick.lease, next(), target) }
  }

  /** Wave 3: «Altre app…»: la scelta dell'app di sempre, con le stesse copie. */
  fun pickMore(pick: SharePick) {
    if (!pickFlow.compareAndSet(pick, null)) return
    deliverPick(pick) { send -> ShareLaunch(chooser(send), pick.origin, pick.lease, next()) }
  }

  /**
   * Revisione della Wave 3 (N8): fra il foglio e il tocco un elemento puo' essere diventato nascosto (da un'altra finestra). Al tocco i Nascosti si
   * ricontrollano (fallisce chiuso): con un nascosto, o se non si sa, la scelta di sistema **senza** ritorno, come per ogni condivisione dai Nascosti
   * (niente invio diretto, niente che l'invio rapido impari). La consegna e' del canale: «Annulla» e l'azzeramento la fermano e le copie si tolgono.
   */
  private fun deliverPick(pick: SharePick, launch: (Intent) -> ShareLaunch) {
    val delivery = scope.launch(start = CoroutineStart.LAZY) {
      var handed = false
      try {
        val withHidden = hiddenAmong(pick.ids).isNotEmpty()
        if (!currentCoroutineContext().isActive) return@launch
        offerLaunch(if (withHidden) ShareLaunch(plainChooser(pick.send), pick.origin, pick.lease, next()) else launch(pick.send))
        handed = true
      } finally {
        // Fermata («Annulla», l'azzeramento, un'altra condivisione dello stesso canale, che dice lei lo stato): le copie si tolgono.
        if (!handed) pick.lease.release()
      }
    }
    channel(pick.origin).adopt(delivery)
    delivery.start()
  }

  /**
   * Revisione della Wave 3 (M3): una scelta dell'app nuova prende il posto di quella ancora da lanciare (anche dell'altro canale): quella non partira'
   * piu', e le sue copie si tolgono subito invece di restare in cache fino al prossimo avvio.
   */
  private fun offerLaunch(launch: ShareLaunch) {
    val old = launchFlow.getAndUpdate { launch }
    if (old == null || old === launch) return
    old.lease.release()
    if (old.origin != launch.origin) channel(old.origin).idle()
  }

  /** Revisione della Wave 3 (M3): come [offerLaunch] per il foglio dell'invio rapido: il foglio sostituito si chiude e le sue copie si tolgono. */
  private fun offerPick(pick: SharePick) {
    val old = pickFlow.getAndUpdate { pick }
    if (old == null || old === pick) return
    old.lease.release()
    if (old.origin != pick.origin) channel(old.origin).idle()
  }

  /** Wave 3: il foglio si chiude senza scegliere (Annulla, indietro, tocco fuori): le copie si tolgono e la condivisione finisce. */
  fun dismissPick(pick: SharePick) {
    if (!pickFlow.compareAndSet(pick, null)) return
    pick.lease.release()
    channel(pick.origin).idle()
  }

  /** I nascosti fra [ids]; null o un errore valgono "tutti" (fallisce chiuso). */
  private suspend fun hiddenAmong(ids: List<MediaId>): Set<MediaId> {
    val mask = hidden ?: return ids.toSet()
    return try {
      mask.hiddenAmong(ids)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      ids.toSet()
    }
  }

  /** Le app del foglio per [send] (la sua azione e il suo tipo); vuoto se non c'e' invio rapido o la lettura non riesce. */
  private suspend fun quickFor(send: Intent): List<QuickShareChoice> {
    val resolve = quickChoices ?: return emptyList()
    return try {
      resolve(send).take(RecentShareTargets.MAX)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptyList()
    }
  }

  /** Un'activity dell'app va in pausa: l'utente e' uscito (la scelta dell'app, l'altra app). */
  fun appLeft() = holder.appLeft()

  /** Un'activity dell'app torna davanti: le copie consegnate prima si rilasciano dopo il margine. */
  fun appReturned() = holder.appReturned()

  /** L'azzeramento: niente in preparazione, niente consegnato. */
  fun releaseAll() {
    viewer.cancel()
    library.cancel()
    holder.releaseAll()
  }

  private fun channel(origin: ShareOrigin): Channel = if (origin == ShareOrigin.VIEWER) viewer else library

  /** Una condivisione per chi la mostra: lo stato, la preparazione in corso, l'ultima scelta (per "Condividi con la posizione"). */
  inner class Channel internal constructor(private val origin: ShareOrigin) {

    private val stateFlow = MutableStateFlow<BackupShareUi>(BackupShareUi.Idle)

    val state: StateFlow<BackupShareUi> = stateFlow.asStateFlow()

    private var job: Job? = null
    private var last: List<MediaId> = emptyList()

    /** "Condividi": secondo l'impostazione di adesso. */
    fun start(ids: List<MediaId>) = start(ids, removeLocation.value)

    /**
     * Cantiere 7, l'invio rapido: come [start] (stessa preparazione, stessa impostazione), ma a cose pronte l'intento va **esplicito** a [target], senza la
     * scelta dell'app. Se l'app non parte (disinstallata) la copia si toglie e l'app si dimentica.
     */
    fun startTo(ids: List<MediaId>, target: ShareTarget) = start(ids, removeLocation.value, target)

    /** "Condividi con la posizione": la scelta esplicita dell'utente dopo un rifiuto. */
    fun shareWithLocation() {
      if (last.isNotEmpty()) start(last, removeLocation = false)
    }

    /**
     * "Annulla" durante la preparazione, la chiusura del foglio di un rifiuto: la preparazione si ferma (le copie fatte si tolgono) e una copia
     * pronta ma non ancora consegnata si toglie. Una copia gia' consegnata all'altra app **non** si tocca: e' del custode.
     */
    fun cancel() {
      job?.cancel()
      dropPendingLaunch()
      dropPendingPick()
      stateFlow.value = BackupShareUi.Idle
    }

    /** L'avviso "Pronta" che si spegne: solo lo stato (MC-1). */
    fun hideNotice() {
      if (stateFlow.value is BackupShareUi.Ready) stateFlow.value = BackupShareUi.Idle
    }

    internal fun idle() {
      stateFlow.value = BackupShareUi.Idle
    }

    /** Revisione della Wave 3 (N8): la consegna di un foglio di questo canale diventa il suo lavoro: «Annulla» e l'azzeramento la fermano. */
    internal fun adopt(delivery: Job) {
      job?.cancel()
      job = delivery
    }

    private fun start(ids: List<MediaId>, removeLocation: Boolean, target: ShareTarget? = null) {
      job?.cancel()
      dropPendingLaunch()
      dropPendingPick()
      last = ids
      stateFlow.value = BackupShareUi.Preparing(0, ids.size, removeLocation)
      job = scope.launch {
        val prepared = prepare(ids, removeLocation) { done, total -> stateFlow.value = BackupShareUi.Preparing(done, total, removeLocation) }
        when (prepared) {
          is SharePreparation.Ready -> {
            // Revisione della Wave 3 (M3): da «Pronta» alla consegna (al foglio o alla scelta dell'app) le copie sono di questo lavoro. Annullato in
            // mezzo (il viewer chiuso, «Annulla», l'azzeramento) o finito con un errore, le copie si tolgono subito: mai in cache fino al prossimo avvio.
            var handed = false
            try {
              // Annullata mentre finiva: la copia non parte.
              if (!currentCoroutineContext().isActive) return@launch
              stateFlow.value = BackupShareUi.Ready(verified = prepared.stripped, direct = prepared.files.size - prepared.stripped)
              val send = ShareIntents.send(prepared.files)
              // Wave 3: mai dai Nascosti. Con un nascosto (o se non si sa) niente invio rapido e la scelta di sistema senza ritorno.
              val withHidden = hiddenAmong(ids).isNotEmpty()
              val quick = if (withHidden || target != null) emptyList() else quickFor(send)
              if (!currentCoroutineContext().isActive) return@launch
              when {
                withHidden -> offerLaunch(ShareLaunch(plainChooser(send), origin, prepared.lease, next()))
                target != null -> offerLaunch(ShareLaunch(send.setComponent(target.component), origin, prepared.lease, next(), target))
                // Senza app recenti: dritti alla scelta di sistema, nessun tocco in piu'.
                quick.isEmpty() -> offerLaunch(ShareLaunch(chooser(send), origin, prepared.lease, next()))
                else -> offerPick(
                  SharePick(
                    origin = origin,
                    choices = quick,
                    summary = QuickShareSummary(count = prepared.files.size, withoutLocation = removeLocation),
                    send = send,
                    lease = prepared.lease,
                    serial = next(),
                    ids = ids,
                  ),
                )
              }
              handed = true
            } finally {
              if (!handed) prepared.lease.release()
            }
          }
          is SharePreparation.Stopped -> stateFlow.value = BackupShareUi.Refused(
            message = shareStopText(context, prepared.stop),
            // L41: "Condividi con la posizione" solo se e' la posizione che non si toglie, e solo come scelta esplicita dell'utente.
            canShareWithLocation = removeLocation && prepared.stop in WITH_LOCATION_CHOICE,
          )
        }
      }
    }

    /** Una scelta dell'app di questo canale non ancora lanciata: non partira' piu', e la sua copia si toglie. */
    private fun dropPendingLaunch() {
      val pending = launchFlow.value ?: return
      if (pending.origin == origin && launchFlow.compareAndSet(pending, null)) pending.lease.release()
    }

    /** Wave 3: il foglio dell'invio rapido di questo canale ancora aperto: si chiude, e le sue copie si tolgono. */
    private fun dropPendingPick() {
      val pending = pickFlow.value ?: return
      if (pending.origin == origin && pickFlow.compareAndSet(pending, null)) pending.lease.release()
    }
  }

  /**
   * Le voci del viewer quando il backup non c'e' (nessun NAS, variante di misura): solo "Condividi", che rispetta "Rimuovi la posizione" come con
   * il backup (R4). Nessun'altra voce compare.
   */
  fun viewerActions(): BackupMediaActions = object : BackupMediaActions {
    override val capabilities: BackupMenuCapabilities = BackupMenuCapabilities(share = true)

    override fun perform(action: BackupMenuAction, id: MediaId) = Unit

    override val removeLocation: StateFlow<Boolean> get() = this@AppShares.removeLocation

    override val shareState: StateFlow<BackupShareUi> get() = viewer.state

    override fun share(ids: List<MediaId>) = viewer.start(ids)

    override fun shareWithLocation() = viewer.shareWithLocation()

    override fun dismissShare() = viewer.cancel()

    override fun hideShareNotice() = viewer.hideNotice()
  }

  private companion object {
    /** Le fermate per cui ha senso offrire "Condividi con la posizione" (la posizione non si toglie da questo file). */
    val WITH_LOCATION_CHOICE = setOf(ShareStop.CANNOT_REMOVE_LOCATION, ShareStop.LOCATION_REMAINS)
  }
}
