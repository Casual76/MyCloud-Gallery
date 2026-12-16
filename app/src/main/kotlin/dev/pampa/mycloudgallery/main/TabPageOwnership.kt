package dev.pampa.mycloudgallery.main

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTab

/**
 * Wave B1 (Fluid Engine R38, `FluidTabPages`): **di chi e' il fondale** che la pillola rifrange.
 *
 * Con le schede tenute vive da `FluidTabPages` le pagine composte sono piu' d'una: prima ogni scheda consegnava il suo fondale allo stesso posto
 * (`backdrop = it`) e vinceva l'ultima che si ricomponeva, anche se nascosta (una scheda nascosta che riceve dati nuovi si ricompone e
 * ri-consegna). Qui ogni scheda scrive **nel suo** posto e lo scaffold legge solo quello della scheda in vista ([get]): una scheda nascosta resta
 * composta, ma il suo fondale non arriva mai al vetro della pillola, della barra di ricerca o delle notifiche.
 *
 * [out] da' a ogni scheda la stessa funzione per tutta la vita dello scaffold (le schede ricevono un parametro stabile e non si ricompongono per
 * lei); la scrittura avviene solo quando il fondale cambia davvero (una scheda che si ricompone senza cambiarlo non invalida chi legge).
 */
@Stable
internal class TabBackdrops {
  private val byTab = mutableStateMapOf<GalleryTab, GlassBackdropState>()
  private val outs = HashMap<GalleryTab, (GlassBackdropState) -> Unit>()

  /** Il fondale consegnato dalla scheda [tab], o null se non l'ha ancora consegnato (mai composta, o una pagina senza vetro). */
  operator fun get(tab: GalleryTab): GlassBackdropState? = byTab[tab]

  /** La consegna della scheda [tab]: sempre la stessa funzione per la stessa scheda. */
  fun out(tab: GalleryTab): (GlassBackdropState) -> Unit = outs.getOrPut(tab) {
    { state -> if (byTab[tab] !== state) byTab[tab] = state }
  }
}

/**
 * Wave B1: il fondale della chrome della scheda in vista, per chi sta **sopra** la navigazione (il `FluidNotificationHost` di [GalleryRoot]). Lo
 * scrive lo scaffold principale finche' e' davanti; null quando non c'e' (un'altra rotta lo copre, o lo scaffold non e' composto): allora la
 * notifica usa la superficie dipinta, senza campionare un fondale che nessuno disegna. Non aggiunge layer a riposo: il fondale e' quello che la
 * pillola rifrange gia'.
 */
@Stable
internal class GalleryChromeBackdrop {
  var current: GlassBackdropState? by mutableStateOf(null)
    private set

  /** Offre [backdrop] (null: ritira). Scrive solo se cambia. */
  fun offer(backdrop: GlassBackdropState?) {
    if (current !== backdrop) current = backdrop
  }
}

/** Il posto del fondale della chrome della radice; null fuori da [GalleryRoot] (le prove della sola scheda). */
internal val LocalGalleryChromeBackdrop = staticCompositionLocalOf<GalleryChromeBackdrop?> { null }
