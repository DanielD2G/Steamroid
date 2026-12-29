package com.droiddeck.launcher.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** The launcher's own sounds, computed here so none is anybody else's recording. */
internal object UiSounds {
    enum class Cue(val volume: Float) { MOVE(0.32f), CONFIRM(0.5f), BACK(0.42f), PAGE(0.36f), LAUNCH(0.7f) }

    @Volatile var enabled = true
    private const val VERSION = 1
    private var pool: SoundPool? = null
    private val loaded = HashMap<Cue, Int>()

    fun prepare(context: Context) {
        if (pool != null) return
        val app = context.applicationContext
        val next = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
        pool = next
        Thread({
            runCatching {
                val folder = File(app.cacheDir, "ui-sounds-$VERSION").apply { mkdirs() }
                for (cue in Cue.entries) {
                    val file = File(folder, "${cue.name.lowercase()}.wav")
                    if (!file.isFile) { val tmp = File(folder, "${file.name}.tmp"); tmp.writeBytes(wav(render(cue))); tmp.renameTo(file) }
                    val id = next.load(file.path, 1)
                    synchronized(loaded) { loaded[cue] = id }
                }
            }.onFailure { android.util.Log.w("UiSounds", "no launcher sounds", it) }
        }, "ui-sounds").start()
    }

    fun play(cue: Cue) {
        if (!enabled) return
        val id = synchronized(loaded) { loaded[cue] } ?: return
        pool?.play(id, cue.volume, cue.volume, 1, 0, if (cue == Cue.MOVE) 0.97f + Random.nextFloat() * 0.06f else 1f)
    }

    fun onKey(event: android.view.KeyEvent) {
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return
        when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> play(Cue.MOVE)
            android.view.KeyEvent.KEYCODE_BUTTON_A -> if (event.repeatCount == 0) play(Cue.CONFIRM)
            android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK -> if (event.repeatCount == 0) play(Cue.BACK)
            android.view.KeyEvent.KEYCODE_BUTTON_L1, android.view.KeyEvent.KEYCODE_BUTTON_R1, android.view.KeyEvent.KEYCODE_BUTTON_Y,
            android.view.KeyEvent.KEYCODE_BUTTON_START, android.view.KeyEvent.KEYCODE_MENU -> if (event.repeatCount == 0) play(Cue.PAGE)
        }
    }

    internal const val RATE = 44_100

    private class Tone(val from: Float, val to: Float, val start: Float, val length: Float, val level: Float, val fall: Float, val attack: Float = 0.002f)

    internal fun render(cue: Cue): FloatArray = when (cue) {
        Cue.MOVE -> mix(0.07f, 0.05f, Tone(1_900f, 1_250f, 0f, 0.05f, 0.55f, 90f), Tone(620f, 520f, 0f, 0.06f, 0.4f, 70f))
        Cue.CONFIRM -> mix(0.24f, 0.03f, Tone(587f, 587f, 0f, 0.16f, 0.45f, 26f), Tone(880f, 880f, 0.045f, 0.19f, 0.5f, 20f), Tone(1_760f, 1_760f, 0.045f, 0.12f, 0.12f, 34f))
        Cue.BACK -> mix(0.2f, 0.03f, Tone(740f, 700f, 0f, 0.12f, 0.45f, 30f), Tone(494f, 470f, 0.04f, 0.16f, 0.5f, 26f))
        Cue.PAGE -> mix(0.18f, 0.16f, Tone(420f, 760f, 0f, 0.16f, 0.32f, 22f, 0.02f), Tone(840f, 1_500f, 0.01f, 0.12f, 0.1f, 30f, 0.02f))
        Cue.LAUNCH -> mix(1.3f, 0.05f, Tone(110f, 146.8f, 0f, 1.25f, 0.5f, 2.6f, 0.12f), Tone(293.7f, 293.7f, 0.06f, 1.1f, 0.26f, 3.4f, 0.09f),
            Tone(440f, 440f, 0.16f, 1.05f, 0.24f, 3.6f, 0.07f), Tone(587.3f, 587.3f, 0.27f, 0.95f, 0.22f, 3.8f, 0.05f), Tone(1_174.7f, 1_174.7f, 0.27f, 0.8f, 0.05f, 5f, 0.05f))
    }

    private fun mix(seconds: Float, breath: Float, vararg tones: Tone): FloatArray {
        val out = FloatArray((seconds * RATE).toInt())
        for (tone in tones) {
            var phase = 0.0
            val n = min(out.size, ((tone.start + tone.length) * RATE).toInt())
            val first = (tone.start * RATE).toInt()
            for (i in first until n) {
                val t = (i - first) / RATE.toFloat()
                val k = t / tone.length
                phase += 2 * PI * (tone.from + (tone.to - tone.from) * k) / RATE
                out[i] += (sin(phase) * tone.level * min(1f, t / tone.attack) * exp(-tone.fall * t) * min(1f, (1f - k) * 12f)).toFloat()
            }
        }
        // A little air under the tones, low-passed so it does not hiss.
        val noise = Random(7)
        var low = 0f
        for (i in out.indices) {
            low += (noise.nextFloat() * 2 - 1 - low) * 0.12f
            val k = i / out.size.toFloat()
            out[i] = (out[i] + low * breath * sin(PI * k).toFloat() * 2f).coerceIn(-1f, 1f)
        }
        return out
    }

    internal fun wav(samples: FloatArray): ByteArray {
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) data.putShort((s * 32_000).toInt().toShort())
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(data.capacity())
        return ByteArrayOutputStream().apply { write(head.array()); write(data.array()) }.toByteArray()
    }
}
