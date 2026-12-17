package dev.pampa.mycloudgallery.navigation

import android.content.res.Resources
import dev.antigravity.fluidengine.ui.fluid.icons.CleaningServices
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.Event
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Folder
import dev.antigravity.fluidengine.ui.fluid.icons.Sync
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.Trips
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.designsystem.icons.Flight
import dev.pampa.mycloudgallery.core.designsystem.icons.FolderDelete
import dev.pampa.mycloudgallery.core.designsystem.state.PhoneTrash
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStore
import dev.pampa.mycloudgallery.core.personal.settings.SyncedCollectionsSettings
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumPeople
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumScreensClock
import dev.pampa.mycloudgallery.feature.albums.sections.AlbumEntryTarget
import dev.pampa.mycloudgallery.feature.albums.sections.AlbumsSectionSources
import dev.pampa.mycloudgallery.feature.albums.sections.SectionData
import dev.pampa.mycloudgallery.feature.backup.contract.BackupScreen
import dev.pampa.mycloudgallery.feature.library.collections.CollectionEntry
import dev.pampa.mycloudgallery.feature.library.collections.CollectionEntryGroup
import dev.pampa.mycloudgallery.feature.library.collections.CollectionItemsSource
import dev.pampa.mycloudgallery.feature.library.collections.CollectionSections
import dev.pampa.mycloudgallery.feature.library.collections.CollectionsLayoutStore
import dev.pampa.mycloudgallery.feature.library.collections.CollectionsSectionProvider
import dev.pampa.mycloudgallery.feature.library.collections.EntryShape
import dev.pampa.mycloudgallery.feature.library.collections.MemoryCollectionsLayoutStore
import dev.pampa.mycloudgallery.feature.library.utility.utilityCountsFlow
import dev.pampa.mycloudgallery.feature.library.utility.utilityEntryGroup
import dev.pampa.mycloudgallery.feature.nas.contract.NasScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import dev.pampa.mycloudgallery.feature.albums.R as AlbumsR
import dev.pampa.mycloudgallery.feature.nas.R as NasR

// LE SEZIONI DELLE RACCOLTE COME FORNITORI (Fase 7, P13; D33, §2.7; P11: "un fornitore per sezione", "il ponte extraGroups tolto"). Ogni sezione e' un
// `CollectionsSectionProvider` legato con `@IntoSet` (`CollectionsSectionsModule`): Album, Album smart e Viaggi dai dati di feature-albums
// (`AlbumsSectionSources`, P10, con `toGroup()`), Cartelle NAS (prima "Sul NAS", passato come `extraGroups`), Utility con "Libera spazio" (P8 e Fase 5) e
// "Da tenere al sicuro" senza voci: gli Eliminati di recente stanno ora nell'Utility (D24, D26), una volta sola. I codici delle voci sono stabili e non
// portano mai un dato dell'utente; li riconoscono `onOpenEntry` ed `entryDetail` in `AppNavHost`.

/** La trasformazione campo per campo dei dati di feature-albums nel gruppo delle Raccolte (i due moduli non si conoscono, P10-7). */
internal fun SectionData.toGroup(): CollectionEntryGroup = CollectionEntryGroup(
  title = title,
  entries = entries.map { CollectionEntry(it.code, it.title, it.subtitle, it.icon, it.tone, it.badge, it.trailing, cover = it.cover) },
  code = code,
  hideable = hideable,
  hint = hint,
)

/**
 * I1 (fase I): la sezione Viaggi nella galleria delle Raccolte. Un viaggio o un evento e' una scheda larga con la copertina e, sotto il titolo (che ha gia'
 * il posto e il mese), una riga piccola sola: "Viaggio" o "Evento" ([tripKind]); "Tutti i viaggi" e' il "tutti" della sezione; la riga "nessun viaggio con
 * la posizione" un invito. La frase intera ("Viaggio · 640 elementi") resta per TalkBack.
 */
internal fun SectionData.toTripsGroup(tripKind: (CollectionEntry) -> String?): CollectionEntryGroup {
  val base = toGroup()
  val hasTrips = base.entries.any { AlbumEntryTarget.parse(it.code).let { t -> t is AlbumEntryTarget.Trip && t.id != null } }
  return base.copy(
    entries = base.entries.map { entry ->
      when (val target = AlbumEntryTarget.parse(entry.code)) {
        is AlbumEntryTarget.Trip -> if (target.id != null) {
          entry.copy(shape = EntryShape.Card, caption = tripKind(entry))
        } else {
          // "Tutti i viaggi" con dei viaggi da mostrare e' il "tutti"; da sola (nessun viaggio con la posizione) e' l'invito.
          entry.copy(shape = if (hasTrips) EntryShape.More else EntryShape.Notice)
        }
        else -> entry.copy(shape = EntryShape.Notice)
      }
    },
  )
}

/** Un fornitore da un codice e da un flusso. */
internal class FlowSection(override val code: String, override val group: StateFlow<CollectionEntryGroup?>) : CollectionsSectionProvider

/**
 * Le sezioni di `:app`. [nasConfigured]: il NAS e' collegato (senza, Cartelle NAS non c'e'); [operations]: le operazioni sui file in corso (il numero
 * sulla voce "Operazioni in corso"); [freeSpace]: c'e' "Libera spazio" (solo con il backup); [canTrash]: c'e' un cestino (di sistema o del NAS).
 */
class AppCollectionsSections(
  private val resources: Resources,
  albums: Albums,
  trips: Trips,
  people: AlbumPeople,
  clock: AlbumScreensClock,
  items: CollectionItemsSource,
  nasConfigured: Flow<Boolean>,
  operations: Flow<Int>,
  private val freeSpace: Boolean,
  private val canTrash: Boolean,
  /** D-3: il cestino di questo telefono (su Samsung quello di Galleria), per la frase della voce "Eliminati di recente". */
  private val phoneTrash: PhoneTrash,
  scope: CoroutineScope,
) {
  private val sources = AlbumsSectionSources(resources, albums, trips, people, clock, scope)

  val albums: CollectionsSectionProvider = FlowSection(CollectionSections.ALBUMS, sources.albums.mapState(scope) { it?.toGroup() })

  val smart: CollectionsSectionProvider = FlowSection(CollectionSections.SMART, sources.smart.mapState(scope) { it?.toGroup() })

  val trips: CollectionsSectionProvider = FlowSection(CollectionSections.TRIPS, sources.trips.mapState(scope) { it?.toTripsGroup(::tripKind) })

  /** I1: "Viaggio" o "Evento", dall'icona della voce (quella che feature-albums da' ai due tipi). */
  private fun tripKind(entry: CollectionEntry): String? = when (entry.icon) {
    FluidIcons.Flight -> resources.getString(AlbumsR.string.trips_kind_trip)
    FluidIcons.Event -> resources.getString(AlbumsR.string.trips_kind_event)
    else -> null
  }

  /** Cartelle NAS (D33: "oggi Sul NAS"): le quattro pagine della 4B, solo con il NAS collegato. */
  val nas: CollectionsSectionProvider = FlowSection(
    CollectionSections.NAS,
    combine(nasConfigured, operations) { configured, active -> if (configured) nasGroup(active) else null }.stateIn(scope, SharingStarted.Eagerly, null),
  )

  /** Utility (D24): Screenshot, Video, Modificate, WhatsApp, Doppioni, Eliminati di recente, e "Libera spazio" della Fase 5 nello stesso gruppo. */
  val utility: CollectionsSectionProvider = FlowSection(
    CollectionSections.UTILITY,
    items.utilityCountsFlow().map { counts -> utilityEntryGroup(resources, counts, canTrash, freeSpaceEntries(), phoneTrash) }.stateIn(scope, SharingStarted.Eagerly, null),
  )

  /** "Da tenere al sicuro" senza voci: gli Eliminati di recente si aprono dall'Utility (D26), una volta sola nelle Raccolte. */
  val safe: CollectionsSectionProvider = FlowSection(CollectionSections.SAFE, MutableStateFlow(CollectionEntryGroup("", emptyList(), code = CollectionSections.SAFE)))

  val all: List<CollectionsSectionProvider> get() = listOf(albums, smart, trips, nas, utility, safe)

  private fun freeSpaceEntries(): List<CollectionEntry> = if (!freeSpace) emptyList() else listOf(
    CollectionEntry(
      BackupScreen.FREE_SPACE.route, resources.getString(R.string.fiveb_free_space_title), resources.getString(R.string.fiveb_free_space_subtitle),
      FluidIcons.CleaningServices, FluidTone.Primary,
    ),
  )

  private fun nasGroup(active: Int): CollectionEntryGroup = CollectionEntryGroup(
    title = resources.getString(NasR.string.nas_hub_group),
    entries = listOf(
      CollectionEntry(NasScreen.FOLDERS.route, resources.getString(NasR.string.nas_hub_folders_title), resources.getString(NasR.string.nas_hub_folders_subtitle), FluidIcons.Folder, FluidTone.Primary),
      CollectionEntry(NasScreen.SPACE.route, resources.getString(NasR.string.nas_hub_space_title), resources.getString(NasR.string.nas_hub_space_subtitle), FluidIcons.Dns, FluidTone.Info),
      // Giro 1 (CU-22): «Cestino del NAS» con la cartella barrata, cosi' non e' un secondo «Eliminati di recente» uguale a quello del telefono (Utility).
      CollectionEntry(
        NasScreen.TRASH.route, resources.getString(R.string.collections_nas_trash), resources.getString(NasR.string.nas_hub_trash_subtitle),
        FluidIcons.FolderDelete, FluidTone.Danger,
      ),
      CollectionEntry(
        NasScreen.OPERATIONS.route,
        resources.getString(NasR.string.nas_hub_ops_title),
        if (active > 0) resources.getQuantityString(NasR.plurals.nas_hub_ops_subtitle_active, active, GalleryNumbers.format(active)) else resources.getString(NasR.string.nas_hub_ops_subtitle_none),
        FluidIcons.Sync,
        FluidTone.Success,
        badge = active,
      ),
    ),
    code = CollectionSections.NAS,
  )

  private fun <T, R> StateFlow<T>.mapState(scope: CoroutineScope, transform: (T) -> R): StateFlow<R> =
    map(transform).stateIn(scope, SharingStarted.Eagerly, transform(value))

  internal companion object {
    /** Nessun NAS: Cartelle NAS non c'e'. */
    val NO_OPERATIONS: Flow<Int> = flowOf(0)
  }
}

/**
 * L'ordine e la visibilita' delle sezioni (P11) sopra `SyncedCollectionsSettings` di core-personal (`collections_order`, `collections_hidden:<codice>`,
 * sincronizzati fra i dispositivi dell'account), dal registro dei dati personali che c'e' solo con il NAS agganciato ([stores]). **Prima** del registro le
 * scelte valgono subito in memoria e, appena il registro c'e', vi entrano (come `PersonalSettingsHub` per `search_order`): niente si perde e niente
 * aspetta la sincronizzazione.
 *
 * **RC-2** (revisione di fine Fase 7): finche' una scelta non e' nel registro **vale quella dell'utente**, non quella del registro. Prima, appena il registro
 * compariva, `order` passava a quello del registro (ancora vuoto) e la scelta tornava per un attimo l'ordine predefinito; e una consegna fallita (disco
 * pieno) non si ritentava fino alla scelta dopo. Adesso la scelta non consegnata prevale, e la consegna si ritenta a intervalli.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppCollectionsLayoutStore(
  stores: StateFlow<PersonalStore?>,
  private val scope: CoroutineScope,
  /** Ogni quanto si ritenta una consegna fallita (la prova lo accorcia). */
  private val retryMs: Long = RETRY_MS,
) : CollectionsLayoutStore {
  private val synced: StateFlow<SyncedCollectionsSettings?> = stores
    .map { store -> store?.let { SyncedCollectionsSettings(it, scope) } }
    .stateIn(scope, SharingStarted.Eagerly, null)
  private val local = MemoryCollectionsLayoutStore()
  private val pending = Mutex()

  /** Una scrittura alla volta nel registro, fra la consegna e le scelte nuove; si prende sempre **prima** di [pending]. */
  private val writes = Mutex()

  /**
   * Le scelte non ancora nel registro: prevalgono su quello che il registro dice. Si sostituisce sotto [pending], a **ogni** scelta e consegna. Non e' una
   * `data class` apposta: due istanze non sono mai uguali, quindi chi ascolta ricalcola sempre, anche se era in ritardo e ne ha saltate alcune (con un
   * valore tornato uguale a prima lo schermo restava fermo sull'ordine vecchio: ricontrollo del 17/12).
   */
  private class Undelivered(val order: List<String>?, val hidden: Map<String, Boolean>)

  private val undelivered = MutableStateFlow(Undelivered(order = null, hidden = emptyMap()))

  // Review di Wave C (P2-1): i flussi dicono solo QUANDO ricalcolare. I valori si rileggono qui, prima le scelte non consegnate e poi il registro: chi
  // scrive (la consegna e le scelte dirette) toglie la scelta dalle non consegnate solo dopo che il registro l'ha riletta, quindi almeno uno dei due ce
  // l'ha. Con i valori arrivati a `combine` quel passo poteva vedersi prima del registro, e per un attimo una sezione nascosta riappariva.
  override val order: StateFlow<List<String>> =
    combine(synced.flatMapLatest { s -> s?.order ?: local.order }, undelivered) { _, _ ->
      undelivered.value.order ?: (synced.value?.order ?: local.order).value
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

  override val hidden: StateFlow<Set<String>> =
    combine(synced.flatMapLatest { s -> s?.hidden ?: local.hidden }, undelivered) { _, _ ->
      val mine = undelivered.value.hidden
      val shared = (synced.value?.hidden ?: local.hidden).value
      if (mine.isEmpty()) shared else shared.filterTo(HashSet()) { it !in mine } + mine.filterValues { it }.keys
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

  init {
    // Le scelte fatte prima del registro vi entrano appena c'e' (una volta: poi si scrive direttamente li'); una consegna che non riesce si ritenta.
    scope.launch { synced.filterNotNull().collect { deliverUntilDone(it) } }
  }

  /**
   * Con il registro la scelta vi entra subito e, se non riesce, l'eccezione arriva a chi chiama. Torna quando [order] la dice: chi ne ha altre in
   * volo (`CollectionsLayoutController`) non si vede ripassare davanti quella di prima. Scrittura e passaggio di consegne vanno insieme anche se chi ha
   * scelto se ne va (scheda chiusa): se no la scelta vecchia in attesa rientrerebbe nel registro sopra questa.
   */
  override suspend fun setOrder(codes: List<String>) {
    val settings = synced.value
    if (settings != null) {
      val clean = codes.filter(CollectionSections::isValidCode).distinct().take(CollectionSections.MAX_SECTIONS)
      withContext(NonCancellable) {
        writes.withLock {
          settings.setOrder(clean)
          // Come nella consegna: una scelta vecchia non riuscita a entrare cede il posto solo quando il registro ha riletto questa.
          settings.order.settle { it == clean }
          pending.withLock { undelivered.value = Undelivered(order = null, undelivered.value.hidden) }
        }
      }
      order.settle { it == clean }
      return
    }
    pending.withLock {
      local.setOrder(codes)
      undelivered.value = Undelivered(local.order.value, undelivered.value.hidden)
    }
    deliverIfArrived()
    order.settle { it == local.order.value }
  }

  /** Come [setOrder]. */
  override suspend fun setHidden(code: String, hidden: Boolean) {
    // Come il deposito in memoria e il registro: un codice sconosciuto e le sezioni che non si nascondono mai (Album, D33) non entrano da nessuna parte.
    if (!CollectionSections.isValidCode(code) || code in CollectionSections.neverHidden) return
    val settings = synced.value
    if (settings != null) {
      withContext(NonCancellable) {
        writes.withLock {
          settings.setHidden(code, hidden)
          settings.hidden.settle { (code in it) == hidden }
          pending.withLock { undelivered.value = Undelivered(undelivered.value.order, undelivered.value.hidden - code) }
        }
      }
      this.hidden.settle { (code in it) == hidden }
      return
    }
    pending.withLock {
      local.setHidden(code, hidden)
      undelivered.value = Undelivered(undelivered.value.order, undelivered.value.hidden + (code to hidden))
    }
    deliverIfArrived()
    this.hidden.settle { (code in it) == hidden }
  }

  /** Il registro puo' comparire mentre la scelta entra fra quelle in attesa: si consegna, senza far aspettare chi ha scelto (la scelta vale gia'). */
  private fun deliverIfArrived() {
    synced.value?.let { scope.launch { deliverUntilDone(it) } }
  }

  /** Aspetta che il flusso dica la scelta appena scritta, al piu' [SETTLE_MS]. */
  private suspend fun <T> StateFlow<T>.settle(chosen: (T) -> Boolean) {
    withTimeoutOrNull(SETTLE_MS) { first(chosen) }
  }

  /** Consegna finche' riesce (al piu' [MAX_ATTEMPTS] volte, ogni [RETRY_MS]): una scelta che non entra nel registro resta quella dell'utente. */
  private suspend fun deliverUntilDone(settings: SyncedCollectionsSettings) {
    var attempt = 0
    while (attempt++ < MAX_ATTEMPTS) {
      if (deliver(settings)) return
      delay(retryMs)
    }
  }

  /**
   * Consegna le scelte in attesa; vero se non resta niente (quelle che il registro non ha scritto restano in attesa per il tentativo dopo). Ogni scelta
   * si rilegge **sotto [writes]**, appena prima di scriverla: se nel frattempo l'utente ne ha scritta una piu' nuova, quella in attesa non c'e' piu'
   * e non la ricopre (review di Wave C, 16/12: una sezione rimostrata e poi nascosta durante la consegna tornava visibile, su tutti i dispositivi).
   */
  private suspend fun deliver(settings: SyncedCollectionsSettings): Boolean {
    try {
      writes.withLock {
        val order = undelivered.value.order ?: return@withLock
        settings.setOrder(order)
        // La scelta dell'utente cede il posto al registro solo quando il registro l'ha riletta: se no per un attimo si vedrebbe il valore di prima.
        settings.order.settle { it == order }
        pending.withLock { if (undelivered.value.order == order) undelivered.value = Undelivered(order = null, undelivered.value.hidden) }
      }
      for (code in undelivered.value.hidden.keys) {
        writes.withLock {
          val value = undelivered.value.hidden[code] ?: return@withLock
          settings.setHidden(code, value)
          settings.hidden.settle { (code in it) == value }
          pending.withLock {
            if (undelivered.value.hidden[code] == value) undelivered.value = Undelivered(undelivered.value.order, undelivered.value.hidden - code)
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.w(TAG) { "scelte delle Raccolte non ancora nel registro: ${e.javaClass.simpleName}" }
      return false
    }
    return undelivered.value.let { it.order == null && it.hidden.isEmpty() }
  }

  private companion object {
    const val TAG = "CollectionsLayout"
    const val MAX_ATTEMPTS = 20
    const val RETRY_MS = 15_000L

    /** Quanto si aspetta che il registro rilegga una scelta appena scritta, prima di lasciare il posto a lui. */
    const val SETTLE_MS = 3_000L
  }
}
