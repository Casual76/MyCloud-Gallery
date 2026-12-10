package dev.pampa.mycloudgallery.feature.albums.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import dev.pampa.mycloudgallery.core.albums.contract.ShareExclusion
import dev.pampa.mycloudgallery.core.albums.contract.SharePlan
import dev.pampa.mycloudgallery.core.albums.contract.SharePlanKind
import dev.pampa.mycloudgallery.core.albums.contract.TitleProblem
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.model.AlbumSort
import dev.pampa.mycloudgallery.core.model.ShareLevel
import dev.pampa.mycloudgallery.feature.albums.R
import dev.pampa.mycloudgallery.feature.albums.contract.WhyBlocked
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.Visibility
import dev.pampa.mycloudgallery.core.designsystem.icons.GroupAdd

// I TESTI DELLE SCHERMATE DEGLI ALBUM che si compongono con dei numeri (Fase 7, P10): funzioni pure sopra `Resources`, cosi' le prova un test
// senza Compose e le usano tutte le schermate. Mai un titolo, un nome o un percorso in un log (D37): qui i nomi arrivano gia' scritti.

internal object AlbumText {

  /** "42 elementi". */
  fun items(resources: Resources, n: Int): String = resources.getQuantityString(R.plurals.albums_items, n, GalleryNumbers.format(n))

  /** "12 foto e 3 video (1,2 GB)", o solo le foto, o solo i video; la dimensione solo se qualcosa si sposta. */
  fun planCounts(context: Context, plan: SharePlan): String {
    val resources = context.resources
    val photos = plan.photos
    val videos = plan.videos
    val parts = buildList {
      if (photos > 0) add(resources.getQuantityString(R.plurals.share_photos, photos, photos))
      if (videos > 0) add(resources.getQuantityString(R.plurals.share_videos, videos, videos))
    }
    val counts = if (parts.size == 2) resources.getString(R.string.share_counts_both, parts[0], parts[1]) else parts.firstOrNull().orEmpty()
    val bytes = plan.bytes
    return if (bytes > 0) resources.getString(R.string.share_counts_with_size, counts, Formatter.formatFileSize(context, bytes)) else counts
  }

  /** La frase del foglio, secondo il genere di piano e secondo che qualcosa si sposti o sia tutto gia' nell'area comune. */
  fun planMessage(context: Context, plan: SharePlan): String {
    val resources = context.resources
    val counts = planCounts(context, plan)
    return when (plan.kind) {
      SharePlanKind.SHARE ->
        // I4: la cartella la dice la riga «Cartella» sotto; la frase dice solo dove vanno e chi li vedra'.
        if (plan.bytes == 0L) resources.getString(R.string.share_message_share_reference, counts) else resources.getString(R.string.share_message_share, counts)
      SharePlanKind.BRING_BACK -> resources.getString(R.string.share_message_bring_back, counts)
      SharePlanKind.ADOPT -> resources.getString(R.string.share_message_adopt, counts)
    }
  }

  /**
   * Perche' non si puo' scrivere. CA-1 (revisione funzionale della Fase 10): "scritture ferme" con il manifest firmato (`LocalWritesHeldByRelease`) dice "questa
   * versione va aggiornata", non "riprovo da sola appena si puo'".
   */
  @Composable
  @ReadOnlyComposable
  @StringRes
  fun blocked(why: WhyBlocked): Int = blocked(why, dev.pampa.mycloudgallery.core.designsystem.state.LocalWritesHeldByRelease.current)

  @StringRes
  fun blocked(why: WhyBlocked, heldByRelease: Boolean): Int = when (why) {
    WhyBlocked.AFTER_TESTS -> R.string.album_blocked_after_tests
    WhyBlocked.READ_ONLY -> R.string.album_blocked_read_only
    WhyBlocked.WRITES_PAUSED -> if (heldByRelease) R.string.album_blocked_release else R.string.album_blocked_paused
    WhyBlocked.NO_NAS -> R.string.album_blocked_no_nas
    WhyBlocked.TOO_MANY_ITEMS -> R.string.album_blocked_too_many
    WhyBlocked.NOT_ACTIVE -> R.string.album_blocked_not_active
  }

  @StringRes
  fun titleProblem(problem: TitleProblem): Int = when (problem) {
    TitleProblem.EMPTY -> R.string.albums_title_empty
    TitleProblem.TOO_LONG -> R.string.albums_title_too_long
    TitleProblem.FORBIDDEN_CHARS -> R.string.albums_title_forbidden
  }

  /** Il segno di un livello di condivisione: tutti fanno tutto (il gruppo), gli altri aggiungono (il gruppo con il +), gli altri guardano (l'occhio). */
  fun levelIcon(level: ShareLevel): ImageVector = when (level) {
    ShareLevel.ALL -> FluidIcons.Group
    ShareLevel.ADD -> FluidIcons.GroupAdd
    ShareLevel.VIEW -> FluidIcons.Visibility
  }

  @StringRes
  fun level(level: ShareLevel): Int = when (level) {
    ShareLevel.ALL -> R.string.album_level_all
    ShareLevel.ADD -> R.string.album_level_add
    ShareLevel.VIEW -> R.string.album_level_view
  }

  @StringRes
  fun levelDetail(level: ShareLevel): Int = when (level) {
    ShareLevel.ALL -> R.string.album_level_all_detail
    ShareLevel.ADD -> R.string.album_level_add_detail
    ShareLevel.VIEW -> R.string.album_level_view_detail
  }

  @StringRes
  fun sort(sort: AlbumSort): Int = when (sort) {
    AlbumSort.OLDEST_FIRST -> R.string.album_sort_oldest
    AlbumSort.NEWEST_FIRST -> R.string.album_sort_newest
    AlbumSort.CUSTOM -> R.string.album_sort_custom
  }

  /** Una riga per ogni motivo per cui dei media restano fuori, con il loro numero: "3 già nell'album". */
  fun excluded(resources: Resources, reason: ShareExclusion, n: Int): String = resources.getString(
    when (reason) {
      ShareExclusion.OTHERS_AREA -> R.string.share_excluded_others_area
      ShareExclusion.HIDDEN_LEFT_OUT -> R.string.share_excluded_hidden
      ShareExclusion.ALREADY_IN_ALBUM -> R.string.share_excluded_already
      ShareExclusion.UNAVAILABLE -> R.string.share_excluded_unavailable
      ShareExclusion.NOT_MINE -> R.string.share_excluded_not_mine
      ShareExclusion.NOT_IN_COMMON -> R.string.share_excluded_not_in_common
      // Revisione B (SG-1, I4): il caricamento dal telefono non partirebbe; il foglio lo dice invece di prometterlo.
      ShareExclusion.UPLOAD_BLOCKED -> R.string.share_excluded_upload_blocked
    },
    n,
  )

  private val DayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALIAN)
  private val ShortDayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALIAN)

  /** "14 marzo 2026". */
  fun day(day: LocalDate): String = day.format(DayFormat)

  /** "14 mar 2026": nelle righe strette. */
  fun shortDay(day: LocalDate): String = day.format(ShortDayFormat)

  private val DayMonthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.ITALIAN)
  private val MonthYearFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)

  /**
   * Wave 3 (Cantiere 8): le date della testata di un album, dalla piu' vecchia alla piu' recente, nella forma piu' corta che non perde niente:
   * "14 marzo 2026" (un giorno), "3–14 marzo 2026" (un mese), "3 marzo – 14 aprile 2026" (un anno), "3 mar 2025 – 14 apr 2026" (piu' anni).
   */
  fun dateRange(first: LocalDate, last: LocalDate): String {
    val (from, to) = if (first <= last) first to last else last to first
    return when {
      from == to -> day(from)
      from.year == to.year && from.month == to.month -> "${from.dayOfMonth}–${to.dayOfMonth} ${to.format(MonthYearFormat)}"
      from.year == to.year -> "${from.format(DayMonthFormat)} – ${day(to)}"
      else -> "${shortDay(from)} – ${shortDay(to)}"
    }
  }

  /** Il giorno di una cella dell'istantanea (`aaaammgg`), o null se la cella non ha data. */
  fun dayOf(yyyymmdd: Int): LocalDate? {
    if (yyyymmdd <= 0) return null
    return try {
      LocalDate.of(yyyymmdd / 10_000, yyyymmdd / 100 % 100, yyyymmdd % 100)
    } catch (_: java.time.DateTimeException) {
      null
    }
  }
}
