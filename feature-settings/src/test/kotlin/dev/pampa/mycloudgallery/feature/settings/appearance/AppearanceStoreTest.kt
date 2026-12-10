package dev.pampa.mycloudgallery.feature.settings.appearance

import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.account.AccountProfile
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.SharedAppearance
import dev.antigravity.fluidengine.foundation.AccentMode
import dev.antigravity.fluidengine.foundation.EngineAppearanceItem
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.storage.EngineAppearanceLayer
import dev.antigravity.fluidengine.storage.EngineLocalAppearance
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * L'archivio dell'aspetto (Fase 6A, D-R35-4): le regole dell'engine (`EngineLocalAppearance`, F8.78) sopra le preferenze dell'app e il tema comune di
 * Pampa Store (F10.8, letto a mano). Senza Store (`NoStore`, i familiari) vale solo la scelta dell'app; con lo Store un tocco e' un'eccezione di
 * quest'app, il nero assoluto e l'aptica restano dell'app, «Torna a seguire Pampa Store» toglie le eccezioni. La copia salvata da' il primo valore
 * (niente lampeggio) e un file rovinato non rompe niente.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppearanceStoreTest {

  private class MapStorage(initial: Map<String, Any> = emptyMap()) : AppearanceStorage {
    var values: Map<String, Any> = initial
    var writes = 0

    override fun read(): Map<String, *> = values

    override fun write(values: Map<String, Any>) {
      this.values = values
      writes++
    }
  }

  private val storeLayer = EngineAppearanceLayer(themeMode = ThemeMode.DARK, accent = "#0a84ff", glassPreference = 0.25f)

  private fun TestScope.store(storage: MapStorage = MapStorage(), layers: Flow<EngineAppearanceLayer?> = MutableStateFlow(null)): GalleryAppearanceStore {
    val store = GalleryAppearanceStore(storage, layers, scope = backgroundScope, io = UnconfinedTestDispatcher(testScheduler))
    runCurrent()
    return store
  }

  @Test
  fun senzaStore_valeSoloLaSceltaDellApp_eNonCeNessunaOrigine() = runTest {
    val storage = MapStorage()
    val store = store(storage)
    assertThat(store.state.value.shown).isEqualTo(EngineSettings())
    assertThat(store.state.value.origin).isNull()

    store.change(EngineSettings(themeMode = ThemeMode.DARK, amoledEnabled = true))
    runCurrent()
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(store.state.value.shown.amoledEnabled).isTrue()
    assertThat(store.state.value.origin).isNull()
    // Salvato: il tema, il nero, nessuna eccezione e nessuno strato dello Store.
    val saved = AppearanceCodec.decode(storage.values)
    assertThat(saved.app.own.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(saved.app.own.amoledEnabled).isTrue()
    assertThat(saved.app.local).isEmpty()
    assertThat(saved.lastLayer).isNull()
  }

  @Test
  fun conLoStore_ilTemaComuneVale_eUnToccoDiventaUnEccezioneDiQuestApp() = runTest {
    val layers = MutableStateFlow<EngineAppearanceLayer?>(storeLayer)
    val store = store(layers = layers)
    val shown = store.state.value.shown
    assertThat(shown.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(shown.accentMode).isEqualTo(AccentMode.CUSTOM_PRESET)
    assertThat(shown.customAccentName).isEqualTo("#0a84ff")
    assertThat(shown.glassPreference).isEqualTo(0.25f)
    val origin = store.state.value.origin!!
    assertThat(origin.isFromShared(EngineAppearanceItem.Theme)).isTrue()
    assertThat(origin.hasLocal).isFalse()

    // Un tocco su «Chiaro»: vale solo per quest'app, il resto segue lo Store.
    store.change(shown.copy(themeMode = ThemeMode.LIGHT))
    runCurrent()
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.LIGHT)
    assertThat(store.state.value.origin!!.isLocal(EngineAppearanceItem.Theme)).isTrue()
    assertThat(store.state.value.origin!!.isFromShared(EngineAppearanceItem.Accent)).isTrue()

    // Lo Store cambia l'accento: l'app lo segue (non e' un'eccezione), il tema resta quello scelto qui.
    layers.value = storeLayer.copy(accent = "#ff375f")
    runCurrent()
    assertThat(store.state.value.shown.customAccentName).isEqualTo("#ff375f")
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.LIGHT)

    // «Torna a seguire Pampa Store»: il tema torna quello dello Store.
    store.followShared()
    runCurrent()
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(store.state.value.origin!!.hasLocal).isFalse()
  }

  @Test
  fun conLoStore_ilNeroAssolutoELAptica_restanoDellApp_eNonSonoEccezioni() = runTest {
    val store = store(layers = MutableStateFlow(storeLayer))
    val shown = store.state.value.shown
    store.change(shown.copy(amoledEnabled = true))
    runCurrent()
    store.change(store.state.value.shown.copy(hapticsEnabled = false))
    runCurrent()
    assertThat(store.state.value.shown.amoledEnabled).isTrue()
    assertThat(store.state.value.shown.hapticsEnabled).isFalse()
    // Il tema resta quello dello Store (scuro), e nessuna voce e' diventata un'eccezione.
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(store.state.value.origin!!.hasLocal).isFalse()
  }

  @Test
  fun ilCursoreDelVetro_conLoStore_eUnEccezioneDiQuestApp() = runTest {
    val store = store(layers = MutableStateFlow(storeLayer))
    store.change(store.state.value.shown.copy(glassPreference = 0f))
    runCurrent()
    assertThat(store.state.value.shown.glassPreference).isEqualTo(0f)
    assertThat(store.state.value.origin!!.isLocal(EngineAppearanceItem.Glass)).isTrue()
  }

  @Test
  fun laCopiaSalvataDaIlPrimoValore_primaCheLoStoreRisponda() = runTest {
    val saved = SavedAppearance(EngineLocalAppearance(own = EngineSettings(hapticsEnabled = false)), lastLayer = storeLayer)
    val storage = MapStorage(AppearanceCodec.encode(saved))
    // Lo Store non ha ancora risposto (nessun valore): il tema e' gia' quello comune visto l'ultima volta.
    val store = store(storage, layers = emptyFlow())
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(store.state.value.shown.customAccentName).isEqualTo("#0a84ff")
    assertThat(store.state.value.shown.hapticsEnabled).isFalse()
    assertThat(store.state.value.origin).isNotNull()
  }

  @Test
  fun loStoreTolto_siTornaAlTemaDellApp_eLaCopiaLoRicorda() = runTest {
    val storage = MapStorage()
    val layers = MutableStateFlow<EngineAppearanceLayer?>(storeLayer)
    val store = store(storage, layers)
    assertThat(store.state.value.shown.themeMode).isEqualTo(ThemeMode.DARK)
    layers.value = null
    runCurrent()
    assertThat(store.state.value.shown).isEqualTo(EngineSettings())
    assertThat(store.state.value.origin).isNull()
    assertThat(AppearanceCodec.decode(storage.values).lastLayer).isNull()
  }

  @Test
  fun unaSceltaUgualeAQuellaMostrata_nonScriveNiente() = runTest {
    val storage = MapStorage()
    val store = store(storage)
    val before = storage.writes
    store.change(store.state.value.shown)
    runCurrent()
    assertThat(storage.writes).isEqualTo(before)
  }

  @Test
  fun laCodifica_andataERitorno_eUnFileRovinatoValeDiSerie() {
    val saved = SavedAppearance(
      app = EngineLocalAppearance(
        own = EngineSettings(
          themeMode = ThemeMode.DARK,
          accentMode = AccentMode.CUSTOM_PRESET,
          customAccentName = "ocean",
          dynamicColorEnabled = false,
          amoledEnabled = true,
          hapticsEnabled = false,
          glassPreference = 0.1f,
        ),
        local = setOf(EngineAppearanceItem.Theme, EngineAppearanceItem.Glass),
      ),
      lastLayer = storeLayer.copy(textScale = 1.2f, highContrast = true, reducedMotion = false, followShared = false),
    )
    assertThat(AppearanceCodec.decode(AppearanceCodec.encode(saved))).isEqualTo(saved)

    val broken = mapOf(
      AppearanceCodec.THEME to "VIOLA",
      AppearanceCodec.ACCENT_MODE to 7,
      AppearanceCodec.PURE_BLACK to "si",
      AppearanceCodec.GLASS to Float.NaN,
      AppearanceCodec.HAPTICS_STRENGTH to 99f,
      AppearanceCodec.LOCAL to setOf("Theme", "UnaVoceDiDomani"),
      AppearanceCodec.LAYER_PRESENT to "true",
    )
    val decoded = AppearanceCodec.decode(broken)
    assertThat(decoded.app.own.themeMode).isEqualTo(ThemeMode.SYSTEM)
    assertThat(decoded.app.own.accentMode).isEqualTo(AccentMode.BRAND)
    assertThat(decoded.app.own.amoledEnabled).isFalse()
    assertThat(decoded.app.own.glassPreference).isNull()
    assertThat(decoded.app.own.hapticsStrength).isAtMost(2f)
    assertThat(decoded.app.local).containsExactly(EngineAppearanceItem.Theme)
    // `layer_present` deve essere un si' vero: una stringa non accende lo strato.
    assertThat(decoded.lastLayer).isNull()
  }

  @Test
  fun ilTemaComuneSiLeggeAMano_nullSenzaStore() {
    val appearance = SharedAppearance(version = 3, global = mapOf("appearance.mode" to "dark", "appearance.accent" to "#0a84ff"), override = null, followGlobal = true)
    assertThat(PampaLayers.of(AccountState.NoStore, appearance)).isNull()
    val signedOut = PampaLayers.of(AccountState.SignedOut, appearance)!!
    assertThat(signedOut.themeMode).isEqualTo(ThemeMode.DARK)
    assertThat(signedOut.accent).isEqualTo("#0a84ff")
    val signedIn = PampaLayers.of(AccountState.SignedIn(AccountProfile(id = "a1", displayName = "Marta", initials = "M", recovery = false)), appearance)
    assertThat(signedIn).isEqualTo(signedOut)
    // Uno Store vecchio senza aspetto comune: lo strato c'e' ma non sceglie niente.
    assertThat(PampaLayers.of(AccountState.StoreTooOld("state"), SharedAppearance.EMPTY)!!.isEmpty).isTrue()
  }
}
