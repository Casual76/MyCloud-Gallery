package dev.pampa.mycloudgallery.notify

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.backup.BackupDailyFacts
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import org.junit.Test

/**
 * Il riepilogo giornaliero del backup dopo il feedback di Alessio (08/12/2026, docs/decisioni.md): eliminare dal telefono qualche foto venuta male
 * prima del backup e' un comportamento normale, **mai** una notifica (prima: "N foto o video sono stati cancellati dal telefono prima del backup"
 * ogni giorno, per 60 giorni). Restano le notifiche dei problemi veri: quota, NAS pieno, copie non integre, copia comune persa, backup fermo.
 */
class NasDailySummaryTest {

  private val day = 24L * 60 * 60 * 1000
  private val now = 100 * day

  private fun facts(
    queued: Int = 0,
    lastBeatAt: Long? = now,
    problem: BackupProblemCode? = null,
    lost: Int = 0,
    notIntact: Int = 0,
    common: Int = 0,
  ) = BackupDailyFacts(queued, lastBeatAt, now - 30 * day, problem, lost, notIntact, common)

  @Test
  fun leFotoCancellatePrimaDelBackupNonSonoMaiUnaNotifica() {
    for (lost in listOf(1, 3, 25, 4_000)) {
      assertThat(NasDailySummary.backupProblems(facts(lost = lost), now)).isEmpty()
    }
  }

  @Test
  fun iProblemiVeriRestanoAncheConFotoCancellate() {
    val problems = NasDailySummary.backupProblems(
      facts(queued = 10, lastBeatAt = now - 5 * day, problem = BackupProblemCode.NAS_FULL, lost = 12, notIntact = 2, common = 1),
      now,
    )
    assertThat(problems).containsExactly(
      NasDailySummary.Problem.BackupStalled(5),
      NasDailySummary.Problem.BackupNasFull,
      NasDailySummary.Problem.BackupNotIntact(2),
      NasDailySummary.Problem.BackupCommonCopyLost(1),
    ).inOrder()
    assertThat(NasDailySummary.backupProblems(facts(problem = BackupProblemCode.QUOTA, lost = 7), now))
      .containsExactly(NasDailySummary.Problem.BackupQuota)
  }

  @Test
  fun nessunaVoceDelRiepilogoParlaDiFotoCancellate() {
    // Il tipo non esiste piu': nessuna voce del riepilogo puo' dire "cancellate prima del backup".
    assertThat(NasDailySummary.Problem::class.java.declaredClasses.map { it.simpleName }).doesNotContain("BackupLost")
    assertThat(NasDailySummary.Problem::class.java.declaredClasses.map { it.simpleName }).contains("BackupNotIntact")
  }
}
