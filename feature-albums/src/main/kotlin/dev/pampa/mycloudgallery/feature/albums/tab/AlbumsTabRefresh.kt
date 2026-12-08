package dev.pampa.mycloudgallery.feature.albums.tab

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag
import dev.pampa.mycloudgallery.feature.albums.R
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumDimens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// AUDIT 7 (cantiere 1): TIRA PER AGGIORNARE ANCHE NELLA SCHEDA ALBUM. Il gesto e' quello della pagina dell'engine (`FluidScreen`: dal bordo alto, con la
// lista in cima, e Ctrl+R su una tastiera); il lavoro e' quello della Libreria (`:app` passa `LibraryRefresh`: il telefono, il NAS rapido, il backup).
// Qui solo lo stato: un aggiornamento alla volta, l'indicatore aperto finche' il lavoro finisce davvero (con una sicura), e l'esito annunciato.

/**
 * Lo stato dell'aggiornamento della scheda Album: [refreshing] guida lo spinner della pagina; [outcome] l'annuncio per TalkBack. [refresh] fa partire
 * [work] se non ne sta gia' girando uno (un tiro o un comando in piu' non ne accoda un secondo: si aggancia a quello in corso).
 *
 * @param maxWaitMillis la sicura: oltre, l'indicatore si chiude e l'annuncio dice che l'aggiornamento continua in sottofondo (il lavoro non si
 *   ferma). Di norma si chiude prima, quando il lavoro finisce.
 */
@Stable
class AlbumsTabRefresh(
  private val scope: CoroutineScope,
  private val work: suspend () -> Unit,
  private val maxWaitMillis: Long = MAX_WAIT_MILLIS,
) {

  /** Com'e' finito l'ultimo aggiornamento. */
  enum class Outcome { DONE, STILL_RUNNING }

  var refreshing by mutableStateOf(false)
    private set

  /** L'esito dell'ultimo aggiornamento finito, finche' l'annuncio non e' stato letto; null a riposo. */
  var outcome by mutableStateOf<Outcome?>(null)
    internal set

  /** Avvia l'aggiornamento. Falso se ne sta gia' girando uno. */
  fun refresh(): Boolean {
    if (refreshing) return false
    refreshing = true
    outcome = null
    scope.launch {
      val finished = withTimeoutOrNull(maxWaitMillis) { runCatching { work() } } != null
      refreshing = false
      outcome = if (finished) Outcome.DONE else Outcome.STILL_RUNNING
    }
    return true
  }

  companion object {
    /** La sicura dell'indicatore: quella della Libreria (`GridPullDefaults.MaxHoldMillis`). */
    const val MAX_WAIT_MILLIS: Long = 20_000L

    /** Per quanto l'annuncio dell'esito resta nella regione viva. */
    const val ANNOUNCE_MILLIS: Long = 4_000L
  }
}

/** Il tag della regione viva che annuncia l'aggiornamento della scheda Album (per i test). */
const val ALBUMS_REFRESH_ANNOUNCER_TAG: String = "albums-tab-aggiorna"

/**
 * La regione viva dell'aggiornamento: un nodo che non disegna niente e che dice "Aggiornamento in corso" mentre lavora, poi l'esito per qualche
 * secondo. Fuori dagli altri nodi (in alto al centro): TalkBack lo legge al cambio, senza spostare il fuoco. Senza niente da dire non c'e'.
 */
@Composable
internal fun BoxScope.AlbumsRefreshAnnouncer(refresh: AlbumsTabRefresh) {
  val outcome = refresh.outcome
  val text = when {
    refresh.refreshing -> stringResource(R.string.albums_refresh_running)
    outcome == AlbumsTabRefresh.Outcome.DONE -> stringResource(R.string.albums_refresh_done)
    outcome == AlbumsTabRefresh.Outcome.STILL_RUNNING -> stringResource(R.string.albums_refresh_still_running)
    else -> return
  }
  if (outcome != null) {
    LaunchedEffect(outcome) {
      delay(AlbumsTabRefresh.ANNOUNCE_MILLIS)
      refresh.outcome = null
    }
  }
  Box(
    modifier = Modifier
      .align(Alignment.TopCenter)
      .size(AlbumDimens.TightGap)
      .clearAndSetSemantics {
        testTag = ALBUMS_REFRESH_ANNOUNCER_TAG
        contentDescription = text
        liveRegion = LiveRegionMode.Polite
      },
  )
}
