package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 15/12 (engine, `moduli/ai-bridge.md`): PampAI e i clienti dell'engine (3.x e 4.0: `AiToolClient.discover()`, `AiAssistHostProvider`) trovano gli
 * strumenti della galleria con `metaData.getInt(TOOL_HOST, 0) == 1`. Il valore nel manifest unito deve essere l'**intero** 1: con `"true"` aapt
 * scrive un booleano, `getInt` torna 0 e nessun assistente vede `cerca_in_pampa`, `vettori_del_testo`, `dettagli_media` e `guarda_foto`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ToolHostManifestTest {

  @Test
  fun ilMetaDataToolHostEUnInteroUno() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val info = context.packageManager.getProviderInfo(
      ComponentName(context, GalleryAiToolHostProvider::class.java),
      PackageManager.GET_META_DATA,
    )
    val metaData = checkNotNull(info.metaData) { "GalleryAiToolHostProvider senza meta-data" }
    @Suppress("DEPRECATION")
    val raw = metaData.get(TOOL_HOST)
    assertThat(raw).isInstanceOf(Int::class.javaObjectType)
    assertThat(metaData.getInt(TOOL_HOST, 0)).isEqualTo(1)
  }

  private companion object {
    const val TOOL_HOST = "dev.antigravity.fluidengine.ai.TOOL_HOST"
  }
}
