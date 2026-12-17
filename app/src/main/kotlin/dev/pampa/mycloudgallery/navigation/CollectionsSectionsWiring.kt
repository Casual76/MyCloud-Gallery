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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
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
  scope: CoroutineScope,
  /** Ogni quanto si ritenta una consegna fallita (la prova lo accorcia). */
  private val retryMs: Long = RETRY_MS,
) : CollectionsLayoutStore {
  private val synced: StateFlow<SyncedCollectionsSettings?> = stores
    .map { store -> store?.let { SyncedCollectionsSettings(it, scope) } }
    .stateIn(scope, SharingStarted.Eagerly, null)
  private val local = MemoryCollectionsLayoutStore()

  /** Una scrittura alla volta nel registro, fra la consegna e le scelte nuove. */
  private val writes = Mutex()

  /**
   * Tutto cio' che decide lo schermo, in **un valore solo**: quello che il registro [source] (o, senza, la memoria) ha detto per ultimo, e le scelte
   * dell'utente non ancora consegnate ([myOrder], [myHidden]), che prevalgono. Il registro entra da un punto solo (il primo `launch` di `init`) e una
   * scelta si toglie dalle non consegnate solo quando **qui** il registro la dice: nessuno legge il registro per conto suo, quindi lo schermo non puo'
   * mescolare due momenti diversi (revisioni di Wave C, 16 e 17/12: lampi della scelta vecchia, e lo schermo fermo su un valore superato).
   */
  private data class Known(
    val source: SyncedCollectionsSettings? = null,
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val myOrder: List<String>? = null,
    val myHidden: Map<String, Boolean> = emptyMap(),
  ) {
    val shownOrder: List<String> get() = myOrder ?: order
    val shownHidden: Set<String>
      get() = if (myHidden.isEmpty()) hidden else hidden.filterTo(HashSet()) { it !in myHidden } + myHidden.filterValues { it }.keys
    val allDelivered: Boolean get() = myOrder == null && myHidden.isEmpty()
  }

  private val known = MutableStateFlow(Known())

  override val order: StateFlow<List<String>> = known.map { it.shownOrder }.stateIn(scope, SharingStarted.Eagerly, emptyList())

  override val hidden: StateFlow<Set<String>> = known.map { it.shownHidden }.stateIn(scope, SharingStarted.Eagerly, emptySet())

  init {
    scope.launch {
      synced.flatMapLatest { s -> combine(s?.order ?: local.order, s?.hidden ?: local.hidden) { order, hidden -> Triple(s, order, hidden) } }
        .collect { (source, order, hidden) -> known.update { it.copy(source = source, order = order, hidden = hidden) } }
    }
    // Con il registro e qualcosa da consegnare si consegna. Riparte a ogni cambio: il registro che compare mentre l'utente sceglie non lascia indietro
    // niente, e dopo troppi tentativi falliti la scelta successiva fa riprovare anche quelle vecchie.
    scope.launch {
      combine(synced, known) { settings, now -> settings.takeUnless { now.allDelivered } }.collect { if (it != null) deliverUntilDone(it) }
    }
  }

  /**
   * Con il registro la scelta vi entra subito e, se non riesce, l'eccezione arriva a chi chiama. Torna quando [order] la dice: chi ne ha altre in
   * volo (`CollectionsLayoutController`) non si vede ripassare davanti quella di prima. Scrittura e passaggio di consegne vanno insieme anche se chi ha
   * scelto se ne va (scheda chiusa): se no la scelta vecchia in attesa rientrerebbe nel registro sopra questa.
   */
  override suspend fun setOrder(codes: List<String>) {
    val clean = codes.filter(CollectionSections::isValidCode).distinct().take(CollectionSections.MAX_SECTIONS)
    val settings = synced.value
    if (settings != null) {
      withContext(NonCancellable) {
        writes.withLock {
          val older = known.value.myOrder
          settings.setOrder(clean)
          // Come nella consegna: una scelta vecchia non riuscita a entrare cede il posto solo quando il registro dice questa.
          known.settle { it.source === settings && it.order == clean }
          known.update { if (it.myOrder === older) it.copy(myOrder = null) else it }
        }
      }
    } else {
      local.setOrder(clean)
      known.update { it.copy(myOrder = clean) }
    }
    order.settle { it == clean }
  }

  /** Come [setOrder]. */
  override suspend fun setHidden(code: String, hidden: Boolean) {
    // Come il deposito in memoria e il registro: un codice sconosciuto e le sezioni che non si nascondono mai (Album, D33) non entrano da nessuna parte.
    if (!CollectionSections.isValidCode(code) || code in CollectionSections.neverHidden) return
    val settings = synced.value
    if (settings != null) {
      withContext(NonCancellable) {
        writes.withLock {
          val older = known.value.myHidden[code]
          settings.setHidden(code, hidden)
          known.settle { it.source === settings && (code in it.hidden) == hidden }
          known.update { if (it.myHidden[code] == older) it.copy(myHidden = it.myHidden - code) else it }
        }
      }
    } else {
      local.setHidden(code, hidden)
      known.update { it.copy(myHidden = it.myHidden + (code to hidden)) }
    }
    this.hidden.settle { (code in it) == hidden }
  }

  /** Aspetta che il flusso dica la scelta appena fatta, al piu' [SETTLE_MS]. */
  private suspend fun <T> StateFlow<T>.settle(chosen: (T) -> Boolean) {
    withTimeoutOrNull(SETTLE_MS) { first(chosen) }
  }

  /**
   * Consegna a [settings] finche' riesce (al piu' [MAX_ATTEMPTS] volte, ogni [RETRY_MS]) e finche' il registro e' quello: una scelta che non vi entra
   * resta quella dell'utente.
   */
  private suspend fun deliverUntilDone(settings: SyncedCollectionsSettings) {
    var attempt = 0
    while (attempt++ < MAX_ATTEMPTS && synced.value === settings) {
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
        val mine = known.value.myOrder ?: return@withLock
        settings.setOrder(mine)
        // La scelta dell'utente cede il posto al registro solo quando il registro la dice: se no per un attimo si vedrebbe il valore di prima. Se intanto
        // il registro e' un altro, resta in attesa per quello nuovo.
        known.settle { it.source === settings && it.order == mine }
        known.update { if (it.source === settings && it.myOrder === mine) it.copy(myOrder = null) else it }
      }
      for (code in known.value.myHidden.keys) {
        writes.withLock {
          val mine = known.value.myHidden[code] ?: return@withLock
          settings.setHidden(code, mine)
          known.settle { it.source === settings && (code in it.hidden) == mine }
          known.update { if (it.source === settings && it.myHidden[code] == mine) it.copy(myHidden = it.myHidden - code) else it }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.w(TAG) { "scelte delle Raccolte non ancora nel registro: ${e.javaClass.simpleName}" }
      return false
    }
    return known.value.allDelivered
  }

  private companion object {
    const val TAG = "CollectionsLayout"
    const val MAX_ATTEMPTS = 20
    const val RETRY_MS = 15_000L

    /** Quanto si aspetta che il registro rilegga una scelta appena scritta, prima di lasciare il posto a lui. */
    const val SETTLE_MS = 3_000L
  }
}
