package dev.pampa.mycloudgallery.feature.albums.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import dev.antigravity.fluidengine.ui.fluid.FluidAvatarItem
import dev.antigravity.fluidengine.ui.fluid.FluidAvatarStack
import dev.antigravity.fluidengine.ui.fluid.FluidScreenDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidSkeletonTile
import dev.antigravity.fluidengine.ui.fluid.fluidAvatarStackDescription
import dev.antigravity.fluidengine.ui.fluid.icons.CalendarMonth
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryWall
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.albums.R
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumThumbnails
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumCoverThumb
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumDimens
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumText
import java.time.LocalDate
import kotlin.math.roundToInt

/** I segni delle prove sulla testata della pagina di un album e sul suo scheletro (Wave 3, Cantiere 8). */
internal object AlbumPageTags {
  const val Hero = "album_testata"
  const val Cover = "album_copertina"
  const val Dates = "album_date"
  const val Members = "album_membri"
  const val Skeleton = "album_scheletro"
}

/** Le date di un album: la foto piu' vecchia e la piu' recente (il giorno del posto dello scatto, E-P5). */
internal data class AlbumDates(val first: LocalDate, val last: LocalDate)

/**
 * Le date di [view] (gli elementi **visibili** dell'album: i nascosti non ci sono, D22), o null se nessun elemento ha una data. Una passata sola
 * sui giorni dell'istantanea, senza allocare. Funzione pura.
 */
internal fun albumDatesOf(view: TimelineView): AlbumDates? {
  var min = Int.MAX_VALUE
  var max = Int.MIN_VALUE
  val snapshot = view.snapshot
  for (at in 0 until view.size) {
    val day = snapshot.localDayAt(view.snapshotIndex(at))
    if (day <= 0) continue
    if (day < min) min = day
    if (day > max) max = day
  }
  if (min == Int.MAX_VALUE) return null
  val first = AlbumText.dayOf(min) ?: return null
  val last = AlbumText.dayOf(max) ?: return null
  return AlbumDates(first, last)
}

/**
 * La copertina della testata, **solo se e' fra gli elementi visibili dell'album** (fail-closed sui Nascosti, D22, D31, E-H8): una copertina che
 * la vista di adesso non ha (nascosta, sparita, non ancora letta) non si mostra, e la testata resta con le date. Funzione pura.
 */
internal fun heroCoverOf(album: Album, items: TimelineView): MediaId? {
  val cover = album.cover.media ?: return null
  return cover.takeIf { items.viewIndexOf(it) >= 0 }
}

/**
 * La testata fotografica di un album (Wave 3, Cantiere 8, «aperture fotografiche»): la copertina **da bordo a bordo** ([AlbumDimens.HeroRatio], al
 * piu' [AlbumDimens.HeroMaxHeight]) e sotto, in una riga, **le date** dalla foto piu' vecchia alla piu' recente e, per un album condiviso, **il
 * mosaico dei membri** (`FluidAvatarStack`, lo stesso avatar delle persone in tutta l'app). Il titolo e' quello grande della schermata, sopra.
 *
 * Col testo al 200% le date vanno a capo accanto al mosaico (che non cresce); da destra a sinistra la riga si specchia e la copertina resta
 * simmetrica. TalkBack legge le date come frase («Foto dal … al …») e i membri per nome.
 */
@Composable
internal fun AlbumHero(
  album: Album,
  items: TimelineView,
  members: List<AlbumMemberUi>,
  thumbnails: AlbumThumbnails,
  modifier: Modifier = Modifier,
) {
  val cover = remember(album, items) { heroCoverOf(album, items) }
  val dates = remember(items) { albumDatesOf(items) }
  if (cover == null && dates == null && members.isEmpty()) return
  Column(
    modifier = modifier.fillMaxWidth().padding(top = AlbumDimens.TightGap, bottom = AlbumDimens.BlockGap / 2).testTag(AlbumPageTags.Hero),
    verticalArrangement = Arrangement.spacedBy(AlbumDimens.BlockGap),
  ) {
    if (cover != null) {
      AlbumCoverThumb(
        media = cover,
        thumbnails = thumbnails,
        albumId = album.id,
        shape = RectangleShape,
        modifier = Modifier.pageBleed().heroHeight(AlbumDimens.HeroRatio, AlbumDimens.HeroMaxHeight).testTag(AlbumPageTags.Cover),
      )
    }
    if (dates != null || members.isNotEmpty()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AlbumDimens.TightGap),
      ) {
        if (dates != null) {
          val shown = AlbumText.dateRange(dates.first, dates.last)
          val spoken = if (dates.first == dates.last) shown else stringResource(R.string.album_dates_spoken, AlbumText.day(dates.first), AlbumText.day(dates.last))
          Row(
            modifier = Modifier.weight(1f).testTag(AlbumPageTags.Dates).clearAndSetSemantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AlbumDimens.TightGap),
          ) {
            Icon(imageVector = FluidIcons.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(AlbumDimens.HeroGlyph))
            Text(text = shown, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
          }
        } else {
          Spacer(Modifier.weight(1f))
        }
        if (members.isNotEmpty()) MembersStack(members)
      }
    }
  }
}

/** Il mosaico dei membri: fino a quattro celle, il resto in «+N»; TalkBack dice i nomi (e «e altri N»). */
@Composable
private fun MembersStack(members: List<AlbumMemberUi>) {
  val names = members.map { it.name }
  val spoken = stringResource(R.string.album_members_spoken, fluidAvatarStackDescription(names))
  FluidAvatarStack(
    items = members.map { FluidAvatarItem(name = it.name, key = it.key) },
    size = AlbumDimens.MemberStack,
    contentDescription = spoken,
    modifier = Modifier.testTag(AlbumPageTags.Members),
  )
}

/**
 * Lo scheletro della pagina mentre l'album si apre (Wave 3, Cantiere 8): la copertina della testata e la griglia in `FluidSkeletonTile` (il
 * segnaposto che respira dell'engine, fermo con «Riduci movimento»), della stessa forma di cio' che arriva: niente salta quando arriva. Per
 * TalkBack e' una cosa sola, «Apro l'album…».
 */
internal fun LazyListScope.albumSkeleton(columns: Int, cells: Int, description: String) {
  item(key = "skeleton-hero", contentType = "skeleton-hero") {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = AlbumDimens.TightGap, bottom = AlbumDimens.BlockGap / 2)
        .testTag(AlbumPageTags.Skeleton)
        .semantics { contentDescription = description },
    ) {
      FluidSkeletonTile(
        modifier = Modifier.pageBleed().heroHeight(AlbumDimens.HeroRatio, AlbumDimens.HeroMaxHeight),
        aspectRatio = AlbumDimens.HeroRatio,
        caption = false,
        shape = RectangleShape,
      )
    }
  }
  val perRow = columns.coerceAtLeast(1)
  val rows = (cells.coerceAtLeast(0) + perRow - 1) / perRow
  for (row in 0 until rows) {
    item(key = "skeleton-row-$row", contentType = "skeleton-row") {
      Row(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(GalleryWall.Gap)) {
        val inRow = minOf(perRow, cells - row * perRow)
        repeat(inRow) { FluidSkeletonTile(modifier = Modifier.weight(1f), aspectRatio = 1f, caption = false) }
        repeat(perRow - inRow) { Spacer(Modifier.weight(1f)) }
      }
    }
  }
}

/**
 * Un elemento della pagina largo **da bordo a bordo**: si allarga dei margini della pagina ([FluidScreenDefaults.HorizontalPadding], quelli di
 * `FluidScreen` sul telefono) da tutte e due le parti, simmetrico (vale anche da destra a sinistra). Sul tablet, dove la colonna e' centrata, sporge
 * dei soli margini.
 */
internal fun Modifier.pageBleed(): Modifier = layout { measurable, constraints ->
  if (!constraints.hasBoundedWidth) {
    val placeable = measurable.measure(constraints)
    return@layout layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
  }
  val bleed = FluidScreenDefaults.HorizontalPadding.roundToPx()
  val width = constraints.maxWidth + 2 * bleed
  val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
  layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(-bleed, 0) }
}

/** Alta la larghezza diviso [ratio] (larghezza/altezza), al piu' [max]: la copertina resta larga quanto lo schermo e si taglia in altezza. */
internal fun Modifier.heroHeight(ratio: Float, max: Dp): Modifier = layout { measurable, constraints ->
  if (!constraints.hasBoundedWidth) {
    val placeable = measurable.measure(constraints)
    return@layout layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
  }
  val width = constraints.maxWidth
  val natural = if (ratio > 0f) (width / ratio).roundToInt() else max.roundToPx()
  val height = minOf(natural, max.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
  val placeable = measurable.measure(Constraints.fixed(width, height))
  layout(width, height) { placeable.placeRelative(0, 0) }
}
