package com.namazasistan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.sp(context).getBoolean("enabled", false)) return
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
