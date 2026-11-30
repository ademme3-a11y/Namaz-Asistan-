package com.namazasistan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import java.time.LocalDateTime

/**
 * Gelen aramayı izler. Arama belirlenen süre (varsayılan ~14 sn, yani yaklaşık
 * 3. çalış) boyunca cevaplanmazsa ve namaz penceresindeyse arayana SMS atar.
 */
class CallMonitorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var lastNumber: String? = null
    private var savedRinger: Int? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            val num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            when (i.getStringExtra(TelephonyManager.EXTRA_STATE)) {
                TelephonyManager.EXTRA_STATE_RINGING -> {
                    // Numara bazen ikinci yayında gelir; son bilineni sakla
                    if (!num.isNullOrBlank()) lastNumber = num
                    if (pending == null) {
                        Prefs.log(c, "Arama algılandı: ${num ?: "numara henüz yok"}")
                        schedule()
                    }
                }
                TelephonyManager.EXTRA_STATE_OFFHOOK -> cancel()   // cevaplandı
                TelephonyManager.EXTRA_STATE_IDLE -> {             // kapandı / reddedildi
                    cancel()
                    lastNumber = null
                    restoreRinger()
                }
            }
        }
    }

    private fun schedule() {
        val ringSec = Prefs.sp(this).getInt("ring", 14)
        val r = Runnable {
            pending = null
            val number = lastNumber
            Thread { handleMissed(number) }.start()
        }
        pending = r
        handler.postDelayed(r, ringSec * 1000L)
    }

    private fun cancel() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }

    private fun handleMissed(number: String?) {
        val ctx = this
        val sp = Prefs.sp(ctx)
        if (!sp.getBoolean("enabled", false)) return

        // Vakitler önbellekte yoksa şimdi çek
        if (PrayerTimes.cached(ctx) == null) {
            Loc.update(ctx)
            PrayerTimes.fetch(ctx)
        }
        val now = LocalDateTime.now()
        val w = PrayerTimes.activeWindow(ctx, now)
        if (w == null) {
            Prefs.log(
                ctx,
                if (PrayerTimes.cached(ctx) == null) "Namaz vakitleri yok, SMS atılamadı"
                else "Namaz penceresinde değil, SMS atılmadı"
            )
            return
        }
        val (prayer, end) = w

        if (number.isNullOrBlank()) {
            Prefs.log(ctx, "Numara alınamadı (Arama kaydı izni verildi mi?)")
            return
        }
        if (sp.getString("mode", "all") == "contacts" && !isContact(number)) {
            Prefs.log(ctx, "$number rehberde yok, SMS atılmadı")
            return
        }

        // Aynı numaraya tekrar tekrar SMS atma
        val key = "last_" + number.filter { it.isDigit() }.takeLast(10)
        val cooldownMs = sp.getInt("cooldown", 30) * 60_000L
        val nowMs = System.currentTimeMillis()
        if (nowMs - sp.getLong(key, 0L) < cooldownMs) {
            Prefs.log(ctx, "$number'a kısa süre önce SMS atıldı, SMS atlandı")
            applyAction()   // SMS atlansa da arama için seçilen işlem yapılır
            return
        }

        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Prefs.log(ctx, "SMS izni yok")
            applyAction()
            return
        }

        val template = sp.getString("template", Prefs.DEFAULT_TEMPLATE)
            ?.takeIf { it.isNotBlank() } ?: Prefs.DEFAULT_TEMPLATE
        val text = template.replace("{dk}", PrayerTimes.minutesLeft(now, end).toString())

        try {
            val sms = if (Build.VERSION.SDK_INT >= 31)
                getSystemService(SmsManager::class.java)
            else
                @Suppress("DEPRECATION") SmsManager.getDefault()
            val parts = sms.divideMessage(text)
            sms.sendMultipartTextMessage(number, null, parts, null, null)
            sp.edit().putLong(key, nowMs).apply()
            Prefs.log(ctx, "${PrayerTimes.TR[prayer]} namazı: $number'a SMS gönderildi")
        } catch (e: Exception) {
            Prefs.log(ctx, "SMS gönderilemedi: ${e.javaClass.simpleName}")
        }
        applyAction()
    }

    /** SMS'ten sonra gelen aramaya ayarlardaki işlemi uygular: dokunma / sessize al / reddet. */
    private fun applyAction() {
        when (Prefs.sp(this).getString("after", "none")) {
            "reject" -> {
                if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    Prefs.log(this, "Reddetmek için 'Telefon aramalarını yanıtla' izni gerekli")
                    return
                }
                try {
                    val ok = getSystemService(TelecomManager::class.java).endCall()
                    Prefs.log(this, if (ok) "Arama reddedildi (meşgul)" else "Arama reddedilemedi")
                } catch (e: Exception) {
                    Prefs.log(this, "Arama reddedilemedi: ${e.javaClass.simpleName}")
                }
            }
            "silent" -> {
                val nm = getSystemService(NotificationManager::class.java)
                if (!nm.isNotificationPolicyAccessGranted) {
                    Prefs.log(this, "Sessize almak için Rahatsız Etmeyin erişimi gerekli")
                    return
                }
                try {
                    val am = getSystemService(AudioManager::class.java)
                    if (savedRinger == null) savedRinger = am.ringerMode
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    Prefs.log(this, "Arama sessize alındı")
                } catch (e: Exception) {
                    Prefs.log(this, "Sessize alınamadı: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** Sessize alınan zil modunu arama bitince eski haline getirir. */
    private fun restoreRinger() {
        val prev = savedRinger ?: return
        savedRinger = null
        try {
            getSystemService(AudioManager::class.java).ringerMode = prev
        } catch (_: Exception) {
        }
    }

    private fun isContact(number: String): Boolean {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return false
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)
        )
        return try {
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.count > 0 } ?: false
        } catch (e: Exception) {
            false
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("izleme", "Arama izleme", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "izleme")
            .setContentTitle("Namaz Asistanı çalışıyor")
            .setContentText("Namaz vakti süresince cevapsız aramalara SMS gönderilecek")
            .setSmallIcon(R.drawable.ic_stat_dome)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }

        Prefs.sp(this).edit().putBoolean("svc_up", true).apply()
        Prefs.log(this, "İzleme servisi başladı")

        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }

        refreshTimesPeriodically()
    }

    /** Konum + vakitleri açılışta ve her 3 saatte bir tazele (gün değişimini de yakalar). */
    private fun refreshTimesPeriodically() {
        Thread {
            Loc.update(this)
            PrayerTimes.fetch(this)
            // Akşam saatlerinde yarının vakitlerini de al (yatsıdan sonraki alarm için)
            if (LocalDateTime.now().hour >= 18) {
                PrayerTimes.fetch(this, date = java.time.LocalDate.now().plusDays(1))
            }
        }.start()
        handler.postDelayed({ refreshTimesPeriodically() }, 3 * 60 * 60 * 1000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        Prefs.sp(this).edit().putBoolean("svc_up", false).apply()
        Prefs.log(this, "İzleme servisi durdu")
        restoreRinger()
        try {
            unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
