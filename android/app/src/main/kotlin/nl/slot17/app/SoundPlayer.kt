package nl.slot17.app

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.log10
import nl.slot17.core.BeepStyle
import nl.slot17.core.SoundKind
import nl.slot17.core.SoundSynth

/**
 * Plays the app's sounds. The Android side of ios/Slot17/Services/AudioAlerts.swift.
 *
 * Every sound goes out as navigation guidance on the media stream: it follows the phone's audio to
 * the car (Bluetooth or Android Auto) and uses the media volume, like a navigation app's voice.
 * "Over music" asks for no audio focus, "Lower music" and "Voice prompt" ask for a short ducking focus.
 */
class SoundPlayer(context: Context, private val log: (String) -> Unit) {
    class Sound(val samples: FloatArray, val rate: Int)

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
    private val main = Handler(Looper.getMainLooper())
    private val sounds = EnumMap<SoundKind, Sound>(SoundKind::class.java)

    var volume = 1f
    var style = BeepStyle.MIX
    var armed = false
        private set
    var soundsPlayed = 0
        private set
    var lastPeakDB: Double? = null
        private set

    /**
     * What became of a sound that [play] accepted. [played] only once the phone really took sound from the track,
     * and [output] is where that track went. [test]: asked for with a test button, so it says nothing about an alert.
     */
    class Result(val kind: SoundKind, val test: Boolean, val played: Boolean, val peakDB: Double, val output: String, val why: String,
                 /** Called off before it began, by Mute. */
                 val cancelled: Boolean = false,
                 /** What [play] was given: whose sound it was. */
                 val token: Int = 0)
    var onResult: (Result) -> Unit = {}
    /** The sound with this token has begun. */
    var onStarted: (Int) -> Unit = {}

    /** Accepted and not begun yet; a test is not among them. */
    private val waiting = mutableListOf<(String) -> Unit>()

    /** Mute: an alert that waits for the music to go down does not sound after all. */
    fun cancelWaiting(why: String) {
        val all = waiting.toList()
        waiting.clear()
        for (cancel in all) cancel(why)
        if (all.isNotEmpty()) log("sounds called off before they began: ${all.size}, $why")
    }

    /** Begun and not over yet; a test is not among them. */
    private val playing = mutableListOf<() -> Unit>()

    /** The demo is left or nobody sees it any more: its clip ends too. Nothing is reported. */
    fun stopPlaying() {
        val all = playing.toList()
        playing.clear()
        for (stop in all) stop()
    }

    private var session = 0

    /** Another link, Pi or the demo: nothing waiting sounds any more, and what still plays says nothing about the new one. */
    fun newSession(why: String) {
        cancelWaiting(why)
        session++
    }

    init {
        for (kind in SoundKind.entries) sounds[kind] = Sound(SoundSynth.render(kind.builtIn), 44_100)
    }

    fun setSound(kind: SoundKind, sound: Sound) { sounds[kind] = sound }

    fun arm() {
        if (!armed) log("sound armed; output $routeName")
        armed = true
    }

    fun disarm(why: String) {
        if (armed) log("sound disarmed: $why")
        armed = false
    }

    /** Why no sound can be heard right now, or null. */
    val problem: String?
        get() = when {
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 -> "the media volume is at zero"
            else -> null
        }

    private val inCall: Boolean
        get() = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION

    val otherAudioPlaying: Boolean get() = audio.isMusicActive

    /** Android Auto switches the phone to car mode. */
    val routeIsCar: Boolean get() = uiMode.currentModeType == Configuration.UI_MODE_TYPE_CAR

    val routeName: String
        get() {
            val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val order = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            return label(order.firstNotNullOfOrNull { type -> outputs.firstOrNull { it.type == type } })
        }

    private fun label(device: AudioDeviceInfo?): String {
        val kind = when (device?.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headphones"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            null -> "unknown"
            else -> "output type ${device.type}"
        }
        val name = device?.productName?.toString()?.takeIf { it.isNotBlank() && device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        return (if (name != null) "$kind ($name)" else kind) + if (routeIsCar) ", car mode" else ""
    }

    /** Starts the sound, or says why it cannot. Never queued to play late. What became of it comes in [onResult]. */
    fun play(kind: SoundKind, test: Boolean = false, of: Int = 0): String? {
        if (inCall) return "a phone call is using the audio"
        val sound = sounds[kind] ?: return "no sound loaded"
        val pcm = toPcm(sound.samples, volume)
        var made: AudioTrack? = null
        return try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(if (style == BeepStyle.PROMPT) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sound.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size)
                .build()
            made = track
            val written = track.write(pcm, 0, pcm.size)
            if (written != pcm.size || track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                return "the phone did not take the sound ($written of ${pcm.size} bytes)"
            }
            // A standby pip never lowers the music: it may come every 4 seconds.
            val focus = if (style == BeepStyle.MIX || kind == SoundKind.STANDBY || kind == SoundKind.STANDBY_CLOSE) null
                else AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes).build()
            // Refused, the music stays as loud as it is; the beep still plays over it.
            if (focus != null && audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
                log("the phone would not lower the music for the ${kind.name.lowercase()}: playing over it")
            }
            // Lowering the music takes a moment; the beep starts once it has.
            val delay = if (focus != null) 250L else 0L
            val lengthMs = sound.samples.size * 1000L / sound.rate
            // Until 1.13.0 the sound was reported as played before it had started, and a refusal was dropped.
            var failure: String? = null
            var heard = 0
            var output = ""
            fun look() = runCatching {
                heard = maxOf(heard, track.playbackHeadPosition)
                track.routedDevice?.let { output = label(it) }
            }
            // Mute takes everything of this one sound back by its token.
            val token = Any()
            val mine = session
            lateinit var cancel: (String) -> Unit
            cancel = { reason ->
                main.removeCallbacksAndMessages(token)
                track.release()
                focus?.let { audio.abandonAudioFocusRequest(it) }
                onResult(Result(kind, test, false, -120.0, routeName, reason, cancelled = true, token = of))
            }
            val stop = {
                main.removeCallbacksAndMessages(token)
                runCatching { track.stop() }
                track.release()
                focus?.let { audio.abandonAudioFocusRequest(it) }
                Unit
            }
            if (!test) waiting.add(cancel)
            fun after(ms: Long, work: () -> Unit) { main.postAtTime(work, token, SystemClock.uptimeMillis() + ms) }
            after(delay) {
                waiting.remove(cancel)
                failure = runCatching { track.play() }.exceptionOrNull()?.let { "the phone refused it: ${errorWords(it)}" }
                if (!test) playing.add(stop)
                if (failure == null) onStarted(of)
            }
            // Some phones put the position back to zero at the end, so it is read halfway too.
            after(delay + lengthMs / 2 + 50) { look() }
            after(delay + lengthMs + 300) {
                look()
                playing.remove(stop)
                stop()
                val why = failure ?: if (heard == 0) "the phone took no sound from the app" else ""
                val peak = sound.samples.maxOfOrNull { abs(it) }?.times(volume) ?: 0f
                val level = if (peak > 0) 20 * log10(peak.toDouble()) else null
                if (why.isEmpty()) {
                    soundsPlayed++
                    lastPeakDB = level
                }
                if (test || mine == session) onResult(Result(kind, test, why.isEmpty(), level ?: -120.0, output.ifEmpty { routeName }, why, token = of))
            }
            null
        } catch (e: Exception) {
            runCatching { made?.release() }
            "the sound could not start: ${errorWords(e)}"
        }
    }

    companion object {
        fun toPcm(samples: FloatArray, volume: Float): ByteArray {
            val out = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) out.putShort((s * volume).coerceIn(-1f, 1f).times(32767).toInt().toShort())
            return out.array()
        }

        /** A server sound: 16-bit PCM WAV, mono or stereo (mixed down). Null if it is anything else. */
        fun wav(data: ByteArray): Sound? {
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            if (data.size < 44 || String(data, 0, 4) != "RIFF" || String(data, 8, 4) != "WAVE") return null
            var pos = 12
            var channels = 0
            var rate = 0
            var bits = 0
            var format = 0
            while (pos + 8 <= data.size) {
                val id = String(data, pos, 4)
                val size = b.getInt(pos + 4)
                val body = pos + 8
                if (size < 0 || body + size > data.size) return null
                if (id == "fmt ") {
                    format = b.getShort(body).toInt()
                    channels = b.getShort(body + 2).toInt()
                    rate = b.getInt(body + 4)
                    bits = b.getShort(body + 14).toInt()
                } else if (id == "data") {
                    if (format != 1 || bits != 16 || channels !in 1..2 || rate !in 8_000..96_000) return null
                    val frames = size / (2 * channels)
                    if (frames == 0 || frames > rate * 5) return null
                    val samples = FloatArray(frames) { i ->
                        var sum = 0f
                        for (c in 0 until channels) sum += b.getShort(body + (i * channels + c) * 2) / 32768f
                        sum / channels
                    }
                    return Sound(samples, rate)
                }
                pos = body + size + (size and 1)
            }
            return null
        }
    }
}
