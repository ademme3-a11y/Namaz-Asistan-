package com.namazasistan

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Namaz vakti girince bildirim gösterir, süre bitince kendiliğinden kaldırır
 * (Notification.setTimeoutAfter) ve bir sonraki vakit için alarm kurar.
 */
object PrayerScheduler {
    private const val CHANNEL = "vakit"
    private const val NOTIF_ID = 2
    private const val REQ = 7

    private fun pendingIntent(ctx: Context, type: String): PendingIntent {
        val i = Intent(ctx, PrayerAlarmReceiver::class.java).putExtra("type", type)
        return PendingIntent.getBroadcast(
            ctx, REQ, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun setAlarm(ctx: Context, at: LocalDateTime, type: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = pendingIntent(ctx, type)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        } else {
            // Tam zamanlı alarm izni yoksa birkaç dakika sapabilen alarm
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        }
    }

    /** Bir sonraki vaktin başlangıcına alarm kurar; vakit yoksa gece yarısından sonra yenileme alarmı. */
    fun scheduleNext(ctx: Context) {
        val sp = Prefs.sp(ctx)
        if (!sp.getBoolean("enabled", false)) {
            cancelAll(ctx)
            return
        }
        val off = sp.getInt("offset", 0).toLong()
        val now = LocalDateTime.now()
        var next: LocalDateTime? = null
        for (day in 0..1) {
            val date = now.toLocalDate().plusDays(day.toLong())
            val times = PrayerTimes.cached(ctx, date) ?: continue
            for (k in PrayerTimes.KEYS) {
                if (!sp.getBoolean("p_$k", true)) continue
                val t = times[k] ?: continue
                val start = LocalDateTime.of(date, t).plusMinutes(off)
                if (start.isAfter(now) && (next == null || start.isBefore(next))) next = start
            }
            if (next != null) break
        }
        if (next != null) {
            setAlarm(ctx, next, "start")
        } else {
            // Yarının vakitleri henüz yok: gece 00:10'da vakitleri yenile ve tekrar kur
            val refreshAt = now.toLocalDate().plusDays(1).atTime(0, 10)
            setAlarm(ctx, refreshAt, "refresh")
        }
    }

    /** Şu an namaz penceresindeyse bildirimi bitişe kadar gösterir, değilse kaldırır. */
    fun showIfActive(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!Prefs.sp(ctx).getBoolean("enabled", false)) {
            nm.cancel(NOTIF_ID)
            return
        }
        val now = LocalDateTime.now()
        val w = PrayerTimes.activeWindow(ctx, now)
        if (w == null) {
            nm.cancel(NOTIF_ID)
            return
        }
        val (key, end) = w
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Namaz vakti", NotificationManager.IMPORTANCE_LOW)
        )
        val left = Duration.between(now, end).toMillis().coerceAtLeast(1000L)
        val title = "${PrayerTimes.TR[key]} namazı vakti girdi"
        val text = "%02d:%02d'e kadar namaz vaktindeyim".format(end.hour, end.minute)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_dome)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_STATUS)
            .setTimeoutAfter(left) // süre bitince sistem bildirimi kendisi kaldırır
            .build()
        nm.notify(NOTIF_ID, n)
    }

    fun cancelAll(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pendingIntent(ctx, "start"))
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }
}
