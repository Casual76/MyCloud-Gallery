package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Cantiere 5A (Wave 2A), **zero spinner inutili**: le note "Carico l'originale" ([PageNoticeKind.Loading]) e "Preparo il video"
 * ([PageNoticeKind.VideoLoading]) compaiono solo se il caricamento dura piu' di [MILLIS]. Una foto del telefono, un'anteprima gia' in memoria o un
 * HQ della replica arrivano prima: niente lampo di una nota che entra e esce. Le altre note (NAS che non risponde, dati mobili, errori) restano
 * immediate: dicono qualcosa che resta vero.
 */
internal object LoadingNoticeDelay {

  /** Quanto aspetta una nota di caricamento prima di comparire (fra i 400 e i 600 ms di cui si parla nelle linee guida dei caricamenti). */
  const val MILLIS: Long = 450L

  /** E' una nota di caricamento (che aspetta), non una che spiega un problema (che non aspetta)? */
  fun isLoading(kind: PageNoticeKind?): Boolean = kind is PageNoticeKind.Loading || kind == PageNoticeKind.VideoLoading

  /** La nota da mostrare: una di caricamento solo dopo l'attesa ([waited]), le altre subito. Funzione pura. */
  fun shown(kind: PageNoticeKind?, waited: Boolean): PageNoticeKind? = if (isLoading(kind) && !waited) null else kind
}

/**
 * [kind] con l'attesa di [LoadingNoticeDelay]: una nota di caricamento compare dopo [LoadingNoticeDelay.MILLIS] di caricamento continuo per [key] (la
 * pagina). L'avanzamento (`Loading(0.1)`, `Loading(0.2)`, ...) non rifa l'attesa; un caricamento finito e ricominciato (la nitida arrivata, poi
 * l'originale chiesto con lo zoom) la rifa.
 */
@Composable
internal fun rememberDelayedLoadingNotice(kind: PageNoticeKind?, key: Any?): PageNoticeKind? {
  val loading = LoadingNoticeDelay.isLoading(kind)
  var waited by remember(key) { mutableStateOf(false) }
  LaunchedEffect(key, loading) {
    if (!loading) {
      waited = false
      return@LaunchedEffect
    }
    delay(LoadingNoticeDelay.MILLIS)
    waited = true
  }
  return LoadingNoticeDelay.shown(kind, waited)
}
