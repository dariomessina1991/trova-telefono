package com.trovatelefono.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trovatelefono.EventLog
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Riavvia il servizio all'accensione del telefono e dopo un aggiornamento dell'app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                EventLog.init(context)
                EventLog.log(if (intent.action == Intent.ACTION_BOOT_COMPLETED) "Telefono acceso" else "App aggiornata")
                TrackerService.start(context)
                Watchdog.schedule(context)
            }
        }
    }
}

/** Controllo periodico (ogni 15 minuti): se il sistema ha chiuso il servizio, lo riavvia. */
class Watchdog(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!TrackerService.running.value) {
            EventLog.init(applicationContext)
            EventLog.log("Controllo periodico: servizio fermo, lo riavvio")
        }
        TrackerService.start(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "watchdog",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<Watchdog>(15, TimeUnit.MINUTES).build(),
            )
        }
    }
}
