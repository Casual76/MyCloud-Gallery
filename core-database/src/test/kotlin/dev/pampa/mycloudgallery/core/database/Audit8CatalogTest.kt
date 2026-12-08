package dev.pampa.mycloudgallery.core.database

import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.Db.ME
import dev.pampa.mycloudgallery.core.database.Db.T0
import dev.pampa.mycloudgallery.core.database.Db.full
import dev.pampa.mycloudgallery.core.database.Db.obs
import dev.pampa.mycloudgallery.core.database.Db.phone
import dev.pampa.mycloudgallery.core.database.Db.quick
import dev.pampa.mycloudgallery.core.database.Db.stamp
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationState
import dev.pampa.mycloudgallery.core.model.MediaGroupKind
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.model.PersonalFlags
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.model.VersionKind
import dev.pampa.mycloudgallery.core.model.domain.AdoptRefusal
import dev.pampa.mycloudgallery.core.model.domain.Observation
import dev.pampa.mycloudgallery.core.model.domain.RemoteIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **Audit 8, Cantiere 2 (multi-dispositivo e zero doppioni)** sul catalogo vero (Room in memoria, Robolectric):
 *
 * 1. `attachInTransaction` che prende un posto gia' di un altro media: unione atomica (o assorbimento dell'orfano), **zero media orfani**,
 *    l'identita' spodestata resta come alias in `media_alias`, preferiti e nascosti passano al media unito;
 * 2. impronte adottate e copie NAS↔NAS con la stessa impronta rapida: gruppo `PROBABLE_DUPLICATE` subito (coperto anche da `CatalogV3Test`);
 *    `deferredFullHashes` prende i membri dei gruppi provvisori anche sotto la soglia;
 * 3. una copia in `Versioni/` con il record dell'indice (`vkind`, `parent`) si innesta come versione del suo media: mai un doppione;
 * 4. le assenze di un giro completo danno i percorsi per le lapidi; i posti noti in qualunque stato;
 * 6. il giornale del database e' WAL esplicito.
 */
@RunWith(AndroidJUnit4::class)
class Audit8CatalogTest : CatalogTestBase() {

  private val epoch = T0 + 1_000

  private fun nas(path: String, share: String = "alessio"): Location.Nas = Location.Nas(ME, share, NasPath.of(path))

  private fun nasObs(path: String, fingerprint: Fingerprint) =
    Observation(nas(path), FileStamp(fingerprint.size, T0), fingerprint, MediaKind.PHOTO, MediaSource.OTHER)

  /** Nessun media senza posizioni: ogni media del catalogo ha almeno una copia. */
  private suspend fun assertNoOrphans() {
    for (id in db.mediaDao().allIds()) {
      assertThat(catalog.media(MediaId(id))!!.locations).isNotEmpty()
    }
  }

  // --- 1. attachInTransaction: unione atomica, zero orfani ---------------------------------------------------------------------

  @Test
  fun unaCopiaDelBackupSulPostoGiaVistoDallaScansioneUnisceIMediaSenzaOrfani() = runBlocking<Unit> {
    val photo = catalog.record(obs(phone("IMG_1.jpg", 1), full(1))).mediaId!!
    val version = catalog.media(photo)!!.currentVersionId
    // La scansione vede il file del backup prima che il backup lo attacchi: un media a se' (nel gruppo provvisorio), con i suoi dati.
    val scanned = catalog.recordAll(listOf(nasObs("Backup/IMG_1.jpg", quick(1))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0)
      .single().mediaId!!
    assertThat(scanned).isNotEqualTo(photo)
    catalog.setPersonalFlags(scanned, PersonalFlags(favorite = true, hidden = true))

    catalog.attachCopy(photo, version, nas("Backup/IMG_1.jpg"), stamp(full(1)), verifiedAtMillis = T0)

    val survivor = minOf(photo, scanned)
    val loser = maxOf(photo, scanned)
    assertThat(db.mediaDao().count()).isEqualTo(1)
    assertNoOrphans()
    assertThat(catalog.resolve(photo)).isEqualTo(survivor)
    assertThat(catalog.resolve(scanned)).isEqualTo(survivor)
    assertThat(db.mediaDao().aliasTarget(loser.value)).isEqualTo(survivor.value)
    val merged = catalog.media(survivor)!!
    assertThat(merged.locations).hasSize(2)
    assertThat(merged.locations.count { it.isPhone }).isEqualTo(1)
    assertThat(merged.locations.count { it.isNas }).isEqualTo(1)
    assertThat(merged.groupId).isNull()
    // Nel dubbio si nasconde: il nascosto e il preferito del media spodestato non si perdono.
    val flags = db.personalDao().get(survivor.value)!!
    assertThat(flags.hidden).isTrue()
    assertThat(flags.favorite).isTrue()
    db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertThat(it.count).isEqualTo(0) }
  }

  @Test
  fun unaVersioneModificataAttaccataSopraUnMediaDellaScansioneLoAssorbe() = runBlocking<Unit> {
    val photo = catalog.record(obs(phone("IMG_2.jpg", 2), full(2))).mediaId!!
    val original = catalog.media(photo)!!.currentVersionId
    val edit = full(3)
    val edited = catalog.addEditedVersion(photo, original, edit.fullHash!!, edit.quickHash, edit.size)!!
    // La scansione ha visto prima il file modificato sul NAS: un media con quei soli byte, che le regole non possono unire (originali diversi).
    val scanned = catalog.recordAll(listOf(nasObs("Backup/IMG_2.jpg", quick(3))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0)
      .single().mediaId!!
    catalog.setPersonalFlags(scanned, PersonalFlags(hidden = true))

    catalog.attachCopy(photo, edited, nas("Backup/IMG_2.jpg"), FileStamp(edit.size, T0), verifiedAtMillis = T0)

    assertThat(db.mediaDao().count()).isEqualTo(1)
    assertNoOrphans()
    assertThat(catalog.resolve(scanned)).isEqualTo(photo)
    assertThat(db.mediaDao().aliasTarget(scanned.value)).isEqualTo(photo.value)
    val media = catalog.media(photo)!!
    assertThat(media.versions.map { it.id }).containsExactly(original, edited)
    assertThat(media.currentVersionId).isEqualTo(edited)
    assertThat(media.locations.single { it.isNas }.versionId).isEqualTo(edited)
    assertThat(db.personalDao().get(photo.value)!!.hidden).isTrue()
  }

  @Test
  fun unaCopiaSulPostoDelloStessoMediaNonTocca() = runBlocking<Unit> {
    val photo = catalog.record(obs(phone("IMG_4.jpg", 4), full(4))).mediaId!!
    val version = catalog.media(photo)!!.currentVersionId
    catalog.attachCopy(photo, version, nas("Backup/IMG_4.jpg"), stamp(full(4)), verifiedAtMillis = T0)
    catalog.attachCopy(photo, version, nas("Backup/IMG_4.jpg"), stamp(full(4)), verifiedAtMillis = T0)
    assertThat(db.mediaDao().count()).isEqualTo(1)
    assertThat(catalog.media(photo)!!.locations).hasSize(2)
  }

  // --- 2. Hash completi dei gruppi provvisori anche sotto la soglia -------------------------------------------------------------

  @Test
  fun gliHashRimandatiPrendonoIMembriDeiGruppiProvvisoriAncheSottoLaSoglia() = runBlocking<Unit> {
    val small = quick(5)
    val photo = catalog.recordAll(listOf(obs(phone("IMG_5.jpg", 55), small)), MediaCatalog.WhenUndecided.KEEP_SEPARATE).single().mediaId!!
    val copy = catalog.recordAll(listOf(nasObs("Foto/IMG_5.jpg", small)), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0).single().mediaId!!
    val group = db.mediaDao().get(photo.value)!!.groupId!!
    assertThat(db.mediaDao().group(group)!!.kind).isEqualTo(MediaGroupKind.PROBABLE_DUPLICATE.code)
    assertThat(db.mediaDao().get(copy.value)!!.groupId).isEqualTo(group)

    // 300 kB, molto sotto la soglia dei 64 MiB: prima la copia del telefono non si leggeva mai e il gruppo restava "da verificare".
    val found = db.locationDao().deferredFullHashes(minSize = 64L * 1024 * 1024, limit = 10)
    assertThat(found.map { it.mediaStoreId }).containsExactly(55L)
  }

  // --- 3. Versioni mai doppie: l'innesto di una copia di `Versioni/` ----------------------------------------------------------

  private val minorVersion = VersionId("00000000-0000-4000-8000-000000000002")

  @Test
  fun unaCopiaInVersioniSiInnestaNelSuoMediaComeOriginale() = runBlocking<Unit> {
    // Device B: il file modificato al suo posto (il media, con l'id condiviso) e, dall'indice, la copia dell'originale in `Versioni/`.
    val media = catalog.recordAll(listOf(nasObs("Foto/IMG_6.jpg", quick(7))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0).single().mediaId!!
    val current = catalog.media(media)!!.currentVersionId
    val archivedPath = "Versioni/Foto/IMG_6 (originale).jpg"
    val archived = catalog.recordAll(
      listOf(nasObs(archivedPath, quick(6))),
      MediaCatalog.WhenUndecided.KEEP_SEPARATE,
      seenAt = 0L,
      fingerprintAdopted = true,
    ).single().mediaId!!
    assertThat(archived).isNotEqualTo(media)
    catalog.setPersonalFlags(archived, PersonalFlags(hidden = true))

    val claim = IdentityClaim(
      nas(archivedPath).key,
      RemoteIdentity(media, minorVersion, quick(6)),
      archivedVersion = true,
      versionKind = VersionKind.ORIGINAL,
      parentVersionId = null,
    )
    val outcome = catalog.adoptIdentities(listOf(claim)).single()

    assertThat(outcome).isEqualTo(AdoptOutcome.Merged(media))
    assertThat(db.mediaDao().count()).isEqualTo(1)
    assertNoOrphans()
    assertThat(catalog.resolve(archived)).isEqualTo(media)
    val graph = catalog.media(media)!!
    assertThat(graph.versions).hasSize(2)
    // La catena del dispositivo che ha modificato: l'originale e' la copia archiviata (con l'id condiviso), la corrente una sua modifica.
    assertThat(graph.originalVersion.id).isEqualTo(minorVersion)
    assertThat(graph.originalVersion.fingerprint.quickHash).isEqualTo(quick(6).quickHash)
    assertThat(graph.currentVersionId).isEqualTo(current)
    assertThat(graph.currentVersion.kind).isEqualTo(VersionKind.EDITED)
    assertThat(graph.currentVersion.parentId).isEqualTo(minorVersion)
    assertThat(graph.locations).hasSize(2)
    assertThat(graph.locations.single { it.versionId == minorVersion }.location).isEqualTo(nas(archivedPath))
    // Nel dubbio si nasconde: il nascosto della copia innestata vale per il media.
    assertThat(db.personalDao().get(media.value)!!.hidden).isTrue()
    // Una seconda volta: e' gia' una versione di quel media.
    val again = catalog.adoptIdentities(listOf(claim)).single()
    assertThat(again).isNotInstanceOf(AdoptOutcome.Refused::class.java)
    assertThat(db.mediaDao().count()).isEqualTo(1)
    db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertThat(it.count).isEqualTo(0) }
  }

  @Test
  fun unaModificaIntermediaInVersioniEntraComeFigliaDelGenitoreDelRecord() = runBlocking<Unit> {
    val media = catalog.recordAll(listOf(nasObs("Foto/IMG_8.jpg", quick(9))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0).single().mediaId!!
    val original = catalog.media(media)!!.currentVersionId
    val archivedPath = "Versioni/Foto/IMG_8 (versione del 2026-12-01).jpg"
    val archived = catalog.recordAll(listOf(nasObs(archivedPath, quick(8))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = 0L, fingerprintAdopted = true)
      .single().mediaId!!

    val outcome = catalog.adoptIdentities(
      listOf(IdentityClaim(nas(archivedPath).key, RemoteIdentity(media, VersionId.random(), quick(8)), true, VersionKind.EDITED, original)),
    ).single()

    assertThat(outcome).isEqualTo(AdoptOutcome.Merged(media))
    assertThat(catalog.resolve(archived)).isEqualTo(media)
    val graph = catalog.media(media)!!
    assertThat(graph.versions).hasSize(2)
    assertThat(graph.originalVersion.id).isEqualTo(original)
    val grafted = graph.versions.single { it.id != original }
    assertThat(grafted.kind).isEqualTo(VersionKind.EDITED)
    assertThat(grafted.parentId).isEqualTo(original)
    assertThat(graph.currentVersionId).isEqualTo(original)
  }

  @Test
  fun unaCopiaInVersioniDiUnMediaCheQuiNonCeNonPrendeMaiIlSuoId() = runBlocking<Unit> {
    val archivedPath = "Versioni/Foto/IMG_10 (originale).jpg"
    val archived = catalog.recordAll(listOf(nasObs(archivedPath, quick(10))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = 0L, fingerprintAdopted = true)
      .single().mediaId!!
    val unknown = MediaId("00000000-0000-4000-8000-000000000001")

    val outcome = catalog.adoptIdentities(
      listOf(IdentityClaim(nas(archivedPath).key, RemoteIdentity(unknown, minorVersion, quick(10)), true, VersionKind.ORIGINAL, null)),
    ).single()

    // Senza il media qui, l'id del media non si adotta (ruberebbe l'identita' al file corrente quando arrivera'): si riprova.
    assertThat(outcome).isEqualTo(AdoptOutcome.Refused(AdoptRefusal.NOT_PROVEN_IDENTICAL))
    assertThat(catalog.media(unknown)).isNull()
    assertThat(catalog.resolve(archived)).isEqualTo(archived)
  }

  @Test
  fun unaCopiaFuoriDaVersioniSegueLeRegoleDiSempre() = runBlocking<Unit> {
    val media = catalog.recordAll(listOf(nasObs("Foto/IMG_11.jpg", quick(11))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0).single().mediaId!!
    val other = catalog.recordAll(listOf(nasObs("Altro/IMG_12.jpg", quick(12))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = T0).single().mediaId!!
    // Non archiviata: un record che dice "questo e' il media X" per byte diversi e' il rifiuto di D7, non un innesto.
    val outcome = catalog.adoptIdentities(listOf(IdentityClaim(nas("Altro/IMG_12.jpg").key, RemoteIdentity(media, VersionId.random(), quick(12))))).single()
    assertThat(outcome).isEqualTo(AdoptOutcome.Refused(AdoptRefusal.ID_BOUND_TO_OTHER_CONTENT))
    assertThat(db.mediaDao().count()).isEqualTo(2)
    assertThat(catalog.resolve(other)).isEqualTo(other)
  }

  // --- 4. Lapidi e posti noti ----------------------------------------------------------------------------------------------------

  @Test
  fun leAssenzeDiUnGiroDannoIPercorsiDelleLapidiSoloPerIFileVistiDallaScansione() = runBlocking<Unit> {
    catalog.recordAll(listOf(nasObs("Foto/A.jpg", full(21)), nasObs("Foto/B.jpg", full(22))), seenAt = T0)
    catalog.recordAll(listOf(nasObs("Foto/C.jpg", quick(23))), MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = 0L, fingerprintAdopted = true)

    val vanished = catalog.markVanishedInSharePaths(ME, "alessio", epoch, cap = 10)

    assertThat(vanished.count).isEqualTo(3)
    assertThat(vanished.paths).containsExactly(NasPath.of("Foto/A.jpg"), NasPath.of("Foto/B.jpg"))
    assertThat(vanished.toString()).doesNotContain("Foto")
    assertThat(catalog.nasLocationAt(nas("Foto/A.jpg"))!!.state).isEqualTo(LocationState.ABSENT)
    // Un posto assente resta noto (la scansione di `Versioni/` non lo prende per nuovo).
    assertThat(catalog.knownLocationKeys(listOf(nas("Foto/A.jpg").key, nas("Foto/Z.jpg").key))).containsExactly(nas("Foto/A.jpg").key)
  }

  // --- 6. WAL esplicito ----------------------------------------------------------------------------------------------------------

  @Test
  fun ilGiornaleDelDatabaseEWalEsplicito() {
    assertThat(GalleryDatabase.JOURNAL_MODE).isEqualTo(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
  }
}
