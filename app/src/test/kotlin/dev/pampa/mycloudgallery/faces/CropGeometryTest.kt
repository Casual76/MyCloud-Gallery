package dev.pampa.mycloudgallery.faces

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.FaceBox
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave A4 (Audit P4 2.5): la decodifica della sola regione del volto. Il piano dice a `ImageDecoder` a che misura scalare l'immagine e quale quadrato
 * tenere: il quadrato esce gia' di circa la taglia chiesta (mai la foto intera da 2048 px per un avatar), sempre quadrato e sempre dentro l'immagine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CropGeometryTest {

  private val max = FaceBox.MAX

  /** Un volto al centro, largo un decimo dell'immagine. */
  private val centered = FaceBox(max * 45 / 100, max * 45 / 100, max * 55 / 100, max * 55 / 100)

  @Test
  fun unaFotoGrande_siDecodificaSoloIlQuadratoAllaTagliaChiesta() {
    val plan = checkNotNull(CropGeometry.plan(4000, 3000, centered, 96))
    // Il quadrato nell'immagine intera: il volto (400 px) con il margine, 600 px.
    val square = checkNotNull(CropGeometry.square(4000, 3000, centered))
    assertThat(square.width()).isEqualTo(600)
    assertThat(square.height()).isEqualTo(600)
    // L'immagine si scala di 96/600: 640x480, e il quadrato tenuto e' di 96 px, non una foto intera.
    assertThat(plan.targetWidth).isEqualTo(640)
    assertThat(plan.targetHeight).isEqualTo(480)
    assertThat(plan.crop.width()).isEqualTo(96)
    assertThat(plan.crop.height()).isEqualTo(96)
    assertThat(plan.crop.left).isAtLeast(0)
    assertThat(plan.crop.top).isAtLeast(0)
    assertThat(plan.crop.right).isAtMost(plan.targetWidth)
    assertThat(plan.crop.bottom).isAtMost(plan.targetHeight)
    // Il volto resta al centro del quadrato.
    assertThat(plan.crop.centerX()).isWithin(1).of(320)
    assertThat(plan.crop.centerY()).isWithin(1).of(240)
  }

  @Test
  fun unaFotoPiccola_nonSiIngrandisceInDecodifica() {
    val plan = checkNotNull(CropGeometry.plan(320, 240, centered, 384))
    // Il quadrato e' piu' piccolo della taglia chiesta: niente ingrandimento in decodifica (lo fa la scalatura finale).
    assertThat(plan.targetWidth).isEqualTo(320)
    assertThat(plan.targetHeight).isEqualTo(240)
    assertThat(plan.crop.width()).isEqualTo(plan.crop.height())
    assertThat(plan.crop.width()).isAtMost(240)
  }

  @Test
  fun unVoltoSulBordo_ilQuadratoRestaDentroLImmagine() {
    val corner = FaceBox(0, 0, max / 5, max / 5)
    for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 1001 to 999, 97 to 3000)) {
      for (size in listOf(64, 96, 192, 384, 1024)) {
        val plan = checkNotNull(CropGeometry.plan(w, h, corner, size))
        assertThat(plan.crop.left).isAtLeast(0)
        assertThat(plan.crop.top).isAtLeast(0)
        assertThat(plan.crop.right).isAtMost(plan.targetWidth)
        assertThat(plan.crop.bottom).isAtMost(plan.targetHeight)
        assertThat(plan.crop.width()).isEqualTo(plan.crop.height())
        assertThat(plan.crop.width()).isAtLeast(1)
      }
    }
  }

  @Test
  fun unVoltoMinuscolo_ilQuadratoHaIlLatoMinimo() {
    val tiny = FaceBox(max / 2, max / 2, max / 2 + 1, max / 2 + 1)
    val square = checkNotNull(CropGeometry.square(4000, 3000, tiny))
    assertThat(square.width()).isEqualTo(CropGeometry.MIN_SIDE)
  }

  @Test
  fun unaMisuraVuota_nessunPiano() {
    assertThat(CropGeometry.plan(0, 3000, centered, 96)).isNull()
    assertThat(CropGeometry.square(3000, 0, centered)).isNull()
  }
}
