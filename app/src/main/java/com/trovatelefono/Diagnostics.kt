package com.trovatelefono

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import com.trovatelefono.service.TrackerService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Rapporto diagnostico da condividere: informazioni su telefono, sistema, permessi e
 * restrizioni di batteria, motivi delle ultime chiusure dell'app e diario degli eventi.
 * Non contiene il segreto del proprietario, chiavi, PIN né la configurazione del server.
 */
object Diagnostics {
    fun report(ctx: Context): String {
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ITALY)
        val store = Store(ctx)
        fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        fun yn(b: Boolean) = if (b) "sì" else "NO"
        val pm = ctx.getSystemService(PowerManager::class.java)
        val am = ctx.getSystemService(ActivityManager::class.java)
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)

        return buildString {
            appendLine("=== Trova Telefono · rapporto diagnostico ===")
            appendLine("Generato: ${fmt.format(Date())}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
            appendLine()
            appendLine("--- Dispositivo ---")
            appendLine("Marca/modello: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Build: ${Build.DISPLAY}")
            if (Build.VERSION.SDK_INT >= 23) appendLine("Patch di sicurezza: ${Build.VERSION.SECURITY_PATCH}")
            appendLine()
            appendLine("--- Stato dell'app ---")
            appendLine("Registrato a un proprietario: ${yn(store.isRegistered)}")
            appendLine("Server configurato: ${yn(store.firebase.isComplete)}")
            appendLine("Nome dispositivo: ${store.deviceName}")
            appendLine("Id dispositivo: ${store.deviceId}")
            appendLine("Intervallo invio: ${store.intervalMinutes} min")
            appendLine("Servizio attivo in questo momento: ${yn(TrackerService.running.value)}")
            appendLine()
            appendLine("--- Permessi e restrizioni ---")
            appendLine("Posizione precisa: ${yn(has(Manifest.permission.ACCESS_FINE_LOCATION))}")
            appendLine("Posizione approssimativa: ${yn(has(Manifest.permission.ACCESS_COARSE_LOCATION))}")
            if (Build.VERSION.SDK_INT >= 29) appendLine("Posizione \"Consenti sempre\": ${yn(has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))}")
            appendLine("Localizzazione del telefono accesa: ${yn(LocationManagerCompat.isLocationEnabled(lm))}")
            appendLine("Notifiche consentite: ${yn(NotificationManagerCompat.from(ctx).areNotificationsEnabled())}")
            appendLine("Esclusa dall'ottimizzazione batteria: ${yn(pm.isIgnoringBatteryOptimizations(ctx.packageName))}")
            appendLine("Risparmio energetico attivo: ${yn(pm.isPowerSaveMode)}")
            appendLine("Telefono in Doze ora: ${yn(pm.isDeviceIdleMode)}")
            if (Build.VERSION.SDK_INT >= 28) appendLine("Attività in background limitata dall'utente: ${yn(am.isBackgroundRestricted)}")
            if (Build.VERSION.SDK_INT >= 31) {
                appendLine("Sveglie esatte consentite: ${yn(ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())}")
            }
            if (Build.VERSION.SDK_INT >= 28) {
                val bucket = ctx.getSystemService(UsageStatsManager::class.java).appStandbyBucket
                val name = when (bucket) {
                    UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "attiva"
                    UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "uso frequente"
                    UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "uso regolare"
                    UsageStatsManager.STANDBY_BUCKET_RARE -> "uso raro"
                    45 -> "limitata (restricted)"
                    else -> "sconosciuta"
                }
                appendLine("Categoria di standby: $name ($bucket)")
            }
            appendLine()
            if (Build.VERSION.SDK_INT >= 30) {
                appendLine("--- Ultime chiusure dell'app (dal sistema) ---")
                val exits = runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10) }.getOrDefault(emptyList())
                if (exits.isEmpty()) appendLine("nessuna registrata")
                exits.forEach { e ->
                    appendLine("${fmt.format(Date(e.timestamp))}  ${reason(e.reason)}  importanza=${e.importance}  ${e.description ?: ""}")
                }
                appendLine()
            }
            appendLine("--- Diario degli eventi ---")
            append(EventLog.read().ifBlank { "(vuoto)\n" })
        }
    }

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_ANR -> "ANR (app bloccata)"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH nativo"
        ApplicationExitInfo.REASON_EXIT_SELF -> "chiusa da sé"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "memoria insufficiente"
        ApplicationExitInfo.REASON_SIGNALED -> "terminata dal sistema (signal)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "chiusa dall'utente/forza arresto"
        ApplicationExitInfo.REASON_USER_STOPPED -> "arrestata dall'utente"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "troppe risorse"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permessi cambiati"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dipendenza terminata"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "avvio fallito"
        ApplicationExitInfo.REASON_OTHER -> "altro (spesso: chiusa dal gestore batteria del produttore)"
        else -> "motivo $r"
    }

    /** Scrive il rapporto in un file e apre il menu di condivisione. */
    fun share(ctx: Context) {
        val dir = File(ctx.cacheDir, "rapporti").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ITALY).format(Date())
        val file = File(dir, "trovatelefono-${Build.MODEL.replace(Regex("[^A-Za-z0-9]"), "")}-$stamp.txt")
        file.writeText(report(ctx))
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Diagnostica Trova Telefono – ${Build.MANUFACTURER} ${Build.MODEL}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Condividi diagnostica").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
