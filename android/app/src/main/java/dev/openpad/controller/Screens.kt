package dev.openpad.controller

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

private val Mono = androidx.compose.ui.text.font.FontFamily.Monospace

@Composable
fun OpenPadTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = C.accent, onPrimary = C.bg, background = C.bg, onBackground = C.text,
        surface = C.surface, onSurface = C.text, surfaceVariant = C.raised, onSurfaceVariant = C.muted,
        outline = C.rim, error = C.danger,
    ),
    content = { Surface(Modifier.fillMaxSize(), color = C.bg) { content() } },
)

@Composable
private fun Header(text: String, back: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) TextButton(onClick = back) { Text("← Back", color = C.muted) }
        Text(text, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
        trailing()
    }

@Composable
fun ConnectScreen(
    found: List<Found>, conn: Conn, prefs: Prefs,
    onConnect: (String, Int, Int) -> Unit, onScan: () -> Unit, onLayouts: () -> Unit, onSettings: () -> Unit,
) {
    var host by remember { mutableStateOf(prefs.host) }
    var pin by remember { mutableStateOf("") }
    Row(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("OPENPAD", fontSize = 44.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp)
            Text("Your phone, a real controller.", color = C.muted, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onScan, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Scan QR from the PC", fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(host, { host = it }, Modifier.weight(1f), singleLine = true, label = { Text("PC address") },
                    placeholder = { Text("192.168.1.5") }, shape = RoundedCornerShape(12.dp))
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, Modifier.width(76.dp), singleLine = true, label = { Text("PIN") },
                    shape = RoundedCornerShape(12.dp))
                OutlinedButton(
                    onClick = { val (h, p) = parseHost(host); prefs.host = host; onConnect(h, p, pin.toIntOrNull() ?: 0) },
                    Modifier.height(56.dp), enabled = host.isNotBlank() && conn !is Conn.Connecting, shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, C.accent), contentPadding = PaddingValues(horizontal = 14.dp),
                ) { Text(if (conn is Conn.Connecting) "…" else "Connect", color = C.accent) }
            }
            if (conn is Conn.Failed) Text(conn.reason, color = C.danger, fontSize = 13.sp)
        }
            Row { TextButton(onClick = onLayouts) { Text("Layouts", color = C.muted) }; TextButton(onClick = onSettings) { Text("Settings", color = C.muted) } }
        }
        Column(Modifier.weight(1.15f).fillMaxHeight()) {
            Text("ON THIS NETWORK", fontSize = 12.sp, letterSpacing = 2.sp, color = C.muted, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            if (found.isEmpty()) Text("Looking for OpenPad servers…\nStart openpad-server on your PC and join the same Wi-Fi. If nothing appears, allow UDP ${Proto.PORT} in the Windows firewall, or scan the QR.",
                color = C.muted, fontSize = 14.sp, lineHeight = 20.sp)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(found, key = { it.host }) { f ->
                    Surface(Modifier.fillMaxWidth().clickable { onConnect(f.host, f.port, pin.toIntOrNull() ?: 0) }, color = C.surface,
                        shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, C.rim)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                Text("${f.host}", color = C.muted, fontSize = 13.sp, fontFamily = Mono)
                            }
                            Text("${f.players}/${f.max}" + if (f.pin) "  PIN" else "", color = C.accent, fontFamily = Mono, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

fun parseHost(s: String): Pair<String, Int> {
    val t = s.trim().removePrefix("openpad://").substringBefore('?').trimEnd('/')
    val i = t.lastIndexOf(':')
    return if (i > 0) t.substring(0, i) to (t.substring(i + 1).toIntOrNull() ?: Proto.PORT) else t to Proto.PORT
}

@Composable
fun PlayScreen(layout: Layout, conn: Conn, engine: PadEngine, prefs: Prefs, layouts: List<Layout>, onPick: (String) -> Unit, onEdit: () -> Unit, onSettings: () -> Unit, onDisconnect: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val scaled = layout.copy(els = layout.els.map { it.copy(size = it.size * prefs.scale) })
    Box(Modifier.fillMaxSize()) {
        PadCanvas(scaled, prefs, engine)
        val up = conn as? Conn.Up
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) {
            Surface(Modifier.clickable { menu = true }, color = C.surface.copy(.9f), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, if (up?.stale == true) C.danger else C.rim)) {
                Text(
                    when { up == null -> "Connecting…"; up.stale -> "Reconnecting…"; else -> "P${up.slot + 1}  ·  ${up.rttMs} ms  ·  ⋯" },
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontFamily = Mono, fontSize = 13.sp, color = if (up?.stale == true) C.danger else C.accent,
                )
            }
            DropdownMenu(menu, { menu = false }) {
                layouts.forEach { l -> DropdownMenuItem(text = { Text((if (l.name == layout.name) "● " else "    ") + l.name) }, onClick = { menu = false; onPick(l.name) }) }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Edit this layout") }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; onSettings() })
                DropdownMenuItem(text = { Text("Disconnect", color = C.danger) }, onClick = { menu = false; onDisconnect() })
            }
        }
    }
}

@Composable
fun EditorScreen(start: Layout, prefs: Prefs, onDone: (saved: Layout?) -> Unit) {
    var els by remember { mutableStateOf(start.els) }
    var name by remember { mutableStateOf(if (start.builtin) "My layout" else start.name) }
    var sel by remember { mutableStateOf<String?>(null) }
    val cur = els.firstOrNull { it.id == sel }
    fun edit(f: (El) -> El) { els = els.map { if (it.id == sel) f(it) else it } }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            var drag: String? = null
            detectDragGestures(
                onDragStart = { p ->
                    val w = size.width; val h = size.height
                    drag = els.minByOrNull { hypot(p.x - it.x * w, p.y - it.y * h) / (it.size * h) }?.id.also { sel = it }
                },
                onDrag = { c, d ->
                    c.consume()
                    els = els.map { if (it.id == drag) it.copy(x = (it.x + d.x / size.width).coerceIn(0f, 1f), y = (it.y + d.y / size.height).coerceIn(0f, 1f)) else it }
                },
            )
        }.pointerInput(Unit) {
            detectTapGestures { p ->
                sel = els.minByOrNull { hypot(p.x - it.x * size.width, p.y - it.y * size.height) / (it.size * size.height) }?.id
            }
        }) { PadCanvas(Layout(name, els, style = start.style), prefs, null, selected = sel ?: "") }
        // Slim bar at the top centre: name and Save/Cancel. It never covers the controls you are editing.
        Surface(
            Modifier.align(Alignment.TopCenter).padding(top = 6.dp).widthIn(max = 400.dp).safeDrawingPadding(),
            color = C.surface.copy(.96f), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, C.rim),
        ) {
            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it.take(24) }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Layout name") }, shape = RoundedCornerShape(12.dp))
                OutlinedButton({ els = (Layout.BUILTIN.firstOrNull { it.name == start.name } ?: Layout.XBOX).els; sel = null }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reset", fontSize = 13.sp) }
                OutlinedButton({ onDone(null) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Cancel", fontSize = 13.sp) }
                Button({ onDone(Layout(style = start.style, name = name.trim().ifBlank { "My layout" }.let { n -> if (Layout.BUILTIN.any { it.name == n }) "$n copy" else n }, els = els)) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Save", fontSize = 13.sp) }
            }
        }
        if (cur == null) {
            Text("Drag a control to move it. Tap one to change its size.", Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), color = C.muted, fontSize = 13.sp)
        } else {
            // Size card goes on the opposite side of the screen from the selected control, so it never hides it.
            Surface(
                Modifier.align(if (cur.x < .5f) Alignment.CenterEnd else Alignment.CenterStart).padding(16.dp).width(250.dp).safeDrawingPadding(),
                color = C.surface.copy(.96f), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, C.rim),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(cur.id, Modifier.weight(1f), color = C.accent, fontFamily = Mono, fontWeight = FontWeight.Bold)
                        Text("size %.0f%%".format(cur.size * 100 / 0.3f), color = C.muted, fontSize = 12.sp, fontFamily = Mono)
                    }
                    Slider(cur.size, { v -> edit { it.copy(size = v) } }, valueRange = .06f..0.6f)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ edit { it.copy(size = (it.size * .88f).coerceAtLeast(.06f)) } }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Smaller", fontSize = 13.sp) }
                        OutlinedButton({ edit { it.copy(size = (it.size * 1.14f).coerceAtMost(.6f)) } }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Bigger", fontSize = 13.sp) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show", Modifier.weight(1f)); Switch(cur.visible, { v -> edit { it.copy(visible = v) } })
                    }
                    Button({ sel = null }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(4.dp)) { Text("Done", fontSize = 13.sp) }
                }
            }
        }
    }
}

@Composable
fun LayoutsScreen(prefs: Prefs, onBack: () -> Unit, onEdit: (Layout) -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    val list = remember(tick) { prefs.layouts() }
    val active = remember(tick) { prefs.activeLayout }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Header("LAYOUTS", onBack) { Button({ onEdit(prefs.layout(active).let { Layout("My layout", it.els, style = it.style) }) }) { Text("New from current") } }
        LazyColumn(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.name }) { l ->
                Surface(Modifier.fillMaxWidth().clickable { prefs.activeLayout = l.name; tick++ }, color = C.surface, shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, if (l.name == active) C.accent else C.rim)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(if (l.builtin) "Built-in" else "Custom", color = C.muted, fontSize = 12.sp)
                        }
                        if (l.name == active) Text("ACTIVE", color = C.accent, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
                        TextButton({ onEdit(l) }) { Text(if (l.builtin) "Copy & edit" else "Edit") }
                        if (!l.builtin) TextButton({ prefs.delete(l.name); if (active == l.name) prefs.activeLayout = "Xbox"; tick++ }) { Text("Delete", color = C.danger) }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(prefs: Prefs, onBack: () -> Unit) {
    var name by remember { mutableStateOf(prefs.playerName) }
    var haptics by remember { mutableStateOf(prefs.haptics) }; var clicks by remember { mutableStateOf(prefs.clicks) }
    var rumble by remember { mutableStateOf(prefs.rumble) }; var floating by remember { mutableStateOf(prefs.floating) }
    var analog by remember { mutableStateOf(prefs.analogTriggers) }; var gyro by remember { mutableStateOf(prefs.gyro) }
    var gyroInv by remember { mutableStateOf(prefs.gyroInvert) }
    var padType by remember { mutableIntStateOf(prefs.padType) }; var gr by remember { mutableFloatStateOf(prefs.gyroRange) }
    var scale by remember { mutableFloatStateOf(prefs.scale) }
    var dz by remember { mutableFloatStateOf(prefs.deadzone) }; var curve by remember { mutableFloatStateOf(prefs.curve) }; var op by remember { mutableFloatStateOf(prefs.opacity) }
    @Composable fun sw(t: String, d: String, v: Boolean, f: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(t, fontWeight = FontWeight.SemiBold); Text(d, color = C.muted, fontSize = 12.sp) }; Switch(v, f)
    }
    @Composable fun sl(t: String, v: Float, r: ClosedFloatingPointRange<Float>, f: (Float) -> Unit) = Column(Modifier.padding(vertical = 4.dp)) {
        Row { Text(t, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text("%.2f".format(v), color = C.accent, fontFamily = Mono) }; Slider(v, f, valueRange = r)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Header("SETTINGS", onBack)
        Row(Modifier.padding(horizontal = 24.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f)) {
                OutlinedTextField(name, { name = it; prefs.playerName = it }, singleLine = true, label = { Text("Player name") }, shape = RoundedCornerShape(12.dp))
                sw("Haptic ticks", "Short buzz on every press", haptics) { haptics = it; prefs.haptics = it }
                sw("Click sounds", "Tiny sound on press and release", clicks) { clicks = it; prefs.clicks = it }
                sw("Game rumble", "Vibrate when the game rumbles", rumble) { rumble = it; prefs.rumble = it }
                Text("Pad type (applies on next connect)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Xbox 360", "DualShock 4").forEachIndexed { i, t ->
                        if (padType == i) Button({ }, shape = RoundedCornerShape(12.dp)) { Text(t) }
                        else OutlinedButton({ padType = i; prefs.padType = i }, shape = RoundedCornerShape(12.dp)) { Text(t) }
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text("Control size", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Small" to .8f, "Normal" to 1f, "Big" to 1.2f).forEach { (t, v) ->
                        if (kotlin.math.abs(scale - v) < .01f) Button({ }, shape = RoundedCornerShape(12.dp)) { Text(t) }
                        else OutlinedButton({ scale = v; prefs.scale = v }, shape = RoundedCornerShape(12.dp)) { Text(t) }
                    }
                }
                sl("Size scale", scale, 0.6f..1.5f) { scale = it; prefs.scale = it }
                sw("Analog triggers", "Touch the top of LT/RT lightly, slide down to pull harder", analog) { analog = it; prefs.analogTriggers = it }
                sw("Tilt steering", "Turn the phone like a wheel (steers left stick X)", gyro) { gyro = it; prefs.gyro = it }
                if (gyro) {
                    sl("Tilt range (degrees for full lock)", gr, 15f..80f) { gr = it; prefs.gyroRange = it }
                    sw("Invert tilt", "Flip steering direction", gyroInv) { gyroInv = it; prefs.gyroInvert = it }
                }
                sw("Floating sticks", "Stick appears where you touch", floating) { floating = it; prefs.floating = it }
                sl("Stick dead zone", dz, 0f..0.4f) { dz = it; prefs.deadzone = it }
                sl("Stick curve (higher = finer aim)", curve, 0.8f..2.5f) { curve = it; prefs.curve = it }
                sl("Control opacity", op, 0.4f..1f) { op = it; prefs.opacity = it }
            }
        }
    }
}
