package com.trovatelefono.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.trovatelefono.backend.DeviceState
import com.trovatelefono.backend.LocationSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Raccoglie posizione e informazioni sul dispositivo, con la migliore fonte disponibile. */
class LocationReader(context: Context) {
    private val ctx = context.applicationContext
    private val fused = LocationServices.getFusedLocationProviderClient(ctx)
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private data class Fix(val lat: Double, val lon: Double, val acc: Float?, val src: LocationSource, val time: Long, val place: String? = null)

    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    fun locationEnabled() = LocationManagerCompat.isLocationEnabled(lm)

    suspend fun read(deviceId: String, name: String, highAccuracy: Boolean): DeviceState {
        val locOn = locationEnabled()
        val fix = (if (locOn && hasPermission()) deviceFix(highAccuracy) else null) ?: ipFix()
        val (bat, chg) = battery()
        return DeviceState(
            deviceId = deviceId,
            name = name,
            lat = fix?.lat,
            lon = fix?.lon,
            accuracyMeters = fix?.acc,
            source = fix?.src ?: LocationSource.NONE,
            locationTime = fix?.time,
            batteryPercent = bat,
            charging = chg,
            network = network(),
            locationEnabled = locOn,
            place = fix?.place,
            updatedAt = System.currentTimeMillis(),
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun deviceFix(highAccuracy: Boolean): Fix? {
        val req = CurrentLocationRequest.Builder()
            .setPriority(if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            .setMaxUpdateAgeMillis(30_000)
            .setDurationMillis(30_000)
            .build()
        val cts = CancellationTokenSource()
        val loc = runCatching {
            withTimeoutOrNull(35_000) { fused.getCurrentLocation(req, cts.token).await() }
        }.getOrNull()
        cts.cancel()
        if (loc != null) {
            val src = if (loc.hasAccuracy() && loc.accuracy <= 40f) LocationSource.GPS else LocationSource.NETWORK
            return Fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else null, src, loc.time)
        }
        val last = runCatching { fused.lastLocation.await() }.getOrNull() ?: return null
        return Fix(last.latitude, last.longitude, if (last.hasAccuracy()) last.accuracy else null, LocationSource.LAST_KNOWN, last.time)
    }

    /** Posizione approssimata (città) dall'indirizzo IP pubblico: funziona anche con la posizione spenta. */
    private suspend fun ipFix(): Fix? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://ipwho.is/?fields=success,latitude,longitude,city,region,country").openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            try {
                val o = JSONObject(c.inputStream.bufferedReader().readText())
                if (!o.optBoolean("success")) return@runCatching null
                val place = listOf("city", "region", "country").map { o.optString(it) }.filter { it.isNotBlank() }.joinToString(", ")
                Fix(o.getDouble("latitude"), o.getDouble("longitude"), 5000f, LocationSource.IP, System.currentTimeMillis(), place)
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    private fun battery(): Pair<Int?, Boolean> {
        val i: Intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null to false
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    private fun network(): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Rete mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Altro"
        }
    }
}
