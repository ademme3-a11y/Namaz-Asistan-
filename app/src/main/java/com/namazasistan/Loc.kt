package com.namazasistan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager

/** Play Services gerektirmeden son bilinen konumu alır ve saklar. */
object Loc {
    // Konum hiç alınamazsa kullanılacak varsayılan: İstanbul
    private const val DEF_LAT = 41.0082
    private const val DEF_LNG = 28.9784

    fun update(ctx: Context) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var best: Location? = null
        for (p in listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER
        )) {
            val l = try {
                lm.getLastKnownLocation(p)
            } catch (e: Exception) {
                null
            } ?: continue
            if (best == null || l.time > best.time) best = l
        }
        best?.let {
            Prefs.sp(ctx).edit()
                .putString("lat", it.latitude.toString())
                .putString("lng", it.longitude.toString())
                .apply()
        }
    }

    fun get(ctx: Context): Pair<Double, Double> {
        val sp = Prefs.sp(ctx)
        val lat = sp.getString("lat", null)?.toDoubleOrNull() ?: DEF_LAT
        val lng = sp.getString("lng", null)?.toDoubleOrNull() ?: DEF_LNG
        return lat to lng
    }
}
