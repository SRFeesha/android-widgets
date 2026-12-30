package design.youcancallmeben.widgetkit

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

private const val SAMPLE_RATE = 48_000
private const val MILLIS = 30

/** Long enough for a sleeping speaker to wake and play it before the track is let go. */
private const val PLAYING_MILLIS = 500L

/**
 * A light tick and a soft click for a tap on a widget. Returns at once: they have their own thread, so
 * they can never delay or fail what the tap does.
 *
 * Android 17 mutes sound from an app with no screen or foreground service, so there it only ticks.
 */
fun keyClick(context: Context) {
    val app = context.applicationContext
    runCatching {
        thread(name = "key-click") {
            tickKey(app)
            playKeyClick(app)
        }
    }
}

/**
 * A light tick, whatever the ringer is on. Android ignores touch vibrations from an app with no screen
 * open, but lets through those that stand in for a physical button. That kind is new in Android 13.
 */
internal fun tickKey(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    runCatching {
        context.getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK),
        )
    }
}

/** Plays the click on the calling thread, unless the ringer is on silent or vibrate. */
internal fun playKeyClick(context: Context) {
    // Everything, errors included: an exception left on a thread would take the send down with it.
    runCatching {
        if (context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val sound = clickSound()
        // Built from samples in memory: nothing to load, so a process the tap just started can play it.
        val track = AudioTrack.Builder()
            // An interface sound: it asks for no audio focus, so music is neither paused nor turned down.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(sound.size)
            .build()
        try {
            track.write(sound, 0, sound.size)
            track.play()
            Thread.sleep(PLAYING_MILLIS)
        } finally {
            track.release()
        }
    }
}

/** A quiet mechanical key: a tick of noise over a low knock, both gone within a few milliseconds. */
private fun clickSound(): ByteArray {
    val samples = SAMPLE_RATE * MILLIS / 1000
    val noise = Random(1)
    val sound = ByteArray(samples * 2)
    for (i in 0 until samples) {
        val seconds = i.toDouble() / SAMPLE_RATE
        // Half a millisecond to rise, and faded to nothing at the end: a hard edge would pop.
        val edge = minOf(1.0, seconds / 0.0005, (samples - 1 - i).toDouble() / (samples / 4))
        val tick = (noise.nextDouble() * 2 - 1) * exp(-seconds / 0.0012)
        val knock = sin(2 * PI * 1_800 * seconds) * exp(-seconds / 0.005)
        val value = (edge * (0.4 * tick + 0.6 * knock) * 0.3 * Short.MAX_VALUE).toInt()
        sound[2 * i] = value.toByte()
        sound[2 * i + 1] = (value shr 8).toByte()
    }
    return sound
}
