package com.trovatelefono.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/** Cosa manca perché l'app funzioni sempre in background. */
data class PermissionStatus(
    val location: Boolean,
    val backgroundLocation: Boolean,
    val notifications: Boolean,
    val batteryUnrestricted: Boolean,
) {
    val allGood get() = location && backgroundLocation && notifications && batteryUnrestricted

    companion object {
        fun read(ctx: Context): PermissionStatus {
            fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            return PermissionStatus(
                location = has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION),
                backgroundLocation = Build.VERSION.SDK_INT < 29 || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                notifications = Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS),
                batteryUnrestricted = pm.isIgnoringBatteryOptimizations(ctx.packageName),
            )
        }

        @SuppressLint("BatteryLife")
        fun batteryIntent(ctx: Context) =
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

        fun appSettingsIntent(ctx: Context) =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
    }
}
