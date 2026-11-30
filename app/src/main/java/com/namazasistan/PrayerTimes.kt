package com.namazasistan

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/**
 * Namaz vakitleri: Aladhan API, method=13 (Diyanet İşleri Başkanlığı).
 * Günlük olarak önbelleğe alınır; arama anında internet gerekmez.
 */
object PrayerTimes {
    val KEYS = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")
    val TR = mapOf(
        "Fajr" to "Sabah",
        "Dhuhr" to "Öğle",
        "Asr" to "İkindi",
        "Maghrib" to "Akşam",
        "Isha" to "Yatsı"
    )

    fun cached(ctx: Context, date: LocalDate = LocalDate.now()): Map<String, LocalTime>? {
        val s = Prefs.sp(ctx).getString("times_$date", null) ?: return null
        return try {
            s.split(",").associate {
                val (k, v) = it.split("=")
                k to LocalTime.parse(v)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Ağ işlemi yapar; ana iş parçacığında çağırmayın. */
    fun fetch(
        ctx: Context,
        force: Boolean = false,
        date: LocalDate = LocalDate.now()
    ): Map<String, LocalTime>? {
        if (!force) cached(ctx, date)?.let { return it }
        val (lat, lng) = Loc.get(ctx)
        val d = date
        val day = String.format(Locale.US, "%02d-%02d-%d", d.dayOfMonth, d.monthValue, d.year)
        val url = URL("https://api.aladhan.com/v1/timings/$day?latitude=$lat&longitude=$lng&method=13")
        return try {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val timings = JSONObject(body).getJSONObject("data").getJSONObject("timings")
            val map = KEYS.associateWith { LocalTime.parse(timings.getString(it).take(5)) }
            val sp = Prefs.sp(ctx)
            val ed = sp.edit()
            // Geçmiş günlerin önbelleğini temizle (bugün ve yarın kalır)
            val todayKey = "times_${LocalDate.now()}"
            sp.all.keys.filter { it.startsWith("times_") && it < todayKey }.forEach { ed.remove(it) }
            ed.putString("times_$d", map.entries.joinToString(",") { "${it.key}=${it.value}" })
            ed.apply()
            map
        } catch (e: Exception) {
            Prefs.log(ctx, "Namaz vakitleri alınamadı: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Şu an bir namaz penceresindeyse (vakit adı, bitiş zamanı) döner. */
    fun activeWindow(
        ctx: Context,
        now: LocalDateTime = LocalDateTime.now()
    ): Pair<String, LocalDateTime>? {
        val times = cached(ctx, now.toLocalDate()) ?: return null
        val sp = Prefs.sp(ctx)
        val dur = sp.getInt("duration", 25).toLong()
        val off = sp.getInt("offset", 0).toLong()
        for (k in KEYS) {
            if (!sp.getBoolean("p_$k", true)) continue
            val t = times[k] ?: continue
            val start = LocalDateTime.of(now.toLocalDate(), t).plusMinutes(off)
            val end = start.plusMinutes(dur)
            if (!now.isBefore(start) && now.isBefore(end)) return k to end
        }
        return null
    }

    fun minutesLeft(now: LocalDateTime, end: LocalDateTime): Int {
        val secs = Duration.between(now, end).seconds
        return ((secs + 59) / 60).toInt().coerceAtLeast(1)
    }
}
