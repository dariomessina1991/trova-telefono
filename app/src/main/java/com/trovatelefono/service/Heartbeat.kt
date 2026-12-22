package com.trovatelefono.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.trovatelefono.EventLog
import com.trovatelefono.Store

/**
 * Sveglia periodica esatta che (ri)avvia il servizio e forza un invio dello stato.
 *
 * Perché una sveglia e non solo un timer interno: quando il telefono dorme (Doze) i timer
 * dell'app si fermano, e se il sistema chiude il servizio Android non permette di
 * riavviarlo dallo sfondo. Le sveglie esatte invece suonano anche in Doze e danno il
 * permesso di riavviare un servizio in primo piano.
 */
object Heartbeat {
    /** In Doze Android concede al massimo una sveglia ogni ~9 minuti per app. */
    private const val MIN_MINUTES = 10

    fun schedule(ctx: Context) {
        val store = Store(ctx)
        if (!store.isRegistered) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        val minutes = maxOf(store.intervalMinutes, MIN_MINUTES)
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        val pi = pendingIntent(ctx)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            }
        } catch (e: Exception) {
            EventLog.log("Sveglia periodica non impostata", e)
        }
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pendingIntent(ctx))
    }

    private fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getForegroundService(
        ctx, 10,
        Intent(ctx, TrackerService::class.java).setAction(TrackerService.ACTION_HEARTBEAT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
