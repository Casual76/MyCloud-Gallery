package dev.pampa.mycloudgallery.core.search.index

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.trust.data.AiClass
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * WA-Fix-1 (B6): il segno "righe SQL del testo allineate" dice anche **come** si sceglie il vincitore (ricetta OCR nota, versione della regola), e
 * l'azzeramento dell'indice (R1) riprende finche' le righe SQL non si svuotano davvero.
 */
class IndexResetAndRecipeTest {
  @get:Rule val temp = TemporaryFolder()

  private fun v(seed: Long): FloatArray = FloatArray(768).also { FastNoise.fill(seed, it) }

  /**
   * Stesso registro, stesso numero di righe, ma l'app aggiornata conosce una ricetta OCR in piu': il vincitore cambia e la riga SQL deve seguirlo
   * (prima il segno coincideva e la riga del vecchio vincitore restava cercabile).
   */
  @Test fun unaRicettaNotaNuovaRiallineaLeRigheAncheConLoStessoConteggio() = runTest {
    val inner = InMemoryTextRows()
    var replaced = 0
    val counted = object : TextRowStore by inner {
      override suspend fun replace(records: List<AiTextRecord>) {
        replaced += records.size
        inner.replace(records)
      }

      override suspend fun count(): Int = inner.rows.size
    }
    val dir = temp.newFolder()
    LocalAiIndex(dir, counted, knownRecipe = { 1 }).also { index ->
      index.open()
      index.saveText(key(1), ocrBody("testo uno", recipe = 1))
      // Una ricetta che quest'app non conosce ancora: si conserva ma non vince (R16).
      index.applyReplica("comune", listOf(LocalAiIndex.ReplicaItem.Text(key(1), "altro", ocrBody("testo due", recipe = 2))))
      assertThat(inner.rows.getValue(key(1)).text).isEqualTo("testo uno")
      index.close()
    }
    // Stessa app: il segno coincide, niente si riscrive.
    replaced = 0
    LocalAiIndex(dir, counted, knownRecipe = { 1 }).also { index ->
      index.open()
      assertThat(replaced).isEqualTo(0)
      assertThat(inner.rows.getValue(key(1)).text).isEqualTo("testo uno")
      index.close()
    }
    // App aggiornata: conosce la ricetta 2, il vincitore e' la replica. Una riga sola prima e dopo: il conteggio non basta a vederlo.
    LocalAiIndex(dir, counted, knownRecipe = { 2 }).also { index ->
      index.open()
      assertThat(replaced).isAtLeast(1)
      assertThat(inner.rows.getValue(key(1)).text).isEqualTo("testo due")
      assertThat(inner.matches(listOf(listOf("due"))).all).containsExactly(key(1))
      assertThat(inner.matches(listOf(listOf("uno"))).all).isEmpty()
      index.close()
    }
  }

  /**
   * L'indice non si apre e si azzera, ma lo svuotamento delle righe SQL fallisce: l'apertura fallisce (niente indice nuovo accanto alle righe vecchie,
   * il segno `reset-pending` resta) e la prossima apertura finisce l'azzeramento, poi toglie il segno e chiede di riavere tutto **una** volta.
   */
  @Test fun unAzzeramentoConLeRigheCheNonSiSvuotanoRiprendeAllaRiapertura() = runTest {
    val inner = InMemoryTextRows()
    var failClear = 1
    var clears = 0
    val store = object : TextRowStore by inner {
      override suspend fun clear() {
        clears++
        if (failClear > 0) {
          failClear--
          throw IOException("Catalogo occupato.")
        }
        inner.rows.clear()
      }
    }
    val repair = RecordingRepair()
    val dir = temp.newFolder()
    val first = LocalAiIndex(dir, store, repair)
    first.open()
    first.saveText(key(1), ocrBody("scontrino vecchio"))
    first.saveVectors(key(2), vecBody(v(1)))
    first.close()
    assertThat(inner.rows.keys).containsExactly(key(1))
    // Il file dei vettori diventa illeggibile (al posto del file, una cartella): l'apertura azzera l'indice (R1).
    val vectors = File(dir, "vectors-${first.space.code}-0.bin")
    vectors.delete()
    vectors.mkdirs()
    File(vectors, "x").writeText("x")

    val failing = LocalAiIndex(dir, store, repair)
    assertThat(runCatching { failing.open() }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    assertThat(clears).isEqualTo(1)
    assertThat(File(dir, RESET_PENDING_MARKER).exists()).isTrue()
    assertThat(File(dir, "ledger.log").exists()).isFalse()
    // Nessuna richiesta di riavere tutto finche' l'azzeramento non e' finito.
    assertThat(repair.all).isEqualTo(0)
    failing.close()

    val again = LocalAiIndex(dir, store, repair)
    again.open()
    assertThat(clears).isEqualTo(2)
    assertThat(inner.rows).isEmpty()
    assertThat(inner.matches(listOf(listOf("scontrino"))).all).isEmpty()
    assertThat(File(dir, RESET_PENDING_MARKER).exists()).isFalse()
    assertThat(repair.all).isEqualTo(1)
    assertThat(again.savedFor(key(1), 1, null)).isEmpty()
    again.saveText(key(3), ocrBody("testo nuovo"))
    assertThat(inner.matches(listOf(listOf("nuovo"))).all).containsExactly(key(3))
    again.close()

    // Finito l'azzeramento, le aperture dopo non svuotano piu' niente e non chiedono di nuovo tutto.
    LocalAiIndex(dir, store, repair).also { index ->
      index.open()
      assertThat(clears).isEqualTo(2)
      assertThat(repair.all).isEqualTo(1)
      assertThat(inner.rows.keys).containsExactly(key(3))
      index.close()
    }
  }

  @Test fun unAzzeramentoCheNonPuoScrivereIlSegnoSiInterrompeSenzaToccareIRegistri() = runTest {
    val store = InMemoryTextRows()
    val repair = RecordingRepair()
    val dir = temp.newFolder()
    val first = LocalAiIndex(dir, store, repair)
    first.open()
    first.saveText(key(1), ocrBody("scontrino"))
    first.saveVectors(key(2), vecBody(v(1)))
    first.close()

    // Rende il file dei vettori illeggibile (scatta il reset) E blocca la scrittura durevole del segno `reset-pending` occupando il suo `.tmp`.
    val vectors = File(dir, "vectors-${first.space.code}-0.bin")
    vectors.delete()
    vectors.mkdirs()
    File(vectors, "x").writeText("x")
    val markerTmp = File(dir, "$RESET_PENDING_MARKER.tmp")
    markerTmp.mkdirs()
    File(markerTmp, "occupato").writeText("x")

    val broken = LocalAiIndex(dir, store, repair)
    assertThat(runCatching { broken.open() }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    // Il reset si e' fermato prima di cancellare il registro o chiedere un nuovo scarico.
    assertThat(File(dir, "ledger.log").exists()).isTrue()
    assertThat(repair.all).isEqualTo(0)
    // B6: anche una seconda `open()` sulla stessa istanza non trova `resetPending = true` in memoria e non cancella il registro senza marker.
    assertThat(runCatching { broken.open() }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    assertThat(File(dir, "ledger.log").exists()).isTrue()
    assertThat(repair.all).isEqualTo(0)
    broken.close()
  }

  private companion object {
    /** Il nome del segno durevole dell'azzeramento in corso (`LocalAiIndex.RESET_PENDING`, privato). */
    const val RESET_PENDING_MARKER = "reset-pending"
  }
}
