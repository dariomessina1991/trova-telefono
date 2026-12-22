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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.trovatelefono.BuildConfig
import com.trovatelefono.EventLog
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
        EventLog.init(this)
        store = Store(this)
        reader = LocationReader(this)
        ringer = Ringer(this)
        createChannels(this)
        EventLog.log("Servizio creato (versione ${BuildConfig.VERSION_NAME})")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // startForeground va chiamato a ogni avvio, anche per le azioni brevi: altrimenti,
        // se il servizio era stato chiuso, Android lo considera un errore e chiude l'app.
        if (!goForeground(intent?.action)) {
            stopSelf()
            return START_NOT_STICKY
        }
        Heartbeat.schedule(this)
        when (intent?.action) {
            ACTION_STOP_RING -> { ringer.stop(); showRingNotification(null); refresh.trySend(false) }
            ACTION_REFRESH, ACTION_HEARTBEAT -> refresh.trySend(false)
        }
        if (work?.isActive != true) {
            if (intent == null) EventLog.log("Servizio riavviato dal sistema")
            work = lifecycleScope.launch { run() }
        }
        return START_STICKY
    }

    private fun goForeground(action: String?): Boolean {
        val hasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        // Tipi da provare in ordine: "location" può essere rifiutato quando si parte dallo
        // sfondo senza il permesso "Consenti sempre"; in quel caso si ripiega su "specialUse".
        val types = buildList {
            if (Build.VERSION.SDK_INT < 29) add(0)
            else {
                if (hasLocation) add(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                if (Build.VERSION.SDK_INT >= 34) add(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else add(0)
            }
        }
        var last: Exception? = null
        for (type in types) {
            try {
                ServiceCompat.startForeground(this, NOTIF_ID, statusNotification(currentStatus), type)
                getSystemService(NotificationManager::class.java).cancel(DEAD_NOTIF_ID)
                return true
            } catch (e: Exception) {
                last = e
            }
        }
        EventLog.log("Impossibile avviare il servizio in primo piano (azione: ${action ?: "riavvio"})", last)
        showDeadNotification(this)
        return false
    }

    private suspend fun run() {
        val backend = Backend.get(this, store.firebase, store.group)
        if (backend == null) {
            updateStatus("Non configurato: apri l'app")
            return
        }
        while (true) {
            try {
                backend.signIn()
                break
            } catch (e: Exception) {
                EventLog.log("Accesso al server non riuscito, riprovo fra un minuto", e)
                updateStatus("Accesso al server non riuscito, riprovo…")
                delay(60_000)
            }
        }
        _running.value = true

        lifecycleScope.launch {
            var wasOnline: Boolean? = null
            backend.connected().collect { online ->
                if (online != wasOnline) EventLog.log(if (online) "Collegato al server" else "Scollegato dal server")
                wasOnline = online
                updateStatus(if (online) "Attivo · condivide la posizione" else "In attesa della rete…")
            }
        }
        // L'ascolto dei comandi si riattiva sempre: se il database lo interrompe (errore,
        // permessi, token scaduto) prima restava spento fino al riavvio del servizio.
        lifecycleScope.launch {
            while (true) {
                try {
                    EventLog.log("In ascolto dei comandi")
                    backend.commands(store.deviceId).collect { handle(it) }
                    EventLog.log("Ascolto dei comandi terminato")
                } catch (e: Exception) {
                    EventLog.log("Ascolto dei comandi interrotto", e)
                }
                delay(10_000)
                runCatching { backend.signIn() }
            }
        }

        var highAccuracy = false
        while (true) {
            withWakeLock {
                try {
                    val state = reader.read(store.deviceId, store.deviceName, highAccuracy)
                        .copy(ringing = ringer.isRinging, appVersion = BuildConfig.VERSION_NAME)
                    backend.publish(state)
                } catch (e: Exception) {
                    EventLog.log("Invio dello stato non riuscito", e)
                }
            }
            highAccuracy = withTimeoutOrNull(store.intervalMinutes * 60_000L) { refresh.receive() } ?: false
        }
    }

    private suspend fun withWakeLock(block: suspend () -> Unit) {
        val wl = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "trovatelefono:publish")
        wl.acquire(90_000)
        try { block() } finally { if (wl.isHeld) wl.release() }
    }

    private fun handle(cmd: Command) {
        EventLog.log("Comando ricevuto: ${cmd.type} da ${cmd.fromName}")
        when (cmd.type) {
            CommandType.RING -> {
                val ok = ringer.start { showRingNotification(null); refresh.trySend(false) }
                if (!ok) EventLog.log("Lo squillo non è partito")
                showRingNotification(cmd.fromName)
                refresh.trySend(true)
            }
            CommandType.STOP_RING -> { ringer.stop(); showRingNotification(null); refresh.trySend(false) }
            CommandType.LOCATE -> refresh.trySend(true)
        }
    }

    private var currentStatus = "Avvio…"

    private fun updateStatus(text: String) {
        currentStatus = text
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
        EventLog.log("Servizio fermato")
        ringer.stop()
        _running.value = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val RING_NOTIF_ID = 2
        private const val DEAD_NOTIF_ID = 3
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_RING = "ring"
        private const val CHANNEL_ALERT = "alert"
        const val ACTION_STOP_RING = "com.trovatelefono.STOP_RING"
        const val ACTION_REFRESH = "com.trovatelefono.REFRESH"
        const val ACTION_HEARTBEAT = "com.trovatelefono.HEARTBEAT"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "Servizio attivo", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RING, "Squillo remoto", NotificationManager.IMPORTANCE_HIGH),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERT, "Servizio fermo", NotificationManager.IMPORTANCE_HIGH),
            )
        }

        /** Avvisa che il servizio è fermo e va riaperta l'app (Android non permette di farlo da soli). */
        private fun showDeadNotification(ctx: Context) {
            val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            ctx.getSystemService(NotificationManager::class.java).notify(
                DEAD_NOTIF_ID,
                NotificationCompat.Builder(ctx, CHANNEL_ALERT)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Trova Telefono è fermo")
                    .setContentText("Tocca per riattivarlo. Per evitarlo togli le limitazioni della batteria.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }

        /** Avvia (o riavvia) il servizio se il dispositivo è registrato. */
        fun start(ctx: Context, action: String? = null) {
            if (!Store(ctx).isRegistered) return
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, TrackerService::class.java).setAction(action))
            } catch (e: Exception) {
                // Tipicamente: avvio dallo sfondo vietato da Android 12+.
                EventLog.init(ctx)
                EventLog.log("Avvio del servizio rifiutato dal sistema", e)
                showDeadNotification(ctx)
            }
        }

        fun stop(ctx: Context) {
            Heartbeat.cancel(ctx)
            ctx.stopService(Intent(ctx, TrackerService::class.java))
        }
    }
}
