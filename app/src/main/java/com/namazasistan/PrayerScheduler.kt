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
 * Asistanın yaşam döngüsü, saate bakarak (durum tabanlı) yönetilir:
 *  - Vakitten PRE_MIN dk önce izleme servisi başlar (bildirim çubuğunda görünür),
 *  - Vakit girince "namaz vakti" bildirimi çıkar,
 *  - Süre bitince servis durur, bildirimler kalkar.
 * Her olaydan sonra bir sonraki olay için tek bir alarm kurulur.
 */
object PrayerScheduler {
    const val PRE_MIN = 5L

    private const val CHANNEL = "vakit"
    private const val NOTIF_ID = 2
    private const val REQ = 7

    data class Win(val key: String, val start: LocalDateTime, val end: LocalDateTime)

    private fun pendingIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, PrayerAlarmReceiver::class.java)
        return PendingIntent.getBroadcast(
            ctx, REQ, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun setAlarm(ctx: Context, at: LocalDateTime) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = pendingIntent(ctx)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        Prefs.sp(ctx).edit().putString(
            "next_alarm",
            "%02d:%02d (%s)".format(at.hour, at.minute, if (exact) "tam zamanlı" else "saat alarmı")
        ).apply()
        if (exact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        } else {
            // İzin gerekmez: saat alarmı olarak kurulur (tam zamanında çalışır, arka planda
            // servis başlatmaya izin verilir; durum çubuğunda küçük bir saat simgesi görünür)
            val show = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, show), pi)
        }
    }

    /** Bugün ve yarının (önbellekteki) namaz pencereleri. */
    private fun windows(ctx: Context, now: LocalDateTime): List<Win> {
        val sp = Prefs.sp(ctx)
        val dur = sp.getInt("duration", 25).toLong()
        val off = sp.getInt("offset", 0).toLong()
        val out = mutableListOf<Win>()
        for (day in 0..1) {
            val date = now.toLocalDate().plusDays(day.toLong())
            val times = PrayerTimes.cached(ctx, date) ?: continue
            for (k in PrayerTimes.KEYS) {
                if (!sp.getBoolean("p_$k", true)) continue
                val t = times[k] ?: continue
                val start = LocalDateTime.of(date, t).plusMinutes(off)
                out.add(Win(k, start, start.plusMinutes(dur)))
            }
        }
        return out
    }

    /**
     * Şu anki saate göre servisi/bildirimi doğru duruma getirir ve sonraki alarmı kurar.
     * Ağ kullanabilir; ana iş parçacığında çağırmayın.
     */
    fun sync(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val svc = Intent(ctx, CallMonitorService::class.java)

        if (!Prefs.sp(ctx).getBoolean("enabled", false)) {
            ctx.stopService(svc)
            nm.cancel(NOTIF_ID)
            ctx.getSystemService(AlarmManager::class.java).cancel(pendingIntent(ctx))
            return
        }

        var now = LocalDateTime.now()
        if (PrayerTimes.cached(ctx, now.toLocalDate()) == null) {
            Loc.update(ctx)
            PrayerTimes.fetch(ctx)
        }
        val tomorrow = now.toLocalDate().plusDays(1)
        if (now.hour >= 18 && PrayerTimes.cached(ctx, tomorrow) == null) {
            PrayerTimes.fetch(ctx, date = tomorrow)
        }

        now = LocalDateTime.now()
        val wins = windows(ctx, now)

        // 1) İzleme servisi: [vakit - PRE_MIN, bitiş) aralığında çalışır
        val monitoring = wins.any {
            !now.isBefore(it.start.minusMinutes(PRE_MIN)) && now.isBefore(it.end)
        }
        Prefs.log(
            ctx,
            "Kontrol %02d:%02d, izleme %s".format(now.hour, now.minute, if (monitoring) "açık" else "kapalı")
        )
        if (monitoring) {
            try {
                ctx.startForegroundService(svc)
            } catch (e: Exception) {
                Prefs.log(ctx, "Servis başlatılamadı: pil kısıtlamasını kaldırın")
            }
        } else {
            ctx.stopService(svc)
        }

        // 2) Vakit bildirimi
        showIfActive(ctx)

        // 3) Sonraki olay: servis başlangıcı, vakit girişi veya bitiş
        val next = wins
            .flatMap { listOf(it.start.minusMinutes(PRE_MIN), it.start, it.end) }
            .filter { it.isAfter(now) }
            .minOrNull()
        // Önümüzdeki vakit yoksa (yarının vakitleri yok) gece 00:10'da yenile
        setAlarm(ctx, (next ?: tomorrow.atTime(0, 10)).plusSeconds(1))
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
}
