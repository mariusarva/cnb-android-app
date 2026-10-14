package top.maimaioo.cnbapp.android.repository

import android.content.Context
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val HOLIDAY_CALENDAR_CACHE_TTL_MILLIS = 7L * 24 * 60 * 60 * 1_000

internal class ChinaHolidayCalendarRepository(
    context: Context,
    private val client: OkHttpClient = createClient(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun loadHolidayDates(): Set<Int>? = withContext(Dispatchers.IO) {
        val now = nowMillis()
        val year = Calendar.getInstance(TimeZone.getDefault()).get(Calendar.YEAR)
        val cachedDates = preferences.getString(KEY_DATES, null)
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() }
            ?.toSet()
            .orEmpty()
        val refreshedAt = preferences.getLong(KEY_REFRESHED_AT, 0L)
        val cacheIsFresh = holidayCalendarCacheIsFresh(
            refreshedAtMillis = refreshedAt,
            nowMillis = now,
            refreshedYear = preferences.getInt(KEY_REFRESHED_YEAR, 0),
            currentYear = year,
        )

        if (cachedDates.isNotEmpty() && cacheIsFresh) return@withContext cachedDates

        val updatedDates = try {
            fetchHolidayDates()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (updatedDates.isNullOrEmpty()) {
            return@withContext cachedDates.takeIf { it.isNotEmpty() }
        }

        preferences.edit()
            .putString(KEY_DATES, updatedDates.sorted().joinToString(","))
            .putLong(KEY_REFRESHED_AT, now)
            .putInt(KEY_REFRESHED_YEAR, year)
            .apply()
        updatedDates
    }

    private fun fetchHolidayDates(): Set<Int> {
        val request = Request.Builder()
            .url(CALENDAR_URL)
            .header("Accept", "text/calendar")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Holiday calendar request failed: ${response.code}")
            val body = response.body?.string() ?: throw IOException("Holiday calendar response was empty")
            parseChinaHolidayCalendar(body).takeIf { it.isNotEmpty() }
                ?: throw IOException("Holiday calendar contained no holiday events")
        }
    }

    companion object {
        private const val PREFS_NAME = "china_holiday_calendar"
        private const val KEY_DATES = "holiday_dates"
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

internal fun parseChinaHolidayCalendar(ics: String): Set<Int> {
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
    var inEvent = false
    var startDate: Int? = null
    var summary: String? = null
    var cancelled = false

    unfoldedLines.forEach { line ->
        when (line.uppercase(Locale.ROOT)) {
            "BEGIN:VEVENT" -> {
                inEvent = true
                startDate = null
                summary = null
                cancelled = false
                return@forEach
            }
            "END:VEVENT" -> {
                if (!cancelled && summary?.contains("假期") == true) {
                    startDate?.let(holidayDates::add)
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
            "SUMMARY" -> summary = value
            "STATUS" -> cancelled = value.equals("CANCELLED", ignoreCase = true)
        }
    }

    return holidayDates
}
