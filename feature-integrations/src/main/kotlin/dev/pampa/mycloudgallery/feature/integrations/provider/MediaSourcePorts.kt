package dev.pampa.mycloudgallery.feature.integrations.provider

import android.content.Context
import android.graphics.Bitmap
import dev.antigravity.fluidengine.media.FluidMediaAccess
import dev.antigravity.fluidengine.media.FluidMediaAlbum
import dev.antigravity.fluidengine.media.FluidMediaDelivery
import dev.antigravity.fluidengine.media.FluidMediaItem
import dev.antigravity.fluidengine.media.FluidMediaPage
import dev.antigravity.fluidengine.media.FluidMediaProgress
import dev.antigravity.fluidengine.media.FluidMediaQuery
import dev.antigravity.fluidengine.media.FluidMediaRefusal
import dev.antigravity.fluidengine.media.FluidMediaRequest
import dev.antigravity.fluidengine.media.FluidMediaSource
import dev.antigravity.fluidengine.media.FluidMediaSourceCapabilities
import dev.antigravity.fluidengine.media.FluidMediaSourceContract
import dev.pampa.mycloudgallery.feature.integrations.R

/** L'autorita' del `FluidMediaSourceProvider` di MyCloud Gallery (Fase 3, F12, D-R35-3). */
object FluidMediaAuthority {
  const val SUFFIX: String = ".fluidmedia"

  fun of(context: Context): String = context.packageName + SUFFIX
}

/** Etichette localizzate degli album virtuali esposti dal provider media alle altre app Pampa. */
class FluidMediaSourceLabels(
  val appName: String,
  val recent: String,
  val favorites: String,
  val videos: String,
  val screenshots: String,
  val backupOnly: String,
) {
  companion object {
    fun from(context: Context): FluidMediaSourceLabels = FluidMediaSourceLabels(
      appName = context.getString(R.string.integrations_documents_root_title),
      recent = context.getString(R.string.integrations_media_source_recent),
      favorites = context.getString(R.string.integrations_media_source_favorites),
      videos = context.getString(R.string.integrations_media_source_videos),
      screenshots = context.getString(R.string.integrations_media_source_screenshots),
      backupOnly = context.getString(R.string.integrations_media_source_backup_only),
    )
  }
}

/**
 * La porta del provider `FluidMediaSourceProvider` (Fase 3, F12, D-R35-3).
 * Il provider e' creato da Android col costruttore vuoto; `:app` installa la sorgente vera in `IntegrationsGraph.install()`
 * e la azzera in `revokeAll()`. Prima dell'installazione (o dopo il reset) il null-object fallisce chiuso.
 */
object MediaSourcePorts {
  @Volatile
  var source: FluidMediaSource = NoFluidMediaSource()
    private set

  internal val isInstalled: Boolean get() = source !is NoFluidMediaSource

  fun install(source: FluidMediaSource) {
    this.source = source
  }

  fun reset() {
    source = NoFluidMediaSource()
  }
}

internal class NoFluidMediaSource(
  override val id: String = "dev.pampa.mycloudgallery",
) : FluidMediaSource {
  override val label: String = "MyCloud Gallery"
  override val capabilities: FluidMediaSourceCapabilities = FluidMediaSourceCapabilities(albums = false)
  override val access: FluidMediaAccess = FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY)
  override suspend fun albums(): List<FluidMediaAlbum> = emptyList()
  override suspend fun page(query: FluidMediaQuery, cursor: String?, limit: Int): FluidMediaPage = FluidMediaPage(emptyList())
  override suspend fun thumbnail(item: FluidMediaItem, sizePx: Int): Bitmap? = null
  override suspend fun deliver(
    items: List<FluidMediaItem>,
    request: FluidMediaRequest,
    onProgress: (FluidMediaProgress) -> Unit,
  ): FluidMediaDelivery = FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
}
