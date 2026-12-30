package design.youcancallmeben.widgetkit

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.VibrationAttributes
import android.os.Vibrator
import android.os.VibratorManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class KeyClickTest {
    private class Heard(val usage: Int, val pcm: ByteArray, val format: AudioFormat)

    private val context: Context = RuntimeEnvironment.getApplication()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val heard = LinkedBlockingQueue<Heard>()
    private val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track: AudioTrack, data, format ->
        heard += Heard(track.audioAttributes.usage, data.copyOf(), format)
    }

    private val vibrator: Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    @Before fun listen() = ShadowAudioTrack.addAudioDataListener(listener)

    @After fun stop() = ShadowAudioTrack.removeAudioDataListener(listener)

    @Test fun aClickIsShortSoftAndAnInterfaceSound() {
        keyClick(context)

        val click = checkNotNull(heard.poll(5, TimeUnit.SECONDS)) { "no click" }
        // Not media: it must not interrupt or duck music.
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, click.usage)
        assertEquals(AudioFormat.ENCODING_PCM_16BIT, click.format.encoding)
        val samples = click.pcm.size / 2
        assertTrue("$samples samples", samples * 1000 / click.format.sampleRate in 1..59)
        val peak = (0 until samples).maxOf {
            abs(((click.pcm[2 * it + 1].toInt() shl 8) or (click.pcm[2 * it].toInt() and 0xff)).toShort().toInt())
        }
        assertTrue("peak $peak", peak in 2_000..16_000)
    }

    @Test fun silentAndVibrateStaySilent() {
        for (mode in listOf(AudioManager.RINGER_MODE_SILENT, AudioManager.RINGER_MODE_VIBRATE)) {
            audio.ringerMode = mode
            playKeyClick(context)
        }
        assertTrue(heard.isEmpty())
    }

    /** The kind of the last vibration, or null when there was none. */
    private fun ticked() = (shadowOf(vibrator).vibrationAttributesFromLastVibration as VibrationAttributes?)?.usage

    @Test fun aPressTicksAsAButtonAlsoOnVibrate() {
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        assertNull(ticked())
        keyClick(context)
        val deadline = System.nanoTime() + 5_000_000_000
        while (ticked() == null && System.nanoTime() < deadline) Thread.sleep(5)
        // Android ignores a touch vibration from an app with no screen open.
        assertEquals(VibrationAttributes.USAGE_HARDWARE_FEEDBACK, ticked())
    }

    @Test @Config(sdk = [32]) fun androidBefore13DoesNotTick() {
        tickKey(context)
        assertFalse(shadowOf(vibrator).isVibrating)
    }

    @Test fun anAudioFailureIsSwallowed() {
        ShadowAudioTrack.enableIllegalStateOnPlay(true)
        try {
            playKeyClick(context)
        } finally {
            ShadowAudioTrack.enableIllegalStateOnPlay(false)
        }
    }
}
