package dev.pampa.mycloudgallery.feature.albums.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumThumbnails

/**
 * B7 (revisione Wave B): una finestra **fissa** di miniature ([requests], tutte "visibili"), mandata al caricatore solo mentre la pagina e' davanti
 * (`LocalFluidRouteFront`), come la griglia della Libreria. Il caricatore ha una finestra sola per tutti: una pagina coperta da un'altra (o una scheda
 * nascosta) che riceve dati nuovi non sostituisce piu' quella della pagina in vista, annullandone le richieste. Tornata davanti, l'effetto riparte (la
 * chiave e' anche il "davanti") e rimanda subito la finestra, anche se le richieste sono le stesse di prima.
 */
@Composable
internal fun FixedThumbWindow(thumbnails: AlbumThumbnails, requests: List<ThumbRequest>) {
  val isFront = LocalFluidRouteFront.current.value
  LaunchedEffect(requests, thumbnails, isFront) {
    if (isFront) thumbnails.loader.window(requests, emptyList())
  }
}
