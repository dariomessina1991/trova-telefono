package com.trovatelefono

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diario degli eventi importanti (avvii del servizio, comandi ricevuti, errori), salvato in
 * un file e consultabile dalle impostazioni: serve a capire cosa è successo su un telefono
 * senza collegarlo a un computer.
 */
object EventLog {
    private const val MAX_LINES = 400
    private var file: File? = null
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.ITALY)

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "diario.txt")
    }

    @Synchronized
    fun log(message: String, error: Throwable? = null) {
        Log.i("TrovaTelefono", message, error)
        val f = file ?: return
        val line = "${fmt.format(Date())}  $message" + (error?.let { " — ${it.javaClass.simpleName}: ${it.message}" } ?: "")
        runCatching {
            f.appendText(line.replace('\n', ' ') + "\n")
            if (f.length() > 64_000) f.writeText(f.readLines().takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
        }
    }

    @Synchronized
    fun read(): String = runCatching { file?.readText() }.getOrNull().orEmpty()

    @Synchronized
    fun clear() {
        runCatching { file?.writeText("") }
    }
}
