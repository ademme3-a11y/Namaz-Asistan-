package com.namazasistan

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var swEnabled: Switch
    private lateinit var rbAll: RadioButton
    private lateinit var rbContacts: RadioButton
    private lateinit var rbNone: RadioButton
    private lateinit var rbSilent: RadioButton
    private lateinit var rbReject: RadioButton
    private lateinit var cbSilentWindow: CheckBox
    private lateinit var etRing: EditText
    private lateinit var etDuration: EditText
    private lateinit var etOffset: EditText
    private lateinit var etCooldown: EditText
    private lateinit var etTemplate: EditText
    private lateinit var tvInfo: TextView
    private val prayerChecks = LinkedHashMap<String, CheckBox>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(root: LinearLayout, t: String) {
        root.addView(TextView(this).apply {
            text = t
            textSize = 15f
            setPadding(0, dp(14), 0, dp(4))
        })
    }

    private fun numberField(root: LinearLayout, title: String, value: Int): EditText {
        label(root, title)
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(value.toString())
        }
        root.addView(et)
        return et
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = Prefs.sp(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        swEnabled = Switch(this).apply {
            text = "Namaz asistanı aktif"
            textSize = 18f
            isChecked = sp.getBoolean("enabled", false)
        }
        root.addView(swEnabled)

        label(root, "Kimlere SMS gönderilsin?")
        val group = RadioGroup(this)
        rbAll = RadioButton(this).apply { text = "Herkese"; id = 1001 }
        rbContacts = RadioButton(this).apply { text = "Sadece rehberde kayıtlı olanlara"; id = 1002 }
        group.addView(rbAll)
        group.addView(rbContacts)
        if (sp.getString("mode", "all") == "contacts") rbContacts.isChecked = true else rbAll.isChecked = true
        root.addView(group)

        label(root, "Hangi vakitlerde otomatik SMS atılsın?")
        for (k in PrayerTimes.KEYS) {
            val cb = CheckBox(this).apply {
                text = PrayerTimes.TR[k]
                isChecked = sp.getBoolean("p_$k", true)
            }
            prayerChecks[k] = cb
            root.addView(cb)
        }

        etDuration = numberField(root, "Namaz süresi (dakika). Vakit girdikten sonra bu kadar süre namazdayım sayılır", sp.getInt("duration", 25))
        etOffset = numberField(root, "Vakit girdikten kaç dakika sonra başlansın (0 = tam vaktinde)", sp.getInt("offset", 0))
        etRing = numberField(root, "SMS, aramanın kaçıncı saniyesinde gitsin (3. çalış ≈ 14 sn)", sp.getInt("ring", 14))
        etCooldown = numberField(root, "Aynı numaraya en sık kaç dakikada bir SMS atılsın", sp.getInt("cooldown", 30))

        label(root, "Mesaj metni ({dk} = namazın bitmesine kalan dakika)")
        etTemplate = EditText(this).apply {
            setText(sp.getString("template", Prefs.DEFAULT_TEMPLATE))
            minLines = 2
        }
        root.addView(etTemplate)

        label(root, "SMS gönderildikten sonra gelen arama ne olsun?")
        val gAfter = RadioGroup(this)
        rbNone = RadioButton(this).apply { text = "Çalmaya devam etsin"; id = 2001 }
        rbSilent = RadioButton(this).apply {
            text = "Sessize al (Rahatsız Etmeyin erişimi gerekir)"; id = 2002
        }
        rbReject = RadioButton(this).apply {
            text = "Reddet (arayan meşgul sesi veya sesli mesaj duyar)"; id = 2003
        }
        gAfter.addView(rbNone)
        gAfter.addView(rbSilent)
        gAfter.addView(rbReject)
        when (sp.getString("after", "none")) {
            "silent" -> rbSilent.isChecked = true
            "reject" -> rbReject.isChecked = true
            else -> rbNone.isChecked = true
        }
        root.addView(gAfter)

        cbSilentWindow = CheckBox(this).apply {
            text = "Namaz süresince telefonu sessize al, süre bitince sesi eski haline getir (Rahatsız Etmeyin erişimi gerekir)"
            isChecked = sp.getBoolean("silent_window", false)
        }
        root.addView(cbSilentWindow)

        root.addView(Button(this).apply {
            text = "1) İzinleri ver"
            setOnClickListener { requestAllPermissions() }
        })
        root.addView(Button(this).apply {
            text = "2) Pil kısıtlamasını kaldır (şart)"
            setOnClickListener {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        })
        if (Build.VERSION.SDK_INT >= 31) {
            root.addView(Button(this).apply {
                text = "Tam zamanlı alarm izni (isteğe bağlı, çoğu telefonda gerekmez)"
                setOnClickListener {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
            })
        }
        root.addView(Button(this).apply {
            text = "3) Kaydet ve başlat"
            setOnClickListener { save() }
        })
        root.addView(Button(this).apply {
            text = "Konum ve namaz vakitlerini yenile"
            setOnClickListener { refreshTimes() }
        })

        tvInfo = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(tvInfo)
    }

    override fun onResume() {
        super.onResume()
        refreshInfo()
    }

    private fun requestAllPermissions() {
        val list = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(list.toTypedArray(), 100)
    }

    private fun save() {
        val ed = Prefs.sp(this).edit()
        ed.putBoolean("enabled", swEnabled.isChecked)
        ed.putString("mode", if (rbContacts.isChecked) "contacts" else "all")
        ed.putInt("duration", etDuration.text.toString().toIntOrNull()?.coerceIn(1, 180) ?: 25)
        ed.putInt("offset", etOffset.text.toString().toIntOrNull()?.coerceIn(0, 120) ?: 0)
        ed.putInt("ring", etRing.text.toString().toIntOrNull()?.coerceIn(5, 60) ?: 14)
        ed.putInt("cooldown", etCooldown.text.toString().toIntOrNull()?.coerceIn(1, 720) ?: 30)
        ed.putString("template", etTemplate.text.toString().ifBlank { Prefs.DEFAULT_TEMPLATE })
        ed.putBoolean("silent_window", cbSilentWindow.isChecked)
        ed.putString("after", when {
            rbReject.isChecked -> "reject"
            rbSilent.isChecked -> "silent"
            else -> "none"
        })
        for ((k, cb) in prayerChecks) ed.putBoolean("p_$k", cb.isChecked)
        ed.apply()

        if (swEnabled.isChecked) {
            Toast.makeText(
                this,
                "Kaydedildi. Asistan her namaz vaktinden ${PrayerScheduler.PRE_MIN} dk önce kendiliğinden başlar, süre bitince kapanır",
                Toast.LENGTH_LONG
            ).show()
        } else {
            Toast.makeText(this, "Kaydedildi, asistan kapalı", Toast.LENGTH_SHORT).show()
        }
        if ((rbSilent.isChecked || cbSilentWindow.isChecked) &&
            !getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        ) {
            Toast.makeText(this, "Sessize almak için Namaz Asistanı'na Rahatsız Etmeyin erişimi verin", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        // Servis, bildirim ve alarmı yeni ayarlara göre güncelle
        Thread { PrayerScheduler.sync(this) }.start()
        refreshInfo()
    }

    private fun refreshTimes() {
        Toast.makeText(this, "Yenileniyor…", Toast.LENGTH_SHORT).show()
        Thread {
            Loc.update(this)
            PrayerTimes.fetch(this, force = true)
            PrayerScheduler.sync(this)
            runOnUiThread { refreshInfo() }
        }.start()
    }

    private fun refreshInfo() {
        val sp = Prefs.sp(this)
        val (lat, lng) = Loc.get(this)
        val times = PrayerTimes.cached(this)
        val sb = StringBuilder()
        sb.append("Konum: %.3f, %.3f\n".format(lat, lng))
        fun yn(b: Boolean) = if (b) "evet" else "HAYIR"
        fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val exact = Build.VERSION.SDK_INT < 31 ||
            getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val notifOk = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
        sb.append("\nDurum:\n")
        sb.append("  SMS izni: ${yn(granted(Manifest.permission.SEND_SMS))}\n")
        sb.append("  Arama kaydı izni: ${yn(granted(Manifest.permission.READ_CALL_LOG))}\n")
        sb.append("  Telefon durumu izni: ${yn(granted(Manifest.permission.READ_PHONE_STATE))}\n")
        sb.append("  Bildirim izni: ${yn(notifOk)}\n")
        sb.append("  Arama reddetme izni: ${yn(granted(Manifest.permission.ANSWER_PHONE_CALLS))}\n")
        sb.append("  Rahatsız Etmeyin erişimi: ${yn(getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted)}\n")
        sb.append("  Tam zamanlı alarm izni: ${if (exact) "evet" else "yok (gerekmez, saat alarmı kullanılıyor)"}\n")
        sb.append("  Pil kısıtlamasından muaf: ${yn(batteryOk)}\n")
        sb.append("  Sonraki alarm: ${sp.getString("next_alarm", "yok")}\n")
        sb.append("  İzleme servisi: ${if (sp.getBoolean("svc_up", false)) "çalışıyor" else "kapalı"}\n\n")
        if (times == null) {
            sb.append("Bugünün vakitleri henüz alınmadı (internet gerekir).\n")
        } else {
            sb.append("Bugünün vakitleri (Diyanet):\n")
            for (k in PrayerTimes.KEYS) sb.append("  ${PrayerTimes.TR[k]}: ${times[k]}\n")
        }
        val log = sp.getString("log", "")!!
        sb.append("\nSon işlemler:\n")
        sb.append(if (log.isBlank()) "  Henüz işlem yok" else log.split("\n").joinToString("\n") { "  $it" })
        tvInfo.text = sb.toString()
    }
}
