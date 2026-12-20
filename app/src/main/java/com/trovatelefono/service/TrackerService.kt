package com.trovatelefono.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.trovatelefono.MainActivity
import com.trovatelefono.R
import com.trovatelefono.Store
import com.trovatelefono.backend.Backend
import com.trovatelefono.backend.Command
import com.trovatelefono.backend.CommandType
import com.trovatelefono.location.LocationReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Servizio in primo piano sempre attivo: pubblica periodicamente posizione e stato del
 * dispositivo e resta in ascolto dei comandi (squillo, aggiornamento posizione).
 */
class TrackerService : LifecycleService() {
    private lateinit var store: Store
    private lateinit var reader: LocationReader
    private lateinit var ringer: Ringer
    private var work: Job? = null
    private val refresh = Channel<Boolean>(Channel.CONFLATED)

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        reader = LocationReader(this)
        ringer = Ringer(this)
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP_RING -> { ringer.stop(); showRingNotification(null); return START_STICKY }
            ACTION_REFRESH -> refresh.trySend(true)
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive != true) work = lifecycleScope.launch { run() }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        val hasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val type = when {
            Build.VERSION.SDK_INT < 29 -> 0
            hasLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIF_ID, statusNotification("Avvio…"), type)
            true
        } catch (e: Exception) {
            // Es. avvio dallo sfondo non consentito dal sistema: riproverà il watchdog.
            Log.w(TAG, "startForeground non riuscito", e)
            false
        }
    }

    private suspend fun run() {
        val backend = Backend.get(this, store.firebase, store.group)
        if (backend == null) {
            updateStatus("Non configurato: apri l'app")
            return
        }
        try {
            backend.signIn()
        } catch (e: Exception) {
            Log.w(TAG, "Accesso a Firebase non riuscito", e)
            updateStatus("Accesso al server non riuscito, riprovo…")
            delay(60_000)
            work = lifecycleScope.launch { run() }
            return
        }
        _connected.value = true

        lifecycleScope.launch {
            backend.connected().collect { online ->
                updateStatus(if (online) "Attivo · condivide la posizione" else "In attesa della rete…")
            }
        }
        lifecycleScope.launch {
            runCatching {
                backend.commands(store.deviceId).collect { handle(it) }
            }.onFailure { Log.w(TAG, "Ascolto comandi interrotto", it) }
        }

        var highAccuracy = false
        while (true) {
            try {
                backend.publish(reader.read(store.deviceId, store.deviceName, highAccuracy))
            } catch (e: Exception) {
                Log.w(TAG, "Invio stato non riuscito", e)
            }
            highAccuracy = withTimeoutOrNull(store.intervalMinutes * 60_000L) { refresh.receive() } ?: false
        }
    }

    private fun handle(cmd: Command) {
        when (cmd.type) {
            CommandType.RING -> {
                ringer.start { showRingNotification(null) }
                showRingNotification(cmd.fromName)
                refresh.trySend(true)
            }
            CommandType.STOP_RING -> { ringer.stop(); showRingNotification(null) }
            CommandType.LOCATE -> refresh.trySend(true)
        }
    }

    private fun updateStatus(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, statusNotification(text))
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun statusNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Trova Telefono")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun showRingNotification(fromName: String?) {
        val nm = getSystemService(NotificationManager::class.java)
        if (fromName == null) {
            nm.cancel(RING_NOTIF_ID)
            return
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TrackerService::class.java).setAction(ACTION_STOP_RING), PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(
            RING_NOTIF_ID,
            NotificationCompat.Builder(this, CHANNEL_RING)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Il telefono sta squillando")
                .setContentText("Richiesto da ${fromName.ifBlank { "un tuo dispositivo" }}")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(stop)
                .addAction(0, "Ferma", stop)
                .setAutoCancel(true)
                .build(),
        )
    }

    override fun onDestroy() {
        ringer.stop()
        _connected.value = false
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TrackerService"
        private const val NOTIF_ID = 1
        private const val RING_NOTIF_ID = 2
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_RING = "ring"
        const val ACTION_STOP_RING = "com.trovatelefono.STOP_RING"
        const val ACTION_REFRESH = "com.trovatelefono.REFRESH"

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "Servizio attivo", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RING, "Squillo remoto", NotificationManager.IMPORTANCE_HIGH),
            )
        }

        /** Avvia (o riavvia) il servizio se il dispositivo è registrato. */
        fun start(ctx: Context, action: String? = null) {
            if (!Store(ctx).isRegistered) return
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, TrackerService::class.java).setAction(action))
            }.onFailure { Log.w(TAG, "Avvio del servizio non riuscito", it) }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TrackerService::class.java))
        }
    }
}
