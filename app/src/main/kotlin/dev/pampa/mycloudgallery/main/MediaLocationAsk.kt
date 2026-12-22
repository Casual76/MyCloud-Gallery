package dev.pampa.mycloudgallery.main

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Revisione del 21/12: chi ha dato l'accesso alle foto prima che la posizione si chiedesse insieme ha i video fermi, "in attesa". Con l'app in primo piano la
 * posizione si chiede **una volta sola**, da sola: e' l'unica richiesta di permesso che non parte da un tocco. Android la tiene nello stesso gruppo di foto e
 * video, quindi di norma la concede senza dialogo.
 *
 * Mai ripetuta: il ricordo sta sul file di [PermissionAsks] (lo scrive anche ogni richiesta partita da un tocco), quindi chi ha rifiutato non la rivede,
 * nemmeno dopo un riavvio. Restano l'avviso della Libreria e quello del backup, con il loro tasto.
 *
 * Solo con l'accesso completo: con le "foto selezionate" (E-P1) Android riaprirebbe la scelta delle foto, che nessuno ha chiesto.
 */
@Composable
internal fun MediaLocationAskEffect(asks: PermissionAsks, launch: (Array<String>) -> Unit) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val latestLaunch by rememberUpdatedState(launch)
  LaunchedEffect(asks, context, owner) {
    owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      withContext(Dispatchers.IO) { asks.warm() }
      val location = Manifest.permission.ACCESS_MEDIA_LOCATION
      if (!hasFullMediaAccess(context) || granted(context, location) || asks.asked(location)) return@repeatOnLifecycle
      asks.markAsked(listOf(location))
      latestLaunch(arrayOf(location))
    }
  }
}

/** Tutte le foto e tutti i video, non solo quelli scelti (Android 14+). */
private fun hasFullMediaAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    granted(context, Manifest.permission.READ_MEDIA_IMAGES) && granted(context, Manifest.permission.READ_MEDIA_VIDEO)
  } else {
    granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }
