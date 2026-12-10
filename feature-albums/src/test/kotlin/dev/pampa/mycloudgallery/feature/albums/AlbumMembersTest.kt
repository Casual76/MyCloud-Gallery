package dev.pampa.mycloudgallery.feature.albums

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.albums.contract.CreateOutcome
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.ShareLevel
import dev.pampa.mycloudgallery.feature.albums.contract.AccountNamesAsIs
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumMembers
import dev.pampa.mycloudgallery.feature.albums.contract.NoAlbumMembers
import dev.pampa.mycloudgallery.feature.albums.contract.NoAlbumPending
import dev.pampa.mycloudgallery.feature.albums.page.AlbumPageController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave 3 (Cantiere 8): i membri di un album condiviso per il mosaico della testata (`FluidAvatarStack`). Il creatore per primo, poi l'erede e chi
 * ha aggiunto qualcosa ([AlbumMembers.participants]), una volta ciascuno; un album personale non ne ha; una replica che non risponde lascia il
 * creatore (mai un crash). Solo account e nomi: nessun media.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlbumMembersTest {

  private val other = AccountId("test2")
  private val third = AccountId("test3")

  private fun participants(accounts: List<AccountId>) = object : AlbumMembers {
    override suspend fun addedBy(album: AlbumId, media: MediaId): AccountId? = null

    override suspend fun participants(album: AlbumId): List<AccountId> = accounts
  }

  private val failing = object : AlbumMembers {
    override suspend fun addedBy(album: AlbumId, media: MediaId): AccountId? = null

    override suspend fun participants(album: AlbumId): List<AccountId> = error("replica non pronta")
  }

  private fun TestScope.controller(world: AlbumsTestWorld, id: AlbumId, members: AlbumMembers) =
    AlbumPageController(id, world.albums, world.sharedAlbums, world.albums, world.runner, AccountNamesAsIs, members, NoAlbumPending, world.screens, backgroundScope)

  @Test
  fun unAlbumCondivisoHaIlCreatorePerPrimoPoiChiHaAggiunto() = runTest(UnconfinedTestDispatcher()) {
    val world = AlbumsTestWorld()
    val id = world.albumBy(other, "Di famiglia", ShareLevel.ADD)
    val ui = controller(world, id, participants(listOf(world.me, other, third, world.me))).ui.value
    assertThat(ui.members.map { it.key }).containsExactly(other.value, world.me.value, third.value).inOrder()
    // I nomi sono quelli della famiglia (qui l'account com'e').
    assertThat(ui.members.first().name).isEqualTo(other.value)
  }

  @Test
  fun unAlbumPersonaleNonHaMembri() = runTest(UnconfinedTestDispatcher()) {
    val world = AlbumsTestWorld()
    val id = (world.albums.create("Mio", AlbumKind.MANUAL) as CreateOutcome.Created).id
    assertThat(controller(world, id, participants(listOf(other))).ui.value.members).isEmpty()
  }

  @Test
  fun senzaLaReplicaRestaIlCreatore() = runTest(UnconfinedTestDispatcher()) {
    val world = AlbumsTestWorld()
    val id = world.albumBy(other, "Di famiglia", ShareLevel.VIEW)
    assertThat(controller(world, id, failing).ui.value.members.map { it.key }).containsExactly(other.value)
  }

  @Test
  fun diSerieNessunoSaChiHaAggiuntoCosa_restaIlCreatore() = runTest(UnconfinedTestDispatcher()) {
    val world = AlbumsTestWorld()
    val id = world.albumBy(world.me, "Mio condiviso", ShareLevel.ADD)
    assertThat(controller(world, id, NoAlbumMembers).ui.value.members.map { it.key }).containsExactly(world.me.value)
  }

  @Test
  fun ilNomeDiUnMembroNonFiniscePerSbaglioInUnRapporto() {
    assertThat(dev.pampa.mycloudgallery.feature.albums.page.AlbumMemberUi("test2", "Marco").toString()).doesNotContain("Marco")
  }
}
