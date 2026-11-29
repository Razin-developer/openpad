package dev.openpad.controller

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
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
