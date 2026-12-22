package com.trovatelefono.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.trovatelefono.EventLog

/** Fa suonare il telefono a tutto volume (canale sveglia), anche se è in silenzioso. */
class Ringer(context: Context) {
    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var fallback: Ringtone? = null
    private var savedVolume: Int? = null
    @Volatile private var ringing = false

    val isRinging get() = ringing

    /** Restituisce false se non è riuscito a far partire né il suono né la vibrazione. */
    @Synchronized
    fun start(durationMs: Long = 60_000, onStopped: () -> Unit = {}): Boolean {
        stop()
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(ctx, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { EventLog.log("Suoneria non riproducibile, uso quella di sistema", it) }.getOrNull()
        if (player == null) {
            // Ripiego: suoneria di sistema tramite Ringtone.
            fallback = runCatching {
                RingtoneManager.getRingtone(ctx, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    if (Build.VERSION.SDK_INT >= 28) isLooping = true
                    play()
                }
            }.onFailure { EventLog.log("Anche la suoneria di sistema non parte", it) }.getOrNull()
        }
        val vibrating = runCatching {
            vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0))
        }.isSuccess
        ringing = true
        handler.postDelayed({ stop(); onStopped() }, durationMs)
        return player != null || fallback != null || vibrating
    }

    @Synchronized
    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player?.runCatching { stop(); release() }
        player = null
        fallback?.runCatching { stop() }
        fallback = null
        runCatching { vibrator().cancel() }
        ringing = false
        savedVolume?.let { runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) } }
        savedVolume = null
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
}
