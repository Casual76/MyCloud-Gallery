package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import dev.pampa.mycloudgallery.core.describe.contract.DescribeStrings
import dev.pampa.mycloudgallery.core.describe.rules.ItalianDescribeWords
import dev.pampa.mycloudgallery.core.describe.rules.MediaDescribers
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.SectionInfo
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.places.contract.PlaceNames
import dev.pampa.mycloudgallery.feature.library.R
import dev.pampa.mycloudgallery.core.library.text.GalleryDates
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

// Le parole della griglia: titoli delle intestazioni, durate, descrizioni per il lettore di schermo. Tutto in italiano:
// le date passano dall'unico punto di formattazione della galleria (`GalleryDates`, Locale.ITALIAN, come i luoghi).

/** Le stringhe della griglia, risolte una volta per composizione della griglia (non per cella). */
@Immutable
internal class GridStrings(
  val today: String,
  val yesterday: String,
  val kindPhoto: String,
  val kindVideo: String,
  val kindMotion: String,
  val kindRaw: String,
  val kindAnimated: String,
  val favoriteFeminine: String,
  val favoriteMasculine: String,
  val editedFeminine: String,
  val editedMasculine: String,
  val unreadable: String,
  val estimated: String,
  val duration: String,
  val group: String,
  val phoneOnly: String,
  val nasOnly: String,
  val both: String,
  val safe: String,
  val toVerify: String,
  /** Fase 5 (D15): "problema con il backup", per un media con `CellFlags.BACKUP_PROBLEM`. */
  val backupProblem: String,
  /** Fase 5 (D36): "%1$s copie simili", per la copertina di un gruppo `CellFlags.SIMILAR_COPIES`. */
  val similarCopies: String,
  val open: String,
  val select: String,
  val deselect: String,
  val scrubber: String,
)

@Composable
internal fun rememberGridStrings(): GridStrings {
  // La configurazione (lingua) e' la chiave: un cambio di lingua ricrea le stringhe.
  val configuration = LocalConfiguration.current
  val values = listOf(
    stringResource(R.string.library_today),
    stringResource(R.string.library_yesterday),
    stringResource(R.string.grid_kind_photo),
    stringResource(R.string.grid_kind_video),
    stringResource(R.string.grid_kind_motion),
    stringResource(R.string.grid_kind_raw),
    stringResource(R.string.grid_kind_animated),
    stringResource(R.string.grid_desc_favorite_f),
    stringResource(R.string.grid_desc_favorite_m),
    stringResource(R.string.grid_desc_edited_f),
    stringResource(R.string.grid_desc_edited_m),
    stringResource(R.string.grid_desc_unreadable),
    stringResource(R.string.grid_desc_estimated),
    stringResource(R.string.grid_desc_duration),
    stringResource(R.string.grid_desc_group),
    stringResource(R.string.grid_desc_phone_only),
    stringResource(R.string.grid_desc_nas_only),
    stringResource(R.string.grid_desc_both),
    stringResource(R.string.grid_desc_safe),
    stringResource(R.string.grid_desc_to_verify),
    stringResource(R.string.grid_action_open),
    stringResource(R.string.grid_action_select),
    stringResource(R.string.grid_action_deselect),
    stringResource(R.string.library_scrubber),
    stringResource(R.string.grid_desc_backup_problem),
    stringResource(R.string.grid_desc_similar_copies),
  )
  return remember(configuration, values) {
    GridStrings(
      today = values[0], yesterday = values[1], kindPhoto = values[2], kindVideo = values[3], kindMotion = values[4],
      kindRaw = values[5], kindAnimated = values[6], favoriteFeminine = values[7], favoriteMasculine = values[8],
      editedFeminine = values[9], editedMasculine = values[10], unreadable = values[11], estimated = values[12],
      duration = values[13], group = values[14], phoneOnly = values[15], nasOnly = values[16], both = values[17],
      safe = values[18], toVerify = values[19], open = values[20], select = values[21], deselect = values[22],
      scrubber = values[23], backupProblem = values[24], similarCopies = values[25],
    )
  }
}

internal object GridText {

  /** `aaaammgg` -> data. */
  fun date(day: Int): LocalDate = LocalDate.of(day / 10_000, (day / 100) % 100, day % 100)

  /** "Marzo 2024" (P11: le date passano tutte da `GalleryDates`, sempre in italiano). */
  fun month(month: YearMonth): String = GalleryDates.monthYear(month)

  /**
   * Il titolo di un'intestazione (§2.4): Anni "2024"; Mesi "Marzo 2024"; Giorni "Oggi", "Ieri", "Martedì 12 marzo" (con
   * l'anno se non e' quello in corso). "Tutte" non ha intestazioni: per lei vale il mese.
   */
  fun sectionTitle(section: SectionInfo, today: LocalDate, strings: GridStrings): String = when (section.level) {
    GridLevel.YEARS -> (section.firstDay / 10_000).toString()
    GridLevel.MONTHS, GridLevel.ALL -> month(section.firstMonth)
    GridLevel.DAYS -> {
      val day = date(section.firstDay)
      when {
        day == today -> strings.today
        day == today.minusDays(1) -> strings.yesterday
        else -> GalleryDates.weekdayTitle(day, withYear = day.year != today.year)
      }
    }
  }

  /**
   * Le forme **piu' corte** di [sectionTitle], dalla piu' lunga alla piu' stretta (GF-2, review della beta): sul telefono stretto, con i
   * quattro tasti nella capsula, la data lunga non entra nell'etichetta in alto, che mostra la prima forma che entra invece dei puntini.
   * Giorni: «Mer 20 nov 2024», «20 nov 2024» e, per il testo grande, «20 nov 24» e «20/11/24» (nell'anno in corso «Mer 20 nov» e
   * «20 nov»). Mesi e "Tutte": «Nov 2024» e «11/2024». "Oggi", "Ieri" e gli anni non hanno forme piu' corte. Le intestazioni della lista, che hanno
   * tutta la larghezza, restano lunghe; TalkBack legge sempre [sectionTitle].
   */
  fun sectionShorterTitles(section: SectionInfo, today: LocalDate): List<String> = when (section.level) {
    GridLevel.YEARS -> emptyList()
    GridLevel.MONTHS, GridLevel.ALL -> shorterMonths(section.firstMonth)
    GridLevel.DAYS -> {
      val day = date(section.firstDay)
      when {
        day == today || day == today.minusDays(1) -> emptyList()
        day.year == today.year -> listOf(GalleryDates.weekdayTitleShort(day, withYear = false), GalleryDates.dayMonthShort(day, withYear = false))
        else -> listOf(
          GalleryDates.weekdayTitleShort(day, withYear = true),
          GalleryDates.dayMonthShort(day, withYear = true),
          GalleryDates.dayMonthShortYear(day),
          GalleryDates.numericDate(day),
        )
      }
    }
  }

  /** Le forme piu' corte di [month]: «Nov 2024» e, per il testo grande accanto a tutti i tasti, «11/2024». */
  fun shorterMonths(month: YearMonth): List<String> = listOf(GalleryDates.monthYearShort(month), GalleryDates.numericMonth(month))

  /** Il luogo sotto il titolo: per Mesi e Giorni il riassunto dei luoghi della sezione; Anni dice solo l'anno. */
  fun sectionPlace(section: SectionInfo, names: PlaceNames): String? =
    if (section.level == GridLevel.YEARS || section.topPlaces.isEmpty()) null else names.summary(section.topPlaces, section.distinctPlaces).ifBlank { null }

  /** "0:42", "12:05", "1:03:20": le cifre come le scrive Foto, senza `String.format` (si chiama per ogni video in vista). */
  fun duration(durationMs: Long): String {
    val total = (durationMs / 1_000).coerceAtLeast(0)
    val hours = total / 3_600
    val minutes = (total % 3_600) / 60
    val seconds = total % 60
    val builder = StringBuilder(8)
    if (hours > 0) {
      builder.append(hours).append(':')
      if (minutes < 10) builder.append('0')
    }
    builder.append(minutes).append(':')
    if (seconds < 10) builder.append('0')
    return builder.append(seconds).toString()
  }

  /**
   * La descrizione di una cella per il lettore di schermo: "Foto, 12 marzo 2024, 10:15, Oslo, preferita, solo sul NAS"
   * (la presenza in fondo: e' cio' che il disco in alto a destra dice, `PresenceBadge` dell'indice). Compose la
   * costruisce quando aggiorna la semantica di una cella: succede **anche scorrendo** e senza un lettore di schermo, quindi deve restare leggera.
   *
   * L'ora e' quella del fuso del telefono: l'indice tiene il giorno nell'ora del posto (E-P5) ma non il fuso. Se le due
   * non concordano sul giorno (uno scatto in viaggio), l'ora si omette invece di contraddire la data.
   */
  fun describe(
    snapshot: TimelineSnapshot,
    index: Int,
    strings: GridStrings,
    places: PlaceNames,
    zone: ZoneId,
  ): String {
    // Fase 10 (P7, D22): le parole sono sempre quelle di GridStrings, il testo lo scrive il descrittore unico (MediaDescriber): quello legato da
    // :app con le porte vere (persone e testo letto, solo con uno strumento di accessibilita' attivo) o, in sua assenza, il ripiego senza porte.
    // Per i fatti di oggi il testo e' identico a quello di prima (GridTextDescribeNonRegressionTest).
    val describer = MediaDescribers.shared(places, strings.describeStrings())
    return MediaDescribers.describeCell(describer, snapshot, index, zone) ?: strings.kindPhoto
  }

  /** Le parole della griglia nella forma del descrittore: quelle di oggi, piu' le quattro di D22 (persone e testo letto). */
  private fun GridStrings.describeStrings(): DescribeStrings {
    val words = ItalianDescribeWords.VALUE
    return DescribeStrings(
      kindPhoto = kindPhoto, kindVideo = kindVideo, kindMotion = kindMotion, kindRaw = kindRaw, kindAnimated = kindAnimated,
      favoriteFeminine = favoriteFeminine, favoriteMasculine = favoriteMasculine, editedFeminine = editedFeminine,
      editedMasculine = editedMasculine, unreadable = unreadable, estimated = estimated, duration = duration, group = group,
      similarCopies = similarCopies, phoneOnly = phoneOnly, nasOnly = nasOnly, both = both, safe = safe, toVerify = toVerify,
      backupProblem = backupProblem, withPeople = words.withPeople, and = words.and, others = words.others, withText = words.withText,
    )
  }
}
