package com.namazasistan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val type = intent.getStringExtra("type")
        val pending = goAsync()
        Thread {
            try {
                if (type == "refresh" || PrayerTimes.cached(context) == null) {
                    Loc.update(context)
                    PrayerTimes.fetch(context)
                }
                PrayerScheduler.showIfActive(context)
                PrayerScheduler.scheduleNext(context)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
