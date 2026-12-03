package com.namazasistan

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
            applyRinger(ctx, false)
            nm.cancel(NOTIF_ID)
            ctx.getSystemService(AlarmManager::class.java).cancel(pendingIntent(ctx))
            return
        }

        // Önce eldeki (önbellekteki) vakitlerle işi yap ve sonraki alarmı kur: ağ yavaş/yok olsa
        // ya da işlem erken sonlandırılsa bile alarm zinciri kopmaz.
        applyState(ctx)

        // Sonra eksik vakitleri (bugün/yarın) internetten tamamla; yeni veri geldiyse durumu yenile.
        if (prefetch(ctx)) applyState(ctx)
    }

    /** Eksik bugün/yarın vakitlerini çeker. Yeni veri geldiyse true. Ağ kullanır. */
    private fun prefetch(ctx: Context): Boolean {
        var got = false
        val today = LocalDateTime.now().toLocalDate()
        if (PrayerTimes.cached(ctx, today) == null) {
            Loc.update(ctx)
            if (PrayerTimes.fetch(ctx) != null) got = true
        }
        val tomorrow = today.plusDays(1)
        if (PrayerTimes.cached(ctx, tomorrow) == null) {
            if (PrayerTimes.fetch(ctx, date = tomorrow) != null) got = true
        }
        return got
    }

    /** Ağsız: saate bakıp ziller, servis, bildirim ve sonraki alarmı ayarlar. */
    private fun applyState(ctx: Context) {
        val svc = Intent(ctx, CallMonitorService::class.java)
        val now = LocalDateTime.now()
        val tomorrow = now.toLocalDate().plusDays(1)
        val wins = windows(ctx, now)

        // 0) Namaz penceresinde zil sessiz, bitince eski haline
        applyRinger(ctx, PrayerTimes.activeWindow(ctx, now) != null)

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
        // Önümüzdeki vakit yoksa (yarının vakitleri yok) 30 dk sonra tekrar dene, gece yarısını da geçme
        val fallback = minOf(now.plusMinutes(30), tomorrow.atTime(0, 10))
        setAlarm(ctx, (next ?: fallback).plusSeconds(1))
    }

    /**
     * "Namaz süresince sessize al" açıksa: pencere içinde zil modunu sessize alır (önceki modu saklar),
     * pencere bitince saklanan moda döner. Kullanıcı pencere içinde modu kendisi değiştirdiyse dokunmaz.
     */
    private fun applyRinger(ctx: Context, inWindow: Boolean) {
        val sp = Prefs.sp(ctx)
        val want = inWindow && sp.getBoolean("silent_window", false)
        val saved = sp.getInt("saved_ringer", -1)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val am = ctx.getSystemService(AudioManager::class.java)
        try {
            if (want) {
                if (saved == -1) {
                    if (!nm.isNotificationPolicyAccessGranted) {
                        Prefs.log(ctx, "Sessiz mod için Rahatsız Etmeyin erişimi gerekli")
                        return
                    }
                    sp.edit().putInt("saved_ringer", am.ringerMode).apply()
                    buzzOnce(ctx)   // sessize geçmeden önce tek titreşim (sessizde bastırılmasın diye önce)
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    Prefs.log(ctx, "Namaz süresince telefon sessize alındı")
                } else if (am.ringerMode != AudioManager.RINGER_MODE_SILENT && nm.isNotificationPolicyAccessGranted) {
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT   // bir şey sesi açtıysa tekrar kıs
                }
            } else if (saved != -1) {
                sp.edit().remove("saved_ringer").apply()
                if (am.ringerMode == AudioManager.RINGER_MODE_SILENT) {
                    am.ringerMode = saved
                    Prefs.log(ctx, "Namaz süresi bitti, zil sesi eski haline getirildi")
                }
            }
        } catch (e: Exception) {
            Prefs.log(ctx, "Zil modu değiştirilemedi: ${e.javaClass.simpleName}")
        }
    }

    /** Sessize geçerken kullanıcıyı haberdar etmek için tek, kısa titreşim. */
    @Suppress("DEPRECATION")
    private fun buzzOnce(ctx: Context) {
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= 31)
                ctx.getSystemService(VibratorManager::class.java).defaultVibrator
            else
                ctx.getSystemService(Vibrator::class.java)
            if (!v.hasVibrator()) return
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)   // sessiz/titreşim modundan etkilenmesin
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            v.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE), attrs)
            Thread.sleep(550)   // titreşim bitmeden zil modu değişmesin
        } catch (_: Exception) {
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
}
