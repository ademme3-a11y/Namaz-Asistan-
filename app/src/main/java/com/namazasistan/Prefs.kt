package com.namazasistan

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDateTime

object Prefs {
    const val DEFAULT_TEMPLATE = "Şu an namazdayım, yaklaşık {dk} dakika sonra arayınız."

    fun sp(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("namaz", Context.MODE_PRIVATE)

    /** Ana ekranda gösterilen son 14 işlem kaydı. */
    fun log(ctx: Context, msg: String) {
        val now = LocalDateTime.now()
        val line = "%02d:%02d  %s".format(now.hour, now.minute, msg)
        val sp = sp(ctx)
        val old = sp.getString("log", "")!!.split("\n").filter { it.isNotBlank() }
        val all = (listOf(line) + old).take(14)
        sp.edit().putString("log", all.joinToString("\n")).apply()
    }
}
