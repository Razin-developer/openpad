package dev.openpad.controller

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import kotlin.math.hypot
import kotlin.math.pow

/** Design tokens: graphite hardware, one mint accent for state. */
object C {
    val bg = Color(0xFF0B0C0F); val surface = Color(0xFF14161B); val raised = Color(0xFF1C1F26)
    val rim = Color(0xFF2C313B); val text = Color(0xFFE8EAF0); val muted = Color(0xFF8A90A0)
    val accent = Color(0xFF3DF2C0); val danger = Color(0xFFE5484D)
    val face = mapOf("A" to Color(0xFF46C37B), "B" to Color(0xFFE5484D), "X" to Color(0xFF4C8DFF), "Y" to Color(0xFFF5B83D))
}

private val bits = mapOf("A" to Btn.A, "B" to Btn.B, "X" to Btn.X, "Y" to Btn.Y, "LB" to Btn.LB, "RB" to Btn.RB,
    "START" to Btn.START, "BACK" to Btn.BACK, "GUIDE" to Btn.GUIDE, "L3" to Btn.L3, "R3" to Btn.R3)

/** Multitouch state machine. Every finger owns at most one control from touch-down to lift. */
class PadEngine(private val prefs: Prefs, private val fb: Feedback, private val send: (PadState) -> Unit) {
    var els: List<El> = emptyList()
    private var w = 1f; private var h = 1f
    val held = mutableStateMapOf<String, Boolean>()
    val locked = mutableStateMapOf<String, Boolean>()
    val stick = mutableStateMapOf<String, Offset>()
    val origin = mutableStateMapOf<String, Offset>()
    val trig = mutableStateMapOf<String, Float>()
    /** Tilt steering, -1..1, added to the left stick X. */
    @Volatile var steer = 0f
    var dpad by mutableIntStateOf(0)
    private val owner = HashMap<Long, String>()
    private val lastDown = HashMap<String, Long>()

    private fun center(e: El) = Offset(e.x * w, e.y * h)

    private fun hit(p: Offset): El? {
        val vis = els.filter { it.visible }
        for (e in vis.filter { it.kind != Kind.STICK }) {
            val s = e.size * h; val c = center(e)
            val ok = when (e.kind) {
                Kind.SHOULDER, Kind.TRIGGER -> kotlin.math.abs(p.x - c.x) <= s * .6f && kotlin.math.abs(p.y - c.y) <= s * .4f
                else -> hypot(p.x - c.x, p.y - c.y) <= s * .5f * 1.18f
            }
            if (ok) return e
        }
        for (e in vis.filter { it.kind == Kind.STICK }) {
            val s = e.size * h; val c = center(e)
            val ok = if (prefs.floating) (if (e.id == "LS") p.x < w / 2 else p.x >= w / 2) && p.y > h * .3f
            else hypot(p.x - c.x, p.y - c.y) <= s * .5f * 1.35f
            if (ok) return e
        }
        return null
    }

    fun onEvent(ev: PointerEvent, width: Float, height: Float) {
        w = width; h = height
        for (c in ev.changes) {
            val id = c.id.value
            if (c.changedToDown()) hit(c.position)?.let { owner[id] = it.id; begin(it, c.position) }
            else if (!c.pressed) owner.remove(id)?.let { end(it) }
        }
        for (c in ev.changes) if (c.pressed) owner[c.id.value]?.let { id -> els.firstOrNull { it.id == id }?.let { move(it, c.position) } }
        ev.changes.forEach { it.consume() }
        push()
    }

    private fun begin(e: El, p: Offset) {
        when (e.kind) {
            Kind.STICK -> origin[e.id] = if (prefs.floating) p else center(e)
            Kind.SHOULDER -> {
                val now = System.currentTimeMillis()
                if (locked[e.id] == true) { locked[e.id] = false; fb.release() }          // tap a locked bumper to release
                else if (now - (lastDown[e.id] ?: 0) < 320) { locked[e.id] = true; held[e.id] = true; lastDown[e.id] = 0; fb.lock() } // double tap = lock
                else { held[e.id] = true; lastDown[e.id] = now; fb.press() }
            }
            else -> { held[e.id] = true; fb.press() }
        }
        if (e.kind == Kind.TRIGGER) trigger(e, p)
    }

    /** Analog triggers: a touch near the top is light, sliding down pulls harder. */
    private fun trigger(e: El, p: Offset) {
        val s = e.size * h
        trig[e.id] = if (prefs.analogTriggers) ((p.y - (e.y * h - s * .4f)) / (s * .8f)).coerceIn(.08f, 1f) else 1f
    }

    private fun end(id: String) {
        val e = els.firstOrNull { it.id == id } ?: return
        when (e.kind) {
            Kind.STICK -> stick[id] = Offset.Zero
            Kind.DPAD -> { dpad = 0; held[id] = false }
            else -> { if (held[id] == true) fb.release(); held[id] = false; trig[id] = 0f }
        }
    }

    private fun move(e: El, p: Offset) {
        val r = e.size * h / 2
        when (e.kind) {
            Kind.STICK -> {
                val v = (p - (origin[e.id] ?: center(e))) / r
                val m = hypot(v.x, v.y)
                stick[e.id] = if (m > 1f) v / m else v
            }
            Kind.DPAD -> {
                val v = (p - center(e)) / r
                dpad = if (hypot(v.x, v.y) < .18f) 0 else
                    (if (v.x > .38f) Btn.RIGHT else 0) or (if (v.x < -.38f) Btn.LEFT else 0) or
                    (if (v.y > .38f) Btn.DOWN else 0) or (if (v.y < -.38f) Btn.UP else 0)
            }
            Kind.TRIGGER -> trigger(e, p)
            else -> {}
        }
    }

    private fun axis(id: String): Pair<Int, Int> {
        val v = stick[id] ?: return 0 to 0
        val m = hypot(v.x, v.y)
        if (m < prefs.deadzone) return 0 to 0
        val k = ((m - prefs.deadzone) / (1 - prefs.deadzone)).pow(prefs.curve) / m
        return (v.x * k * 32767).toInt() to (-v.y * k * 32767).toInt()
    }

    private fun push() {
        var b = dpad
        for ((id, bit) in bits) if (held[id] == true || locked[id] == true) b = b or bit
        val (lx, ly) = axis("LS"); val (rx, ry) = axis("RS")
        val lt = if (held["LT"] == true) (255 * (trig["LT"] ?: 1f)).toInt() else 0
        val rt = if (held["RT"] == true) (255 * (trig["RT"] ?: 1f)).toInt() else 0
        send(PadState(b, lt, rt, (lx + steer * 32767).toInt().coerceIn(-32767, 32767), ly, rx, ry))
    }

    /** Re-send state after something other than touch changed it (tilt). */
    fun refresh() = push()

    fun releaseAll() { owner.clear(); held.clear(); locked.clear(); stick.clear(); dpad = 0; push() }
}

private fun DrawScope.label(tm: TextMeasurer, text: String, c: Offset, px: Float, color: Color) {
    val r = tm.measure(text, TextStyle(fontSize = (px / density).sp, fontWeight = FontWeight.Bold, color = color, letterSpacing = 0.5.sp))
    drawText(r, topLeft = Offset(c.x - r.size.width / 2f, c.y - r.size.height / 2f))
}

private val psFace = mapOf("A" to Color(0xFF6C9BFF), "B" to Color(0xFFFF5C6C), "X" to Color(0xFFFF8FD0), "Y" to Color(0xFF3DDC97))
private val psText = mapOf("BACK" to "CREATE", "START" to "OPTIONS", "GUIDE" to "PS", "LB" to "L1", "RB" to "R1", "LT" to "L2", "RT" to "R2")

private fun DrawScope.psGlyph(id: String, c: Offset, r: Float, col: Color) {
    val k = r * .42f; val st = Stroke((r * .12f).coerceAtLeast(2f), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    when (id) {
        "A" -> { drawLine(col, c - Offset(k, k), c + Offset(k, k), st.width, androidx.compose.ui.graphics.StrokeCap.Round); drawLine(col, c + Offset(-k, k), c + Offset(k, -k), st.width, androidx.compose.ui.graphics.StrokeCap.Round) }
        "B" -> drawCircle(col, k * 1.1f, c, style = st)
        "X" -> drawRect(col, c - Offset(k, k), Size(2 * k, 2 * k), style = st)
        else -> drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(c.x, c.y - k * 1.1f); lineTo(c.x + k * 1.1f, c.y + k * .8f); lineTo(c.x - k * 1.1f, c.y + k * .8f); close() }, col, style = st)
    }
}

fun DrawScope.drawEl(e: El, tm: TextMeasurer, eng: PadEngine?, alpha: Float, ps: Boolean = false) {
    val c = Offset(e.x * size.width, e.y * size.height); val s = e.size * size.height; val r = s / 2
    val sw = (s * .025f).coerceAtLeast(1.5f)
    val on = eng?.held?.get(e.id) == true
    when (e.kind) {
        Kind.STICK -> {
            val o = if (eng?.origin?.containsKey(e.id) == true && eng.stick[e.id] != Offset.Zero && eng.stick[e.id] != null) eng.origin[e.id]!! else c
            val v = eng?.stick?.get(e.id) ?: Offset.Zero
            drawCircle(C.surface.copy(alpha), r, o); drawCircle(C.rim.copy(alpha), r, o, style = Stroke(sw))
            drawCircle(C.rim.copy(alpha * .5f), r * .78f, o, style = Stroke(sw * .6f))
            val cap = o + v * r * .55f; val cr = r * .52f
            drawCircle(Brush.radialGradient(listOf(C.raised.copy(alpha), Color(0xFF0F1115).copy(alpha)), cap - Offset(cr * .3f, cr * .3f), cr * 1.4f), cr, cap)
            drawCircle(if (v != Offset.Zero) C.accent.copy(alpha) else C.rim.copy(alpha), cr, cap, style = Stroke(sw * 1.2f))
        }
        Kind.DPAD -> {
            val arm = s * .34f; val d = eng?.dpad ?: 0
            val cr = CornerRadius(arm * .3f)
            drawRoundRect(C.surface.copy(alpha), Offset(c.x - r, c.y - arm / 2), Size(s, arm), cr)
            drawRoundRect(C.surface.copy(alpha), Offset(c.x - arm / 2, c.y - r), Size(arm, s), cr)
            drawRoundRect(C.rim.copy(alpha), Offset(c.x - r, c.y - arm / 2), Size(s, arm), cr, style = Stroke(sw))
            drawRoundRect(C.rim.copy(alpha), Offset(c.x - arm / 2, c.y - r), Size(arm, s), cr, style = Stroke(sw))
            drawRect(C.surface.copy(alpha), Offset(c.x - arm / 2 + sw, c.y - arm / 2 + sw), Size(arm - 2 * sw, arm - 2 * sw))
            fun hl(mask: Int, tl: Offset, sz: Size) { if (d and mask != 0) drawRoundRect(C.accent.copy(alpha * .85f), tl, sz, cr) }
            hl(Btn.UP, Offset(c.x - arm / 2, c.y - r), Size(arm, r - arm / 3)); hl(Btn.DOWN, Offset(c.x - arm / 2, c.y + arm / 3), Size(arm, r - arm / 3))
            hl(Btn.LEFT, Offset(c.x - r, c.y - arm / 2), Size(r - arm / 3, arm)); hl(Btn.RIGHT, Offset(c.x + arm / 3, c.y - arm / 2), Size(r - arm / 3, arm))
        }
        Kind.SHOULDER, Kind.TRIGGER -> {
            val lk = eng?.locked?.get(e.id) == true
            val tl = Offset(c.x - s / 2, c.y - s * .2f); val sz = Size(s, s * .4f); val cr = CornerRadius(s * .12f)
            val fill = if (lk) C.accent else if (on) C.accent.copy(.35f) else C.surface
            drawRoundRect(fill.copy(fill.alpha * alpha), tl, sz, cr)
            val lvl = eng?.trig?.get(e.id) ?: 0f
            if (on && e.kind == Kind.TRIGGER && lvl < 1f) drawRoundRect(C.accent.copy(.55f), Offset(tl.x, tl.y + sz.height * (1 - lvl)), Size(sz.width, sz.height * lvl), cr)
            drawRoundRect((if (on || lk) C.accent else C.rim).copy(alpha), tl, sz, cr, style = Stroke(sw))
            val nm = if (ps) psText[e.id] ?: e.id else e.id
            label(tm, if (lk) "$nm  LOCK" else nm, c, s * .15f, if (lk) C.bg else C.text.copy(alpha))
        }
        Kind.BUTTON -> {
            val col = if (ps) psFace[e.id] else C.face[e.id]
            val ring = col ?: C.muted
            drawCircle(if (on) ring.copy(.9f * alpha) else C.surface.copy(alpha), r, c)
            drawCircle(ring.copy(alpha * if (col != null) .9f else .5f), r, c, style = Stroke(sw))
            if (ps && col != null) psGlyph(e.id, c, r, if (on) C.bg else col.copy(alpha))
            else {
                val txt = if (ps) psText[e.id] ?: e.id else if (e.id == "GUIDE") "◉" else e.id
                label(tm, txt, c, if (txt.length > 2) r * .42f else r * 1.0f, if (on) C.bg else (col ?: C.text).copy(alpha))
            }
        }
    }
}

@Composable
fun PadCanvas(layout: Layout, prefs: Prefs, engine: PadEngine?, selected: String? = null, modifier: Modifier = Modifier.fillMaxSize()) {
    val tm = rememberTextMeasurer()
    engine?.els = layout.els
    Canvas(modifier.pointerInputIf(engine)) {
        drawRect(C.bg)
        for (e in layout.els) if (e.visible || selected != null) {
            drawEl(e, tm, engine, if (e.visible) prefs.opacity else .25f, layout.style == "ps")
            if (e.id == selected) {
                val c = Offset(e.x * size.width, e.y * size.height); val s = e.size * size.height
                val half = Offset(s * .5f + 8f, (if (e.kind == Kind.SHOULDER || e.kind == Kind.TRIGGER) s * .2f else s * .5f) + 8f)
                drawRoundRect(C.accent, c - half, Size(half.x * 2, half.y * 2), CornerRadius(14f), style = Stroke(3f))
            }
        }
    }
}

private fun Modifier.pointerInputIf(engine: PadEngine?): Modifier = if (engine == null) this else
    pointerInput(engine) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                engine.onEvent(ev, size.width.toFloat(), size.height.toFloat())
            }
        }
    }
