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
import dev.antigravity.fluidengine.media.FluidMediaRequest
import dev.antigravity.fluidengine.media.FluidMediaSource
import dev.antigravity.fluidengine.media.FluidMediaSourceCapabilities
import dev.antigravity.fluidengine.media.FluidMediaSourceProvider

/**
 * Il provider delle sorgenti media per l'ecosistema Pampa (Fase 3, F12, decisione D-R35-3): espone la Libreria di
 * MyCloud Gallery (vista corrente senza nascosti, ricerca semantica, album, solo-NAS, consegna con URI opachi TTL di
 * `MediaDocumentsProvider` e rispetto di «Rimuovi la posizione») alle sole app firmate con la stessa chiave Pampa
 * (`FluidMediaSourceProvider.isCallerAllowed`, altrimenti `SecurityException` su `call` e su `openTypedAssetFile`).
 *
 * Delega dinamicamente a [MediaSourcePorts.source] a ogni chiamata (così `install` e `revokeAll` valgono subito anche
 * dopo l'inizializzazione `by lazy` del provider).
 */
class GalleryMediaSourceProvider : FluidMediaSourceProvider() {

  override fun createSource(context: Context): FluidMediaSource = DynamicMediaSource(context.packageName)

  private class DynamicMediaSource(private val fallbackPackage: String) : FluidMediaSource {
    private val fallback = NoFluidMediaSource(id = fallbackPackage)
    private val current: FluidMediaSource get() = if (MediaSourcePorts.isInstalled) MediaSourcePorts.source else fallback

    override val id: String get() = current.id
    override val label: String get() = current.label
    override val capabilities: FluidMediaSourceCapabilities get() = current.capabilities
    override val access: FluidMediaAccess get() = current.access
    override suspend fun refresh() = current.refresh()
    override suspend fun albums(): List<FluidMediaAlbum> = current.albums()
    override suspend fun page(query: FluidMediaQuery, cursor: String?, limit: Int): FluidMediaPage = current.page(query, cursor, limit)
    override suspend fun thumbnail(item: FluidMediaItem, sizePx: Int): Bitmap? = current.thumbnail(item, sizePx)
    override suspend fun deliver(
      items: List<FluidMediaItem>,
      request: FluidMediaRequest,
      onProgress: (FluidMediaProgress) -> Unit,
    ): FluidMediaDelivery = current.deliver(items, request, onProgress)
  }
}
