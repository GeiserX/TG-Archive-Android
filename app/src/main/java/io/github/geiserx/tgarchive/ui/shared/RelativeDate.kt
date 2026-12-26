package io.github.geiserx.tgarchive.ui.shared

import android.icu.text.DateFormat as IcuDateFormat
import android.icu.util.TimeZone as IcuTimeZone
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.geiserx.tgarchive.R
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/**
 * The short date of a list row, as on iOS: the time today, "Yesterday", the
 * weekday within the last week, the day and month this year, the full date
 * before that. A date ahead of the device's clock shows the full numeric date.
 *
 * Chat rows, topic rows and search results use it, so every list words a date
 * the same way.
 */
object RelativeDate {
    /**
     * The date shapes this formatter asks for, as Unicode skeletons. ICU turns
     * each into the locale's own order, words and separators, as iOS's
     * `Date.FormatStyle` does; tests pass fixed patterns.
     */
    enum class Skeleton(val value: String) {
        TIME_12("hm"),
        TIME_24("Hm"),
        WEEKDAY("EEEE"),
        DAY_MONTH("dMMM"),
        DAY_MONTH_YEAR("dMMMy"),
        NUMERIC_DATE("yMd"),
        DATE_TIME_12("dMMMyhm"),
        DATE_TIME_24("dMMMyHm"),
    }

    /**
     * Formats [date] relative to [now] in [zone]. [yesterday] is the
     * localized word; [render] writes the date in the shape of a skeleton.
     */
    fun format(
        date: Instant,
        now: Instant,
        zone: ZoneId,
        yesterday: String,
        is24Hour: Boolean,
        render: (Skeleton, ZonedDateTime) -> String,
    ): String {
        val local = date.atZone(zone)
        val days = ChronoUnit.DAYS.between(local.toLocalDate(), now.atZone(zone).toLocalDate())
        fun format(skeleton: Skeleton) = render(skeleton, local)
        return when {
            days < 0 || date.isAfter(now) -> format(Skeleton.NUMERIC_DATE)
            days == 0L -> format(if (is24Hour) Skeleton.TIME_24 else Skeleton.TIME_12)
            days == 1L -> yesterday
            days < 7 -> format(Skeleton.WEEKDAY)
            local.year == now.atZone(zone).year -> format(Skeleton.DAY_MONTH)
            else -> format(Skeleton.DAY_MONTH_YEAR)
        }
    }

    /**
     * Writes [date] in [locale] with ICU, which ships with Android from API
     * 24. ICU, not `java.time`, because some locales' best patterns use
     * fields (day periods) that the API 26 `java.time` cannot parse.
     */
    fun icu(locale: Locale, skeleton: Skeleton, date: ZonedDateTime): String {
        val format = IcuDateFormat.getInstanceForSkeleton(skeleton.value, locale)
        format.timeZone = IcuTimeZone.getTimeZone(date.zone.id)
        return format.format(Date.from(date.toInstant()))
    }
}

/**
 * [date] as a list row shows it, in the app's language, the device's time
 * zone and its 12- or 24-hour setting. [now] is read once per call: a row
 * recomposes when its data changes, which is often enough for a list.
 */
@Composable
fun relativeDate(date: Instant, now: Instant = Instant.now()): String {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val is24Hour = DateFormat.is24HourFormat(context)
    val yesterday = stringResource(R.string.date_yesterday)
    return RelativeDate.format(
        date = date,
        now = now,
        zone = ZoneId.systemDefault(),
        yesterday = yesterday,
        is24Hour = is24Hour,
        render = { skeleton, local -> RelativeDate.icu(locale, skeleton, local) },
    )
}

/** [date] in full, with its year and time, in the app's language and the device's time zone. */
@Composable
fun dateAndTime(date: Instant): String {
    val skeleton = if (DateFormat.is24HourFormat(LocalContext.current)) RelativeDate.Skeleton.DATE_TIME_24
        else RelativeDate.Skeleton.DATE_TIME_12
    return RelativeDate.icu(LocalLocale.current.platformLocale, skeleton, date.atZone(ZoneId.systemDefault()))
}
