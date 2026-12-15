package dev.pampa.mycloudgallery.core.search.index

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.trust.data.AiClass
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.model.ContentKey
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OcrReconciliationTest {
  @get:Rule val temp = TemporaryFolder()

  @Test fun unaRigaSqlPersaSiRicostruisceDalRegistroAncheDopoDueRiaperture() = runTest {
    val rows = InMemoryTextRows()
    val dir = temp.newFolder()
    LocalAiIndex(dir, rows).also { index ->
      index.open()
      index.saveText(key(1), ocrBody("scontrino farmacia"))
      index.close()
    }
    // Incidente della versione precedente: DELETE confermato, INSERT non riuscito, registro ancora integro.
    rows.remove(listOf(key(1)))
    repeat(2) {
      val reopened = LocalAiIndex(dir, rows)
      reopened.open()
      assertThat(reopened.savedFor(key(1), 1, null)).contains(AiClass.OCR)
      assertThat(rows.matches(listOf(listOf("farmacia"))).all).containsExactly(key(1))
      assertThat(reopened.localText(key(1), null)!!.lines.single().text).isEqualTo("scontrino farmacia")
      reopened.close()
    }
  }

  @Test fun unaSostituzioneSqlInterrottaSiRiconciliaColRegistroConfermato() = runTest {
    for (afterWrite in listOf(false, true)) {
      val rows = InMemoryTextRows()
      var fail = false
      val faulting = object : TextRowStore by rows {
        override suspend fun replace(records: List<AiTextRecord>) {
          if (fail && !afterWrite) throw IOException("Guasto prima della scrittura.")
          rows.replace(records)
          if (fail) throw IOException("Guasto dopo la scrittura.")
        }

        override suspend fun put(record: AiTextRecord): Boolean {
          if (fail && !afterWrite) throw IOException("Guasto prima della scrittura.")
          val result = rows.put(record)
          if (fail) throw IOException("Guasto dopo la scrittura.")
          return result
        }
      }
      val dir = temp.newFolder()
      val index = LocalAiIndex(dir, faulting)
      index.open()
      index.saveText(key(1), ocrBody("testo precedente"))
      fail = true
      assertThat(runCatching { index.saveText(key(1), ocrBody("testo sostituito")) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
      val expected = index.localText(key(1), null)!!.lines.single().text
      index.close()
      fail = false
      val reopened = LocalAiIndex(dir, faulting)
      reopened.open()
      assertThat(rows.rows.getValue(key(1)).text).isEqualTo(expected)
      assertThat(rows.matches(listOf(listOf(expected))).all).containsExactly(key(1))
      reopened.close()
    }
  }

  @Test fun primaEDopoIlCommitDelRegistroSqlSegueSempreLultimaCorniceIntera() = runTest {
    for (commitComplete in listOf(false, true)) {
      val rows = InMemoryTextRows()
      val dir = temp.newFolder()
      val index = LocalAiIndex(dir, rows)
      index.open()
      index.saveText(key(1), ocrBody("prima"))
      val log = File(dir, "ledger.log")
      val previous = log.length()
      index.saveText(key(1), ocrBody("dopo"))
      index.close()
      if (!commitComplete) {
        // Il processo ha lasciato una cornice incompleta: il replay deve tornare al corpo precedente.
        RandomAccessFile(log, "rw").use { it.setLength(previous + 9) }
      } else {
        // Commit durevole, SQL non ancora aggiornato.
        rows.remove(listOf(key(1)))
      }
      val reopened = LocalAiIndex(dir, rows)
      reopened.open()
      val expected = if (commitComplete) "dopo" else "prima"
      assertThat(rows.rows.getValue(key(1)).text).isEqualTo(expected)
      assertThat(reopened.localText(key(1), null)!!.lines.single().text).isEqualTo(expected)
      reopened.close()
    }
  }

  @Test fun unErroreDiRiconciliazioneNonCancellaIlRegistroDurevole() = runTest {
    val rows = InMemoryTextRows()
    val dir = temp.newFolder()
    val index = LocalAiIndex(dir, rows)
    index.open()
    index.saveText(key(1), ocrBody("testo da conservare"))
    index.close()
    rows.remove(listOf(key(1)))
    val log = File(dir, "ledger.log")
    val bytes = log.readBytes()
    val faulting = object : TextRowStore by rows {
      override suspend fun put(record: AiTextRecord): Boolean = throw IOException("SQL non disponibile.")
      override suspend fun replace(records: List<AiTextRecord>) = throw IOException("SQL non disponibile.")
    }
    val unavailable = LocalAiIndex(dir, faulting)
    try {
      assertThat(runCatching { unavailable.open() }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    } finally {
      unavailable.close()
    }
    assertThat(log.readBytes().toList()).isEqualTo(bytes.toList())
    val recovered = LocalAiIndex(dir, rows)
    recovered.open()
    assertThat(rows.matches(listOf(listOf("conservare"))).all).containsExactly(key(1))
    recovered.close()
  }

  /**
   * Wave A4 (Audit P4 1.5): `savedFor` non allinea piu' le righe SQL (prima, sotto il lucchetto delle scritture, poteva riscriverne decine di migliaia a ogni
   * domanda del calcolo). Il registro e' la fonte durevole: dice "salvato" appena il testo e' nel registro, anche con SQL giu'; le righe si riallineano senza
   * riavvio alla prossima scrittura o con [LocalAiIndex.reconcileTexts].
   */
  @Test fun unInserimentoInterrottoSiRiprendeSenzaRiavvioMaNonDentroSavedFor() = runTest {
    val rows = InMemoryTextRows()
    var fail = true
    var replaces = 0
    val faulting = object : TextRowStore by rows {
      override suspend fun replace(records: List<AiTextRecord>) {
        replaces++
        if (fail) throw IOException("SQL non disponibile.")
        rows.replace(records)
      }
    }
    val index = LocalAiIndex(temp.newFolder(), faulting)
    try {
      index.open()
      assertThat(runCatching { index.saveText(key(1), ocrBody("nuova ricevuta")) }.isFailure).isTrue()
      // Il registro l'ha confermato: e' salvato (non si ricalcola), e la domanda non tocca SQL.
      val before = replaces
      assertThat(index.savedFor(key(1), 1, null)).contains(AiClass.OCR)
      assertThat(index.savedForBatch(listOf(key(1), key(2)), 1, null)).containsExactly(key(1), setOf(AiClass.OCR))
      assertThat(replaces).isEqualTo(before)
      assertThat(rows.rows).isEmpty()
      // SQL torna: il riallineamento (o la prossima scrittura) porta la riga, senza riavvio.
      fail = false
      index.reconcileTexts()
      assertThat(rows.matches(listOf(listOf("ricevuta"))).all).containsExactly(key(1))
      // Una consegna identica resta idempotente dopo la riconciliazione.
      index.saveText(key(1), ocrBody("nuova ricevuta"))
      assertThat(rows.rows).hasSize(1)
    } finally {
      index.close()
    }
  }

  /** Wave A4 (contratto con WA-3): `savedForBatch` risponde come `savedFor` chiave per chiave, con le stesse regole di share e ricetta. */
  @Test fun savedForBatchRispondeComeSavedForPerOgniChiave() = runTest {
    val rows = InMemoryTextRows()
    var replaces = 0
    val counting = object : TextRowStore by rows {
      override suspend fun replace(records: List<AiTextRecord>) {
        replaces++
        rows.replace(records)
      }
    }
    val index = LocalAiIndex(temp.newFolder(), counting)
    try {
      index.open()
      index.saveText(key(1), ocrBody("uno"))
      index.saveText(key(3), ocrBody("tre"))
      val before = replaces
      val keys = listOf(key(1), key(2), key(3))
      val batch = index.savedForBatch(keys, 1, null)
      // Nella mappa solo le chiavi con qualcosa di salvato.
      assertThat(batch.keys).containsExactly(key(1), key(3))
      for (k in keys) assertThat(batch[k].orEmpty()).isEqualTo(index.savedFor(k, 1, null))
      assertThat(index.savedForBatch(keys, 99, null)).isEmpty()
      assertThat(replaces).isEqualTo(before)
    } finally {
      index.close()
    }
  }

  /**
   * Wave A4 (Audit P4 1.5): alla riapertura le righe gia' allineate a questo registro non si riscrivono tutte (prima: ogni avvio rimetteva in attesa ogni
   * chiave del testo, decine di migliaia). Una riga persa nel catalogo (conteggio diverso) o un registro cambiato rifanno invece tutto.
   */
  @Test fun allaRiaperturaLeRigheGiaAllineateNonSiRiscrivono() = runTest {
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
    LocalAiIndex(dir, counted).also { index ->
      index.open()
      (1..5).forEach { index.saveText(key(it), ocrBody("testo $it")) }
      index.close()
    }
    replaced = 0
    LocalAiIndex(dir, counted).also { index ->
      index.open()
      assertThat(replaced).isEqualTo(0)
      assertThat(index.textsPending).isFalse()
      assertThat(index.savedFor(key(3), 1, null)).contains(AiClass.OCR)
      index.close()
    }
    // Una riga persa fuori dall'indice: il conteggio non torna e si riallinea tutto.
    inner.remove(listOf(key(2)))
    LocalAiIndex(dir, counted).also { index ->
      index.open()
      assertThat(replaced).isEqualTo(5)
      assertThat(inner.rows.keys).containsExactlyElementsIn((1..5).map { key(it) })
      index.close()
    }
    // Senza conteggio dal catalogo (null): per prudenza si riallinea tutto, come prima.
    replaced = 0
    val unknown = object : TextRowStore by inner {
      override suspend fun replace(records: List<AiTextRecord>) {
        replaced += records.size
        inner.replace(records)
      }
    }
    LocalAiIndex(dir, unknown).also { index ->
      index.open()
      assertThat(replaced).isEqualTo(5)
      index.close()
    }
  }

  @Test fun unaRimozioneInterrottaSiRipetePrimaDiCompattareENonRisorgeAllaRiapertura() = runTest {
    val rows = InMemoryTextRows()
    var fail = false
    val faulting = object : TextRowStore by rows {
      override suspend fun remove(keys: Collection<ContentKey>) {
        if (fail) throw IOException("Guasto nella rimozione.")
        rows.remove(keys)
      }
    }
    val dir = temp.newFolder()
    val index = LocalAiIndex(dir, faulting)
    index.open()
    index.applyReplica("comune", listOf(LocalAiIndex.ReplicaItem.Text(key(1), "altro", ocrBody("da ritirare"))))
    fail = true
    assertThat(runCatching { index.withdraw("comune", listOf(key(1) to AiClass.OCR)) }.isFailure).isTrue()
    assertThat(runCatching { index.maintain(force = true) }.isFailure).isTrue()
    index.close()
    fail = false
    val reopened = LocalAiIndex(dir, faulting)
    reopened.open()
    assertThat(rows.rows).isEmpty()
    assertThat(reopened.sizes.second).isEqualTo(0)
    reopened.maintain(force = true)
    reopened.close()
    val compacted = LocalAiIndex(dir, faulting)
    compacted.open()
    assertThat(rows.rows).isEmpty()
    compacted.close()
  }
}
