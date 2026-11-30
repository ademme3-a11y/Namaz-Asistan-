package com.namazasistan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Alarm gelince asistanı saate göre doğru duruma getirir ve sonraki alarmı kurar. */
class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                PrayerScheduler.sync(context)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
