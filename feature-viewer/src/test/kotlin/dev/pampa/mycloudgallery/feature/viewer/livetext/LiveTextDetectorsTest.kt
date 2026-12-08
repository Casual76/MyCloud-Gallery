package dev.pampa.mycloudgallery.feature.viewer.livetext

import android.app.Application
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prove dei rilevatori e della ricerca locale nel foglio «Testo nella foto» (Fase 5A-2, D-R35-1):
 * IBAN (ISO 13616 + Mod-97), telefono (`ACTION_DIAL`), email (`ACTION_SENDTO`), URL (solo `http`/`https`),
 * nessuna perdita di PII in `toString()`, e ricerca insensibile a maiuscole e accenti.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveTextDetectorsTest {

  @Test
  fun rilevaIbanValidoScartaFalsoEBloccaFintoTelefono() {
    // IBAN di test ufficiale italiano (Mod-97 == 1) + uno con checksum alterato.
    val validIban = "IT60 X054 2811 1010 0000 0123 456"
    val invalidIban = "IT61 X054 2811 1010 0000 0123 456"
    val text = "Bonifico: $validIban oppure errato $invalidIban"

    val entities = LiveTextDetectors.detect(text)
    val ibans = entities.filterIsInstance<LiveTextEntity.Iban>()
    assertThat(ibans).hasSize(1)
    assertThat(ibans.single().compact).isEqualTo("IT60X0542811101000000123456")
    // Le cifre dell'IBAN valido non devono generare un numero di telefono spurio.
    assertThat(entities.filterIsInstance<LiveTextEntity.Phone>()).isEmpty()
    assertThat(LiveTextSystem.actionIntent(ibans.single())).isNull()
  }

  @Test
  fun rilevaIbanValidoAncheSeSeguitoDaValutaMaiuscola() {
    val text = "Totale da versare su IT60 X054 2811 1010 0000 0123 456 EUR entro venerdì"
    val entities = LiveTextDetectors.detect(text)
    val ibans = entities.filterIsInstance<LiveTextEntity.Iban>()
    assertThat(ibans).hasSize(1)
    assertThat(ibans.single().compact).isEqualTo("IT60X0542811101000000123456")
    assertThat(entities.filterIsInstance<LiveTextEntity.Phone>()).isEmpty()
  }

  @Test
  fun rilevaTelefonoEmailEUrlConIntentiSicuri() {
    val text = """
      Contatti: +39 02 1234 5678
      Scrivici a info@pampa.example.org
      Sito: www.pampa.example.org/docs.
      Data: 2026-12-08
      Schema vietato: javascript:alert(1)
    """.trimIndent()

    val entities = LiveTextDetectors.detect(text)
    assertThat(entities).hasSize(3)

    val phone = entities[0] as LiveTextEntity.Phone
    assertThat(phone.dialUri).isEqualTo("tel:+390212345678")
    val dialIntent = LiveTextSystem.actionIntent(phone)!!
    assertThat(dialIntent.action).isEqualTo(Intent.ACTION_DIAL)
    assertThat(dialIntent.dataString).isEqualTo("tel:+390212345678")

    val email = entities[1] as LiveTextEntity.Email
    assertThat(email.mailtoUri).isEqualTo("mailto:info@pampa.example.org")
    val emailIntent = LiveTextSystem.actionIntent(email)!!
    assertThat(emailIntent.action).isEqualTo(Intent.ACTION_SENDTO)

    val web = entities[2] as LiveTextEntity.WebLink
    assertThat(web.url).isEqualTo("https://www.pampa.example.org/docs")
    val webIntent = LiveTextSystem.actionIntent(web)!!
    assertThat(webIntent.action).isEqualTo(Intent.ACTION_VIEW)
    assertThat(webIntent.dataString).isEqualTo("https://www.pampa.example.org/docs")
  }

  @Test
  fun toStringDelleEntitaNonEsponeMaiValoriSensibili() {
    val iban = LiveTextEntity.Iban("IT60 X054 ...", "IT60X0542811101000000123456")
    val phone = LiveTextEntity.Phone("+39 333 111 2222", "tel:+393331112222")
    val email = LiveTextEntity.Email("segreto@example.org", "mailto:segreto@example.org")
    val web = LiveTextEntity.WebLink("example.org/token", "https://example.org/token")

    assertThat(iban.toString()).doesNotContain("IT60")
    assertThat(phone.toString()).doesNotContain("333")
    assertThat(email.toString()).doesNotContain("segreto")
    assertThat(web.toString()).doesNotContain("token")
  }

  @Test
  fun ricercaNelTestoIgnoraMaiuscoleEAccenti() {
    val text = "Caffè espresso a Torino.\nCAFFE lungo e Caffé macchiato."
    val matches = LiveTextSearch.findMatches(text, "caffé")
    assertThat(matches).hasSize(3)
    assertThat(text.substring(matches[0])).isEqualTo("Caffè")
    assertThat(text.substring(matches[1])).isEqualTo("CAFFE")
    assertThat(text.substring(matches[2])).isEqualTo("Caffé")
  }

  @Test
  fun ricercaVuotaOSenzaRisultatiNonCrash() {
    assertThat(LiveTextSearch.findMatches("ciao mondo", "")).isEmpty()
    assertThat(LiveTextSearch.findMatches("ciao mondo", "   ")).isEmpty()
    assertThat(LiveTextSearch.findMatches("ciao mondo", "inesistente")).isEmpty()
  }
}
