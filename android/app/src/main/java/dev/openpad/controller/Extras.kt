package dev.openpad.controller

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.atan2

/** Steering by turning the phone like a wheel. Neutral = phone upright in landscape. */
class Tilt(private val ctx: Context, private val prefs: Prefs, private val engine: PadEngine) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var gx = 0f
    private var gy = 0f

    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
        engine.steer = 0f
        engine.refresh()
    }

    override fun onSensorChanged(e: SensorEvent) {
        gx += .25f * (e.values[0] - gx) // smooth out hand jitter
        gy += .25f * (e.values[1] - gy)
        @Suppress("DEPRECATION")
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        // Gravity (points "up") expressed in screen axes: x right, y up.
        val (sx, sy) = when (rot) {
            Surface.ROTATION_90 -> -gy to gx
            Surface.ROTATION_270 -> gy to -gx
            Surface.ROTATION_180 -> -gx to -gy
            else -> gx to gy
        }
        val deg = Math.toDegrees(atan2(sx, sy).toDouble()).toFloat()
        // Turning the phone clockwise tilts "up" toward screen-left (negative angle): steer right.
        var v = (-deg / prefs.gyroRange).coerceIn(-1f, 1f)
        if (abs(deg) < 3f) v = 0f
        engine.steer = if (prefs.gyroInvert) -v else v
        engine.refresh()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

/** Plays the PC's game audio. Keeps the buffer short so it stays close to real time. */
class AudioPlayer {
    private val q = ArrayBlockingQueue<ByteArray>(64)
    @Volatile private var running = true
    private val track: AudioTrack

    init {
        val fmt = AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(fmt).setBufferSizeInBytes(maxOf(min, 960 * 6)).setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
        track.play()
        Thread({
            var frames = 0L
            var last = System.currentTimeMillis()
            while (running) {
                val c = q.poll(100, TimeUnit.MILLISECONDS) ?: continue
                track.write(c, 0, c.size)
                frames += c.size / 4
                if (System.currentTimeMillis() - last > 1000) {
                    last = System.currentTimeMillis()
                    Log.i("OpenPadAudio", "frames=$frames")
                }
            }
        }, "openpad-audio").start()
    }

    fun push(d: ByteArray) {
        while (q.size > 12) q.poll() // more than ~60 ms behind: drop old audio instead of lagging
        q.offer(d)
    }

    fun release() {
        running = false
        runCatching { track.stop(); track.release() }
    }
}
