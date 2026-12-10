package dev.pampa.mycloudgallery.feature.settings.appearance

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.PampaAccount
import dev.antigravity.fluidengine.account.PampaAppearance
import dev.antigravity.fluidengine.account.SharedAppearance
import dev.antigravity.fluidengine.foundation.EngineAppearanceItem
import dev.antigravity.fluidengine.foundation.EngineAppearanceOrigin
import dev.antigravity.fluidengine.foundation.EngineHapticsStrength
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.storage.EngineAppearanceLayer
import dev.antigravity.fluidengine.storage.EngineLocalAppearance
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAppearance
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// L'ASPETTO DELL'APP (Fase 6A, D-R35-4; Cantiere 8, punto 4). Tema (Sistema, Chiaro, Scuro), «Nero assoluto» per gli schermi OLED, l'accento, l'aptica e il
// cursore del vetro, scelti in Impostazioni › Aspetto e dipinti da `MyCloudGalleryTheme(settings = …)` alla radice (MainActivity). Con Pampa Store le scelte
// seguono il tema comune (F10.8) e un tocco nella pagina vale **solo per quest'app** (l'eccezione locale F8.78): le regole sono quelle dell'engine,
// `EngineLocalAppearance` (chi vince, voce per voce: eccezione locale, poi eccezione dell'app nello Store, poi tema comune, poi i valori dell'app).
//
// Il tema comune si legge **a mano**, senza `ServiceLoader` (D-R35-4): `PampaAccount.appearance` tradotto con `PampaAppearance.layerOf`; `EngineSettingsStore`
// (che lo farebbe da se' con `ServiceLoader`) la galleria non lo usa. Senza Store (`NoStore`, i familiari che non lo hanno) lo strato e' `null` e vale solo
// la scelta dell'app: nessuna differenza da prima. Niente rete (engine-account parla solo con lo Store firmato), nessun dato personale: solo nomi di
// costanti, numeri e un colore. Le scelte stanno in un file di preferenze dell'app, mai sincronizzate.

/** Cosa dipinge il tema ([shown]) e chi decide ogni voce con Pampa Store ([origin], `null` senza Store), per la pagina Aspetto. */
data class AppearanceState(
  val shown: EngineSettings = EngineSettings(),
  val origin: EngineAppearanceOrigin? = null,
)

/**
 * L'aspetto dell'app: lo legge la radice (il tema) e lo scrive la pagina Aspetto. Revisione della Wave 3 (M1): e' anche la porta [GalleryAppearance] di
 * `core-designsystem`, che Hilt da' al selettore, alla ricezione delle condivisioni e al widget (lo stesso aspetto dappertutto).
 */
interface AppearanceSettings : GalleryAppearance {

  /** Il valore di adesso, gia' pronto al primo fotogramma (dalla copia salvata: il tema non lampeggia all'avvio). */
  val state: StateFlow<AppearanceState>

  override val current: EngineSettings get() = state.value.shown

  override val changes: Flow<EngineSettings> get() = state.map { it.shown }.distinctUntilChanged()

  /** Un tocco nella pagina: la pagina mostrava [AppearanceState.shown] e chiede [next]. Con lo Store diventa un'eccezione di quest'app. */
  fun change(next: EngineSettings)

  /** «Torna a seguire Pampa Store»: tolte le eccezioni di quest'app, le voci tornano quelle dello Store. */
  fun followShared()

  /**
   * Rilegge il tema comune dallo Store, in sottofondo: la radice lo chiama a ogni ritorno in primo piano (un cambio fatto nello Store mentre l'app era
   * chiusa si vede subito). Senza Store non fa niente di visibile.
   */
  override fun refreshShared()
}

/** Quello che si salva: le scelte dell'app con le sue eccezioni, e l'ultimo strato comune visto (per il primo fotogramma). */
data class SavedAppearance(
  val app: EngineLocalAppearance = EngineLocalAppearance(),
  val lastLayer: EngineAppearanceLayer? = null,
)

/** Dove si salvano le scelte: un file di preferenze dell'app; nelle prove una mappa. */
interface AppearanceStorage {
  fun read(): Map<String, *>

  fun write(values: Map<String, Any>)
}

/**
 * Le scelte in chiavi piatte (stringhe, si'/no, numeri). Una voce che non si capisce (un nome di un engine piu' nuovo, un tipo sbagliato, un file
 * rovinato) vale quella di serie su quel campo: l'app non si rompe e non perde le altre scelte.
 */
object AppearanceCodec {
  const val THEME = "theme"
  const val ACCENT_MODE = "accent_mode"
  const val ACCENT_NAME = "accent_name"
  const val DYNAMIC = "dynamic_color"
  const val PURE_BLACK = "pure_black"
  const val HAPTICS = "haptics"
  const val HAPTICS_STRENGTH = "haptics_strength"
  const val GLASS = "glass"
  const val TEXT_SCALE = "text_scale"
  const val CONTRAST = "high_contrast"
  const val MOTION = "reduced_motion"
  const val LOCAL = "local_items"

  /** L'ultimo strato di Pampa Store, con il prefisso `layer_`; `layer_present` falso o assente = nessuno strato (nessuno Store). */
  const val LAYER_PRESENT = "layer_present"
  const val LAYER_THEME = "layer_theme"
  const val LAYER_ACCENT = "layer_accent"
  const val LAYER_GLASS = "layer_glass"
  const val LAYER_TEXT_SCALE = "layer_text_scale"
  const val LAYER_CONTRAST = "layer_high_contrast"
  const val LAYER_MOTION = "layer_reduced_motion"
  const val LAYER_FOLLOW = "layer_follow"

  fun encode(saved: SavedAppearance): Map<String, Any> = buildMap<String, Any> {
    val own = saved.app.own
    put(THEME, own.themeMode.name)
    put(ACCENT_MODE, own.accentMode.name)
    put(ACCENT_NAME, own.customAccentName)
    put(DYNAMIC, own.dynamicColorEnabled)
    put(PURE_BLACK, own.amoledEnabled)
    put(HAPTICS, own.hapticsEnabled)
    put(HAPTICS_STRENGTH, own.hapticsStrength)
    own.glassPreference?.let { put(GLASS, it) }
    put(TEXT_SCALE, own.textScale)
    put(CONTRAST, own.highContrast)
    put(MOTION, own.reducedMotion)
    put(LOCAL, EngineAppearanceItem.namesOf(saved.app.local))
    val layer = saved.lastLayer
    put(LAYER_PRESENT, layer != null)
    if (layer != null) {
      layer.themeMode?.let { put(LAYER_THEME, it.name) }
      layer.accent?.let { put(LAYER_ACCENT, it) }
      layer.glassPreference?.let { put(LAYER_GLASS, it) }
      layer.textScale?.let { put(LAYER_TEXT_SCALE, it) }
      layer.highContrast?.let { put(LAYER_CONTRAST, it) }
      layer.reducedMotion?.let { put(LAYER_MOTION, it) }
      put(LAYER_FOLLOW, layer.followShared)
    }
  }

  fun decode(values: Map<String, *>): SavedAppearance {
    val defaults = EngineSettings()
    val own = EngineSettings(
      themeMode = enumOf(values[THEME], defaults.themeMode),
      accentMode = enumOf(values[ACCENT_MODE], defaults.accentMode),
      customAccentName = (values[ACCENT_NAME] as? String)?.takeIf { it.isNotBlank() } ?: defaults.customAccentName,
      dynamicColorEnabled = values[DYNAMIC] as? Boolean ?: defaults.dynamicColorEnabled,
      amoledEnabled = values[PURE_BLACK] as? Boolean ?: defaults.amoledEnabled,
      hapticsEnabled = values[HAPTICS] as? Boolean ?: defaults.hapticsEnabled,
      hapticsStrength = finite(values[HAPTICS_STRENGTH])?.coerceIn(EngineHapticsStrength.Range) ?: defaults.hapticsStrength,
      glassPreference = finite(values[GLASS])?.coerceIn(0f, 1f),
      textScale = finite(values[TEXT_SCALE])?.takeIf { it > 0f } ?: defaults.textScale,
      highContrast = values[CONTRAST] as? Boolean ?: defaults.highContrast,
      reducedMotion = values[MOTION] as? Boolean ?: defaults.reducedMotion,
    )
    val local = EngineAppearanceItem.fromNames((values[LOCAL] as? Set<*>)?.filterIsInstance<String>())
    val layer = if (values[LAYER_PRESENT] == true) {
      EngineAppearanceLayer(
        themeMode = (values[LAYER_THEME] as? String)?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } },
        accent = (values[LAYER_ACCENT] as? String)?.takeIf { it.isNotBlank() },
        glassPreference = finite(values[LAYER_GLASS])?.coerceIn(0f, 1f),
        textScale = finite(values[LAYER_TEXT_SCALE])?.takeIf { it > 0f },
        highContrast = values[LAYER_CONTRAST] as? Boolean,
        reducedMotion = values[LAYER_MOTION] as? Boolean,
        followShared = values[LAYER_FOLLOW] as? Boolean ?: true,
      )
    } else {
      null
    }
    return SavedAppearance(EngineLocalAppearance(own = own, local = local), layer)
  }

  private inline fun <reified E : Enum<E>> enumOf(value: Any?, fallback: E): E =
    (value as? String)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: fallback

  private fun finite(value: Any?): Float? = (value as? Number)?.toFloat()?.takeIf { it.isFinite() }
}

/**
 * Il tema comune di Pampa Store per quest'app (F10.8), **senza `ServiceLoader`**: `PampaAccount.appearance` tradotto con `PampaAppearance.layerOf`, e
 * `null` senza Store (`NoStore`: anche uno Store firmato da altri, critica M1). Una funzione pura: le prove la controllano stato per stato.
 */
object PampaLayers {
  fun of(state: AccountState, appearance: SharedAppearance): EngineAppearanceLayer? =
    if (state is AccountState.NoStore) null else PampaAppearance.layerOf(appearance)
}

/**
 * Lo strato comune che cambia nel tempo: prima una lettura vera dallo Store (prima di quella, `NoStore` e' solo il valore di partenza del cliente e
 * resta la copia salvata, cosi' il tema non torna per un attimo a quello dell'app), poi a ogni avviso dello Store (`PampaAccountChangedReceiver`, al
 * piu' una rilettura al secondo) e a ogni installazione o rimozione dello Store.
 */
internal fun pampaSharedLayers(context: Context): Flow<EngineAppearanceLayer?> = flow {
  try {
    PampaAccount.refresh(context)
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    // Lo Store non ha risposto: si segue lo stato che il cliente sa (al piu' `NoStore`, cioe' il tema dell'app).
  }
  emitAll(combine(PampaAccount.state(context), PampaAccount.appearance(context)) { state, appearance -> PampaLayers.of(state, appearance) }.distinctUntilChanged())
}

/**
 * L'aspetto dell'app sopra un [AppearanceStorage] e lo strato comune [sharedLayers]. Il valore di partenza viene dalla copia salvata (scelte e ultimo
 * strato), quindi e' pronto prima del primo fotogramma; lo strato vero arriva dopo, da [scope]. Le scritture vanno su [io] e si raccolgono: muovendo il
 * cursore del vetro si scrive l'ultimo valore, non uno per fotogramma.
 */
class GalleryAppearanceStore(
  private val storage: AppearanceStorage,
  sharedLayers: Flow<EngineAppearanceLayer?>,
  private val scope: CoroutineScope,
  io: CoroutineContext = Dispatchers.IO,
  private val refresh: suspend () -> Unit = {},
) : AppearanceSettings {

  private val lock = Any()
  private var saved: SavedAppearance = runCatching { AppearanceCodec.decode(storage.read()) }.getOrDefault(SavedAppearance())
  private val mutableState = MutableStateFlow(stateOf(saved))
  private val pending = MutableStateFlow<SavedAppearance?>(null)

  override val state: StateFlow<AppearanceState> = mutableState.asStateFlow()

  init {
    scope.launch(io) {
      pending.filterNotNull().collect { snapshot -> runCatching { storage.write(AppearanceCodec.encode(snapshot)) } }
    }
    scope.launch {
      sharedLayers.collect { layer ->
        update { it.copy(lastLayer = layer) }
      }
    }
  }

  override fun change(next: EngineSettings) {
    update { current ->
      val shown = current.app.shown(current.lastLayer)
      if (next == shown) current else current.copy(app = current.app.change(current.lastLayer, shown, next))
    }
  }

  override fun followShared() {
    update { current -> current.copy(app = current.app.followShared()) }
  }

  override fun refreshShared() {
    scope.launch {
      try {
        refresh()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Lo Store non ha risposto: resta lo strato di prima.
      }
    }
  }

  private fun update(transform: (SavedAppearance) -> SavedAppearance) {
    synchronized(lock) {
      val next = transform(saved)
      if (next == saved) return
      saved = next
      mutableState.value = stateOf(next)
      pending.value = next
    }
  }

  private fun stateOf(saved: SavedAppearance): AppearanceState =
    AppearanceState(shown = saved.app.shown(saved.lastLayer), origin = saved.app.origin(saved.lastLayer))
}

/** [AppearanceStorage] sopra le preferenze dell'app (un file privato, mai nel backup: `allowBackup="false"`). */
internal class SharedPrefsAppearanceStorage(context: Context) : AppearanceStorage {

  private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

  override fun read(): Map<String, *> = prefs.all

  override fun write(values: Map<String, Any>) {
    val editor = prefs.edit().clear()
    for ((key, value) in values) {
      when (value) {
        is String -> editor.putString(key, value)
        is Boolean -> editor.putBoolean(key, value)
        is Float -> editor.putFloat(key, value)
        is Int -> editor.putInt(key, value)
        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
      }
    }
    // Gia' fuori dal filo principale: `commit` scrive adesso, e la scrittura dopo parte solo a questa finita.
    editor.commit()
  }

  companion object {
    const val FILE: String = "mcg_appearance"
  }
}

/** L'adattatore che le Impostazioni legano da sole: `:app` inietta [AppearanceSettings] alla radice (il tema). */
@Module
@InstallIn(SingletonComponent::class)
object AppearanceSettingsModule {

  @Provides
  @Singleton
  fun appearanceSettings(@ApplicationContext context: Context): AppearanceSettings = GalleryAppearanceStore(
    storage = SharedPrefsAppearanceStorage(context),
    sharedLayers = pampaSharedLayers(context.applicationContext),
    // Vive quanto il processo, come l'archivio: e' un singleton.
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    refresh = { PampaAccount.refresh(context.applicationContext) },
  )

  /**
   * Revisione della Wave 3 (M1): lo stesso archivio come porta dell'aspetto per chi dipinge fuori dalle Impostazioni (selettore, ricezione delle
   * condivisioni, widget): un solo archivio per processo.
   */
  @Provides
  fun galleryAppearance(settings: AppearanceSettings): GalleryAppearance = settings
}
