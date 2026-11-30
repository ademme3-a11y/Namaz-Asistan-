package com.namazasistan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.sp(context).getBoolean("enabled", false)) return
        try {
            context.startForegroundService(Intent(context, CallMonitorService::class.java))
        } catch (e: Exception) {
            Prefs.log(context, "Açılışta servis başlatılamadı, uygulamayı bir kez açın")
        }
    }
}
