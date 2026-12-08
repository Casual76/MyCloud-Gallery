package dev.pampa.mycloudgallery.feature.backup.free

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceBlock
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.TrashBatch
import dev.pampa.mycloudgallery.core.backup.contract.TrashMode
import dev.pampa.mycloudgallery.core.backup.testing.FakeBackupClock
import dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 4 (decisioni A2 e A3 di Alessio): "Solo dal telefono" in **un passo** ([QuickFree]: dal tocco di conferma alla fine del giro, ogni lotto
 * al dialogo di sistema) e la "Gestione dei contenuti multimediali" facoltativa ([ManageMediaAccess]: senza, il dialogo di sistema come prima;
 * concessa, nessun dialogo).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Cantiere4FreeSpaceTest {

  private val clock = FakeBackupClock()

  // --- "Solo dal telefono" in un passo --------------------------------------------------------------------------------------------

  @Test
  fun inUnPasso_dalToccoAlCestinoDiAndroid_senzaPassareDallaPagina() = runTest {
    val space = FreeSpaceSamples.space(count = 3, clock = clock)
    val selection = setOf(FreeSpaceSamples.mediaId(1), FreeSpaceSamples.mediaId(2))
    val plan = space.plan(FreeSpaceFilter(excludeRecentDays = 0, selection = selection), permanent = false)
    assertThat(plan.itemCount).isEqualTo(2)
    val asked = ArrayList<TrashBatch>()
    val run = QuickFree(space).run(plan, TestConfirmations.confirm(plan, clock.monotonicMs()), RemoveDialog { batch ->
      asked += batch
      DialogAnswer.ALLOWED
    })
    assertThat(run.state).isEqualTo(FreeSpaceRunState.DONE)
    assertThat(run.freedItems).isEqualTo(2)
    // Un lotto solo, nel cestino di Android (30 giorni), con le sole righe scelte.
    assertThat(asked).hasSize(1)
    assertThat(asked.single().mode).isEqualTo(TrashMode.ANDROID_TRASH)
    assertThat(asked.single().items.map { it.mediaId }.toSet()).isEqualTo(selection)
  }

  @Test
  fun inUnPasso_ilControlloFinaleVale_eUnNoNonTogliePiuNiente() = runTest {
    val space = FreeSpaceSamples.space(count = 3, clock = clock)
    // Una copia cambia dopo la verifica: il servizio la toglie dal lotto prima del dialogo (L39).
    space.changeAfterVerification += FreeSpaceSamples.mediaId(3)
    val plan = space.plan(FreeSpaceFilter(excludeRecentDays = 0), permanent = false)
    val run = QuickFree(space).run(plan, TestConfirmations.confirm(plan, clock.monotonicMs()), RemoveDialog { DialogAnswer.REFUSED })
    assertThat(run.dropped).containsEntry(FreeSpaceExclusion.COPY_CHANGED, 1)
    assertThat(run.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(run.freedItems).isEqualTo(0)
  }

  @Test
  fun inUnPasso_laVerificaATappe_eIlServizioFermo() = runTest {
    val space = FreeSpaceSamples.space(count = 2, clock = clock)
    space.verifySteps = 3
    val plan = space.plan(FreeSpaceFilter(excludeRecentDays = 0), permanent = false)
    val done = QuickFree(space).run(plan, TestConfirmations.confirm(plan, clock.monotonicMs()), RemoveDialog { DialogAnswer.ALLOWED })
    assertThat(done.freedItems).isEqualTo(2)
    assertThat(space.resumes).isAtLeast(3)

    // LS-5: un servizio che non fa niente (il null-object) non fa girare il passo all'infinito.
    val stuck = FreeSpaceSamples.space(count = 2, clock = clock)
    stuck.verifySteps = 3
    stuck.stuck = true
    val plan2 = stuck.plan(FreeSpaceFilter(excludeRecentDays = 0), permanent = false)
    val stopped = QuickFree(stuck).run(plan2, TestConfirmations.confirm(plan2, clock.monotonicMs()), RemoveDialog { DialogAnswer.ALLOWED })
    assertThat(stopped.state).isEqualTo(FreeSpaceRunState.BLOCKED)
    assertThat(stopped.blocked).isEqualTo(FreeSpaceBlock.NOT_AVAILABLE)
  }

  @Test
  fun inUnPasso_unaConfermaDiUnAltroPianoNonToglieNiente() = runTest {
    val space = FreeSpaceSamples.space(count = 2, clock = clock)
    val plan = space.plan(FreeSpaceFilter(excludeRecentDays = 0), permanent = false)
    val other = FreeSpaceSamples.plan(items = 5)
    var asked = 0
    val run = QuickFree(space).run(plan, TestConfirmations.confirm(other, clock.monotonicMs()), RemoveDialog {
      asked++
      DialogAnswer.ALLOWED
    })
    assertThat(run.blocked).isEqualTo(FreeSpaceBlock.CONFIRMATION_REJECTED)
    assertThat(asked).isEqualTo(0)
  }

  // --- "Gestione dei contenuti multimediali" (MANAGE_MEDIA) ---------------------------------------------------------------------

  @Test
  fun manageMedia_nonConcesso_restaIlDialogoDiSistema_eSiOffreAttiva() {
    val access = ManageMediaAccess(sdkInt = 34, canManage = { false }, packageName = "dev.pampa.prova")
    assertThat(access.supported).isTrue()
    assertThat(access.granted).isFalse()
    assertThat(access.prompt).isEqualTo(PhoneRemovalPrompt.SYSTEM_DIALOG)
    assertThat(access.canOffer).isTrue()
    val intent = access.requestIntent()!!
    assertThat(intent.action).isEqualTo("android.settings.REQUEST_MANAGE_MEDIA")
    assertThat(intent.data.toString()).isEqualTo("package:dev.pampa.prova")
  }

  @Test
  fun manageMedia_concesso_nessunDialogo_eNienteDaOffrire() {
    val access = ManageMediaAccess(sdkInt = 33, canManage = { true }, packageName = "dev.pampa.prova")
    assertThat(access.granted).isTrue()
    assertThat(access.prompt).isEqualTo(PhoneRemovalPrompt.NONE)
    assertThat(access.canOffer).isFalse()
    assertThat(access.requestIntent()).isNull()
  }

  @Test
  fun manageMedia_sottoAndroid12NonEsiste_eNonSiChiedeNemmeno() {
    var asked = 0
    val access = ManageMediaAccess(sdkInt = 30, canManage = { asked++; true }, packageName = "dev.pampa.prova")
    assertThat(access.supported).isFalse()
    assertThat(access.granted).isFalse()
    assertThat(access.prompt).isEqualTo(PhoneRemovalPrompt.SYSTEM_DIALOG)
    assertThat(access.canOffer).isFalse()
    assertThat(access.requestIntent()).isNull()
    // Sotto Android 12 `MediaStore.canManageMedia` non esiste: non si chiama mai.
    assertThat(asked).isEqualTo(0)
  }
}
