package dev.openpad.controller

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** One control on the pad. x,y = centre as a fraction of screen width/height; size as a fraction of screen height. */
data class El(val id: String, val x: Float, val y: Float, val size: Float, val visible: Boolean = true) {
    val kind get() = when (id) {
        "LS", "RS" -> Kind.STICK
        "DPAD" -> Kind.DPAD
        "LB", "RB" -> Kind.SHOULDER
        "LT", "RT" -> Kind.TRIGGER
        else -> Kind.BUTTON
    }
    /** Width and height in units of `size`. */
    val w get() = if (kind == Kind.SHOULDER || kind == Kind.TRIGGER) 1f else 1f
    val h get() = if (kind == Kind.SHOULDER || kind == Kind.TRIGGER) 0.4f else 1f
}

enum class Kind { STICK, DPAD, BUTTON, SHOULDER, TRIGGER }

data class Layout(val name: String, val els: List<El>, val builtin: Boolean = false, val style: String = "xbox") {
    fun toJson() = JSONObject().put("name", name).put("style", style).put("els", JSONArray(els.map {
        JSONObject().put("id", it.id).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("s", it.size.toDouble()).put("v", it.visible)
    }))

    companion object {
        fun fromJson(j: JSONObject): Layout {
            val a = j.getJSONArray("els")
            return Layout(j.getString("name"), style = j.optString("style", "xbox"), els = (0 until a.length()).map {
                val o = a.getJSONObject(it)
                El(o.getString("id"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("s").toFloat(), o.optBoolean("v", true))
            })
        }

        // Proportions assume a ~2.2:1 phone screen.
        val XBOX = Layout("Xbox", listOf(
            El("LT", .10f, .10f, .30f), El("LB", .10f, .26f, .30f), El("RT", .90f, .10f, .30f), El("RB", .90f, .26f, .30f),
            El("LS", .15f, .56f, .40f), El("DPAD", .34f, .76f, .28f), El("RS", .66f, .74f, .40f),
            El("A", .88f, .72f, .17f), El("B", .935f, .56f, .17f), El("X", .825f, .56f, .17f), El("Y", .88f, .40f, .17f),
            El("BACK", .42f, .40f, .10f), El("START", .58f, .40f, .10f), El("GUIDE", .50f, .24f, .11f),
            El("L3", .30f, .42f, .09f), El("R3", .74f, .50f, .09f),
        ), builtin = true)

        val MIRROR = Layout("Symmetric", listOf(
            El("LT", .10f, .10f, .30f), El("LB", .10f, .26f, .30f), El("RT", .90f, .10f, .30f), El("RB", .90f, .26f, .30f),
            El("DPAD", .16f, .56f, .34f), El("LS", .36f, .74f, .40f), El("RS", .64f, .74f, .40f),
            El("A", .88f, .72f, .17f), El("B", .935f, .56f, .17f), El("X", .825f, .56f, .17f), El("Y", .88f, .40f, .17f),
            El("BACK", .43f, .38f, .10f), El("START", .57f, .38f, .10f), El("GUIDE", .50f, .22f, .11f),
            El("L3", .27f, .56f, .09f), El("R3", .73f, .56f, .09f),
        ), builtin = true)

        val PS5 = Layout("PS5", listOf(
            El("LT", .10f, .10f, .30f), El("LB", .10f, .26f, .30f), El("RT", .90f, .10f, .30f), El("RB", .90f, .26f, .30f),
            El("DPAD", .16f, .52f, .34f), El("LS", .36f, .74f, .40f), El("RS", .64f, .74f, .40f),
            El("A", .88f, .72f, .17f), El("B", .935f, .56f, .17f), El("X", .825f, .56f, .17f), El("Y", .88f, .40f, .17f),
            El("BACK", .38f, .30f, .10f), El("START", .62f, .30f, .10f), El("GUIDE", .50f, .44f, .11f),
            El("L3", .27f, .56f, .09f), El("R3", .73f, .56f, .09f),
        ), builtin = true, style = "ps")

        val BUILTIN = listOf(XBOX, PS5, MIRROR)
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("openpad", Context.MODE_PRIVATE)
    private val dir = File(ctx.filesDir, "layouts").apply { mkdirs() }

    var haptics get() = p.getBoolean("haptics", true); set(v) = p.edit().putBoolean("haptics", v).apply()
    var clicks get() = p.getBoolean("clicks", true); set(v) = p.edit().putBoolean("clicks", v).apply()
    var rumble get() = p.getBoolean("rumble", true); set(v) = p.edit().putBoolean("rumble", v).apply()
    var analogTriggers get() = p.getBoolean("analog", false); set(v) = p.edit().putBoolean("analog", v).apply()
    var gyro get() = p.getBoolean("gyro", false); set(v) = p.edit().putBoolean("gyro", v).apply()
    var gyroRange get() = p.getFloat("gyroRange", 40f); set(v) = p.edit().putFloat("gyroRange", v).apply()
    var gyroInvert get() = p.getBoolean("gyroInv", false); set(v) = p.edit().putBoolean("gyroInv", v).apply()
    var padType get() = p.getInt("padType", 0); set(v) = p.edit().putInt("padType", v).apply()
    /** Global size of every control on the pad (1 = as designed in the layout). */
    var scale get() = p.getFloat("scale", 1f); set(v) = p.edit().putFloat("scale", v).apply()
    var floating get() = p.getBoolean("floating", false); set(v) = p.edit().putBoolean("floating", v).apply()
    var deadzone get() = p.getFloat("dz", .12f); set(v) = p.edit().putFloat("dz", v).apply()
    /** 1 = linear; >1 = softer near centre (finer aim). */
    var curve get() = p.getFloat("curve", 1.3f); set(v) = p.edit().putFloat("curve", v).apply()
    var opacity get() = p.getFloat("opacity", .92f); set(v) = p.edit().putFloat("opacity", v).apply()
    var playerName: String get() = p.getString("name", null) ?: Build.MODEL; set(v) = p.edit().putString("name", v.take(24)).apply()
    var host: String get() = p.getString("host", "") ?: ""; set(v) = p.edit().putString("host", v).apply()
    var activeLayout: String get() = p.getString("layout", "Xbox") ?: "Xbox"; set(v) = p.edit().putString("layout", v).apply()
    val clientId: Int get() = p.getInt("cid", 0).takeIf { it != 0 } ?: (java.util.Random().nextInt() or 1).also { p.edit().putInt("cid", it).apply() }

    fun layouts(): List<Layout> = Layout.BUILTIN + (dir.listFiles { f -> f.extension == "json" } ?: emptyArray()).mapNotNull {
        runCatching { Layout.fromJson(JSONObject(it.readText())) }.getOrNull()
    }.sortedBy { it.name.lowercase() }

    fun layout(name: String) = layouts().firstOrNull { it.name == name } ?: Layout.XBOX
    fun save(l: Layout) { File(dir, safe(l.name) + ".json").writeText(l.toJson().toString()) }
    fun delete(name: String) { File(dir, safe(name) + ".json").delete() }
    private fun safe(n: String) = n.replace(Regex("[^A-Za-z0-9 _-]"), "_")
}

/** Haptic ticks, click sounds, and game-rumble playback on the phone. */
class Feedback(ctx: Context, private val prefs: Prefs) {
    private val vib: Vibrator = if (Build.VERSION.SDK_INT >= 31)
        (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val pool = SoundPool.Builder().setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val down: Int
    private val up: Int
    private val lockSnd: Int
    @Volatile private var rumbling = false

    init {
        fun load(name: String, hz: Double, ms: Int, vol: Double): Int {
            val f = File(ctx.cacheDir, "$name.wav")
            f.writeBytes(wav(hz, ms, vol))
            return pool.load(f.path, 1)
        }
        down = load("down", 1900.0, 28, .5); up = load("up", 1300.0, 20, .3); lockSnd = load("lock", 880.0, 90, .6)
    }

    private fun wav(hz: Double, ms: Int, vol: Double): ByteArray {
        val rate = 22050; val n = rate * ms / 1000
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort((sin(2 * PI * hz * i / rate) * exp(-6.0 * i / n) * vol * 32767).toInt().toShort())
        return b.array()
    }

    private fun tick(ms: Long, amp: Int) {
        if (!prefs.haptics || rumbling) return
        vib.vibrate(VibrationEffect.createOneShot(ms, amp))
    }

    fun press() { tick(12, 110); if (prefs.clicks) pool.play(down, 1f, 1f, 1, 0, 1f) }
    fun release() { if (prefs.clicks) pool.play(up, .6f, .6f, 1, 0, 1f) }
    fun lock() { tick(35, 255); if (prefs.clicks) pool.play(lockSnd, 1f, 1f, 1, 0, 1f) }

    /** Game rumble from the PC. */
    fun rumble(large: Int, small: Int) {
        if (!prefs.rumble) return
        if (large == 0 && small == 0) { rumbling = false; vib.cancel(); return }
        rumbling = true
        val amp = (large * 0.75 + small * 0.5).toInt().coerceIn(1, 255)
        vib.vibrate(VibrationEffect.createOneShot(700, amp)) // server repeats every 250 ms; 700 ms covers a lost packet
    }

    fun stop() { rumbling = false; vib.cancel() }
    fun release2() { pool.release() }
}
