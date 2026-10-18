package top.maimaioo.cnbapp.android.repository

import android.content.Context
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val HOLIDAY_CALENDAR_CACHE_TTL_MILLIS = 7L * 24 * 60 * 60 * 1_000
internal const val HOLIDAY_CALENDAR_CACHE_SCHEMA = 2

internal class ChinaHolidayCalendarRepository(
    context: Context,
    private val client: OkHttpClient = createClient(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun loadCalendar(): ChinaWorkCalendar? = withContext(Dispatchers.IO) {
        val now = nowMillis()
        val year = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = now }.get(Calendar.YEAR)
        val cachedCalendar = decodeCachedWorkCalendar(
            preferences.getString(KEY_DATES, null), preferences.getString(KEY_WORKDAYS, null),
            preferences.getInt(KEY_SCHEMA, 0),
        ) ?: ChinaWorkCalendar()
        val refreshedAt = preferences.getLong(KEY_REFRESHED_AT, 0L)
        val cacheIsFresh = holidayCalendarCacheIsFresh(
            refreshedAtMillis = refreshedAt,
            nowMillis = now,
            refreshedYear = preferences.getInt(KEY_REFRESHED_YEAR, 0),
            currentYear = year,
        )

        if (!cachedCalendar.isEmpty && cacheIsFresh) return@withContext cachedCalendar

        val updatedCalendar = try {
            fetchCalendar()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (updatedCalendar == null || updatedCalendar.isEmpty) {
            return@withContext cachedCalendar.takeUnless { it.isEmpty }
        }

        preferences.edit()
            .putString(KEY_DATES, updatedCalendar.holidayDates.sorted().joinToString(","))
            .putString(KEY_WORKDAYS, updatedCalendar.workdayDates.sorted().joinToString(","))
            .putInt(KEY_SCHEMA, HOLIDAY_CALENDAR_CACHE_SCHEMA)
            .putLong(KEY_REFRESHED_AT, now)
            .putInt(KEY_REFRESHED_YEAR, year)
            .apply()
        updatedCalendar
    }

    private fun fetchCalendar(): ChinaWorkCalendar {
        val request = Request.Builder()
            .url(CALENDAR_URL)
            .header("Accept", "text/calendar")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Holiday calendar request failed: ${response.code}")
            val body = response.body?.string() ?: throw IOException("Holiday calendar response was empty")
            parseChinaWorkCalendar(body).takeUnless { it.isEmpty }
                ?: throw IOException("Holiday calendar contained no holiday events")
        }
    }

    companion object {
        private const val PREFS_NAME = "china_holiday_calendar"
        private const val KEY_DATES = "holiday_dates"
        private const val KEY_WORKDAYS = "workday_dates"
        private const val KEY_SCHEMA = "calendar_schema"
        private const val KEY_REFRESHED_AT = "refreshed_at"
        private const val KEY_REFRESHED_YEAR = "refreshed_year"
        private const val CALENDAR_URL =
            "https://www.shuyz.com/githubfiles/china-holiday-calender/master/holidayCal.ics"
        private fun createClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}

internal fun holidayCalendarCacheIsFresh(
    refreshedAtMillis: Long,
    nowMillis: Long,
    refreshedYear: Int,
    currentYear: Int,
): Boolean = refreshedAtMillis > 0 &&
    nowMillis >= refreshedAtMillis &&
    nowMillis - refreshedAtMillis < HOLIDAY_CALENDAR_CACHE_TTL_MILLIS &&
    refreshedYear == currentYear

internal fun parseChinaWorkCalendar(ics: String): ChinaWorkCalendar {
    val unfoldedLines = mutableListOf<String>()
    ics.replace("\r\n", "\n").replace('\r', '\n').lineSequence().forEach { line ->
        if (line.startsWith(' ') || line.startsWith('\t')) {
            if (unfoldedLines.isNotEmpty()) {
                unfoldedLines[unfoldedLines.lastIndex] += line.drop(1)
            }
        } else {
            unfoldedLines += line
        }
    }

    val holidayDates = linkedSetOf<Int>()
    val workdayDates = linkedSetOf<Int>()
    var inEvent = false
    var startDate: Int? = null
    var endDate: Int? = null
    var summary: String? = null
    var cancelled = false

    unfoldedLines.forEach { line ->
        when (line.uppercase(Locale.ROOT)) {
            "BEGIN:VEVENT" -> {
                inEvent = true
                startDate = null
                endDate = null
                summary = null
                cancelled = false
                return@forEach
            }
            "END:VEVENT" -> {
                if (inEvent && !cancelled) {
                    val target = when {
                        summary?.contains("补班") == true || summary?.contains("调休上班") == true -> workdayDates
                        summary?.contains("假期") == true -> holidayDates
                        else -> null
                    }
                    if (target != null && startDate != null) target.addAll(calendarEventDates(requireNotNull(startDate), endDate))
                }
                inEvent = false
                return@forEach
            }
        }
        if (!inEvent) return@forEach

        val colonIndex = line.indexOf(':')
        if (colonIndex < 0) return@forEach
        val property = line.substring(0, colonIndex).substringBefore(';').uppercase(Locale.ROOT)
        val value = line.substring(colonIndex + 1).trim()
        when (property) {
            "DTSTART" -> startDate = value.take(8).takeIf { it.length == 8 }?.toIntOrNull()
            "DTEND" -> endDate = value.take(8).takeIf { it.length == 8 }?.toIntOrNull()
            "SUMMARY" -> summary = value
            "STATUS" -> cancelled = value.equals("CANCELLED", ignoreCase = true)
        }
    }

    return ChinaWorkCalendar(holidayDates, workdayDates)
}

/** 订阅按年份覆盖内置数据；没有发布未来年份时仍可回退普通周末。 */
internal data class ChinaWorkCalendar(
    val holidayDates: Set<Int> = emptySet(),
    val workdayDates: Set<Int> = emptySet(),
) {
    val isEmpty: Boolean get() = holidayDates.isEmpty() && workdayDates.isEmpty()

    fun withFallback(fallback: ChinaWorkCalendar): ChinaWorkCalendar {
        val years = (holidayDates + workdayDates).map { it / 10_000 }.toSet()
        return ChinaWorkCalendar(
            fallback.holidayDates.filter { it / 10_000 !in years }.toSet() + holidayDates,
            fallback.workdayDates.filter { it / 10_000 !in years }.toSet() + workdayDates,
        )
    }
}

/** 旧缓存只记录假期，离线时不能把它误当作包含补班规则的完整年份。 */
internal fun decodeCachedWorkCalendar(holidays: String?, workdays: String?, schema: Int): ChinaWorkCalendar? {
    if (schema != HOLIDAY_CALENDAR_CACHE_SCHEMA) return null
    fun dates(value: String?) = value?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet().orEmpty()
    return ChinaWorkCalendar(dates(holidays), dates(workdays))
}

private fun calendarEventDates(start: Int, end: Int?): Set<Int> {
    fun calendar(date: Int): Calendar? = runCatching {
        GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            isLenient = false
            set(date / 10_000, date / 100 % 100 - 1, date % 100)
            timeInMillis // 验证月日，拒绝自动滚动无效日期。
        }
    }.getOrNull()
    val current = calendar(start) ?: return emptySet()
    val last = end?.let(::calendar)?.timeInMillis?.takeIf { it > current.timeInMillis }
        ?: (current.timeInMillis + 24 * 60 * 60 * 1_000L)
    val dates = linkedSetOf<Int>()
    repeat(366) {
        if (current.timeInMillis >= last) return dates
        dates += current.get(Calendar.YEAR) * 10_000 + (current.get(Calendar.MONTH) + 1) * 100 + current.get(Calendar.DAY_OF_MONTH)
        current.add(Calendar.DAY_OF_MONTH, 1)
    }
    return dates
}
