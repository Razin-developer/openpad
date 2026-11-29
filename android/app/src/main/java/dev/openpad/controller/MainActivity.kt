package dev.openpad.controller

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private enum class Screen { CONNECT, PLAY, LAYOUTS, EDITOR, SETTINGS }

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var fb: Feedback
    private lateinit var client: PadClient
    private var wifiLock: WifiManager.WifiLock? = null
    private var player: AudioPlayer? = null
    private var tilt: Tilt? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = Prefs(this); fb = Feedback(this, prefs)
        client = PadClient(this, prefs.clientId, prefs.playerName).also { it.onRumble = fb::rumble }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock = wm.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "openpad")

        setContent {
            OpenPadTheme {
                var screen by remember { mutableStateOf(Screen.CONNECT) }
                var found by remember { mutableStateOf(listOf<Found>()) }
                var editing by remember { mutableStateOf<Layout?>(null) }
                var layoutName by remember { mutableStateOf(prefs.activeLayout) }
                var settingsFrom by remember { mutableStateOf(Screen.CONNECT) }
                val conn by client.conn.collectAsState()
                val engine = remember { PadEngine(prefs, fb) { client.update(it) } }

                // Follow the connection: Up -> play, dropped -> back to connect.
                LaunchedEffect(conn) {
                    if (conn is Conn.Up && screen == Screen.CONNECT) screen = Screen.PLAY
                    if ((conn is Conn.Failed || conn is Conn.Idle) && screen == Screen.PLAY) { engine.releaseAll(); fb.stop(); screen = Screen.CONNECT }
                    if (conn is Conn.Up) { if (wifiLock?.isHeld == false) wifiLock?.acquire() } else if (wifiLock?.isHeld == true) wifiLock?.release()
                }
                LaunchedEffect(screen) {
                    val bars = WindowInsetsControllerCompat(window, window.decorView)
                    if (screen == Screen.PLAY || screen == Screen.EDITOR) { bars.hide(WindowInsetsCompat.Type.systemBars()); bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
                    else bars.show(WindowInsetsCompat.Type.systemBars())
                }
                LaunchedEffect(screen) {
                    while (screen == Screen.CONNECT && isActive) {
                        found = withContext(Dispatchers.IO) { discover(this@MainActivity) }
                        delay(1500)
                    }
                }
                fun go(h: String, p: Int, pin: Int) {
                    client.padType = prefs.padType
                    client.connect(h, p, pin)
                }
                // Audio and tilt follow the connection and the settings.
                val up = conn is Conn.Up
                LaunchedEffect(up, screen) {
                    client.wantAudio = prefs.audio && up
                    if (up && prefs.audio) { if (player == null) player = AudioPlayer().also { p -> client.onAudio = p::push } }
                    else { player?.release(); player = null; client.onAudio = { } }
                    val t = tilt ?: Tilt(this@MainActivity, prefs, engine).also { tilt = it }
                    if (up && prefs.gyro && screen == Screen.PLAY) t.start() else t.stop()
                }

                BackHandler(screen != Screen.CONNECT && screen != Screen.PLAY) { screen = if (screen == Screen.SETTINGS) settingsFrom else if (screen == Screen.EDITOR) Screen.LAYOUTS else Screen.CONNECT }
                BackHandler(screen == Screen.PLAY) { /* back must not drop you out of a match; use the menu */ }

                when (screen) {
                    Screen.CONNECT -> ConnectScreen(found, conn, prefs, ::go,
                        onScan = {
                            GmsBarcodeScanning.getClient(this@MainActivity).startScan().addOnSuccessListener { b ->
                                val raw = b.rawValue ?: return@addOnSuccessListener
                                if (!raw.startsWith("openpad://")) return@addOnSuccessListener
                                val (h, p) = parseHost(raw)
                                go(h, p, raw.substringAfter("pin=", "").takeWhile { it.isDigit() }.toIntOrNull() ?: 0)
                            }
                        },
                        onLayouts = { screen = Screen.LAYOUTS }, onSettings = { settingsFrom = Screen.CONNECT; screen = Screen.SETTINGS })
                    Screen.PLAY -> PlayScreen(prefs.layout(layoutName), conn, engine, prefs, prefs.layouts(),
                        onPick = { prefs.activeLayout = it; layoutName = it },
                        onEdit = { editing = prefs.layout(layoutName); screen = Screen.EDITOR },
                        onSettings = { settingsFrom = Screen.PLAY; screen = Screen.SETTINGS },
                        onDisconnect = { client.close() })
                    Screen.LAYOUTS -> LayoutsScreen(prefs, onBack = { layoutName = prefs.activeLayout; screen = Screen.CONNECT }) { editing = it; screen = Screen.EDITOR }
                    Screen.EDITOR -> EditorScreen(editing ?: Layout.XBOX, prefs) { saved ->
                        if (saved != null) { prefs.save(saved); prefs.activeLayout = saved.name; layoutName = saved.name }
                        screen = if (conn is Conn.Up) Screen.PLAY else Screen.LAYOUTS
                    }
                    Screen.SETTINGS -> SettingsScreen(prefs) { screen = settingsFrom }
                }
            }
        }
    }

    override fun onDestroy() {
        player?.release(); tilt?.stop()
        client.close(); fb.stop(); fb.release2()
        if (wifiLock?.isHeld == true) wifiLock?.release()
        super.onDestroy()
    }
}
