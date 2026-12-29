package io.github.kingofpoptart.duodock

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs

private enum class Tab(val label: String) { SCREENS("Screens"), PICTURE("Picture"), SOUND("Sound"), OPTIONS("Options") }

class MainActivity : ComponentActivity() {
    private val tab = mutableStateOf(Tab.SCREENS)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // For the notification when a monitor connects. Android stops asking after two refusals.
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent {
            MaterialTheme(colorScheme = dynamicDarkColorScheme(this)) {
                Surface(Modifier.fillMaxSize()) { App(tab.value) { tab.value = it } }
            }
        }
    }

    /** L1 and R1 change tabs. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val step = when (e.keyCode) { KeyEvent.KEYCODE_BUTTON_L1 -> -1; KeyEvent.KEYCODE_BUTTON_R1 -> 1; else -> return super.dispatchKeyEvent(e) }
        if (e.action == KeyEvent.ACTION_DOWN) tab.value = Tab.entries[(tab.value.ordinal + step).coerceIn(0, Tab.entries.lastIndex)]
        return true
    }
}

private data class Monitor(val key: String, val name: String, val wants: Mode?, val mode: Mode?, val modes: List<Mode>)
private data class State(
    val config: Config, val monitor: Monitor?, val builtIn: Int, val stage: Engine.Stage?, val seconds: Int,
    val notes: List<String>, val error: String?, val canReconnect: Boolean,
)

private fun parse(s: String): State? = runCatching {
    val o = JSONObject(s)
    val m = o.optJSONObject("monitor")?.let {
        val modes = it.getJSONArray("modes")
        Monitor(it.getString("key"), it.getString("name"), Mode.from(it.optJSONObject("wants")),
            Mode.from(it.optJSONObject("mode")), (0 until modes.length()).map { i -> Mode.from(modes.getJSONObject(i))!! })
    }
    val notes = o.getJSONArray("notes")
    State(Config.parse(o.getJSONObject("config").toString()), m, o.getInt("builtIn"),
        Engine.Stage.entries.find { it.name == o.optString("stage") }, o.optInt("seconds"),
        (0 until notes.length()).map(notes::getString), if (o.isNull("error")) null else o.getString("error"),
        o.optBoolean("canReconnect"))
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(tab: Tab, setTab: (Tab) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<State?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        failed = false
        withContext(Dispatchers.IO) {
            while (true) {
                if (!HelperClient.ensure(context)) { failed = true; state = null; return@withContext }
                state = runCatching { HelperClient.helper?.state?.let(::parse) }.getOrNull() ?: state
                delay(400)
            }
        }
    }

    fun send(f: (IHelper) -> Unit) {
        scope.launch(Dispatchers.IO) { runCatching { HelperClient.helper?.let(f) } }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
        val s = state
        if (failed || s == null) {
            Column(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(16.dp)) {
                if (failed) HelperMissing { attempt++ } else Text("Starting…")
            }
            return@Column
        }
        val m = s.monitor
        Header(m, Modifier.padding(top = 8.dp)) { send { it.autoFix() } }
        // The D-pad highlight follows L1 and R1.
        val tabFocus = remember { List(Tab.entries.size) { FocusRequester() } }
        var previous by remember { mutableStateOf(tab) }
        LaunchedEffect(tab) { if (tab != previous) { previous = tab; tabFocus[tab.ordinal].requestFocus() } }
        PrimaryTabRow(tab.ordinal, containerColor = Color.Transparent) {
            Tab.entries.forEach { t -> Tab(t == tab, { setTab(t) }, Modifier.focusRequester(tabFocus[t.ordinal]), text = { Text(t.label) }) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (s.stage != null) Confirm(s.stage, s.seconds, { send { it.confirm() } }, { send { it.undo() } })
            s.error?.let { Text("Something didn't work: $it", color = MaterialTheme.colorScheme.error) }
            Notes(s.notes)
            if (tab == Tab.OPTIONS) Options(s, ::send)
            else if (m == null) Text("Plug in a USB-C hub or cable with a TV or monitor to change its settings.")
            else {
                val p = s.config.profiles[m.key] ?: Profile()
                val change = { n: Profile -> send { it.apply(m.key, n.toJson().toString()) } }
                when (tab) {
                    Tab.SCREENS -> Screens(p, s.builtIn > 1, change)
                    Tab.PICTURE -> Picture(p, m, change)
                    else -> Sound(p, change)
                }
            }
        }
    }
}

@Composable
private fun Header(m: Monitor?, modifier: Modifier, autoFix: () -> Unit) {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m?.name ?: "No monitor connected", style = MaterialTheme.typography.titleLarge)
            m?.mode?.let { Text(it.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (m != null) Button(autoFix) { Text("Auto fix") }
    }
}

// --- Screens ---

private val VIEWS = listOf(
    View.SYSTEM to "Android's choice", View.TOP to "Top screen", View.BOTTOM to "Bottom screen",
    View.SIDE to "Both, side by side", View.STACK to "Both, stacked", View.PIP to "Both, one in the corner",
)

/** Ready-made combinations. Only what shows where is changed. */
private fun presets(p: Profile) = listOf(
    "Mirror" to p.copy(view = View.TOP, topPanel = Panel.OWN, bottomPanel = Panel.OWN),
    "Both on monitor" to p.copy(view = View.SIDE, topPanel = Panel.OWN, bottomPanel = Panel.OWN),
    "Monitor + touch screen" to p.copy(view = View.TOP, topPanel = Panel.OTHER, bottomPanel = Panel.BLANK),
    "Monitor only" to p.copy(view = View.TOP, topPanel = Panel.BLANK, bottomPanel = Panel.BLANK),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Screens(p: Profile, two: Boolean, change: (Profile) -> Unit) {
    if (two) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets(p).forEach { (name, n) -> Pick(name, n == p) { change(n) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Monitor", p.view, VIEWS.filter { two || !it.first.usesBottom }, Modifier.weight(1f)) { change(p.copy(view = it)) }
        if (two) {
            Choice("Duo top", p.topPanel, listOf(Panel.OWN to "Top screen", Panel.OTHER to "Bottom screen", Panel.BLANK to "Blank"),
                Modifier.weight(1f)) { change(p.copy(topPanel = it)) }
            Choice("Duo bottom", p.bottomPanel, listOf(Panel.OWN to "Bottom screen", Panel.OTHER to "Top screen", Panel.BLANK to "Blank"),
                Modifier.weight(1f)) { change(p.copy(bottomPanel = it)) }
        }
    }
    if (p.topPanel != Panel.OWN || p.bottomPanel != Panel.OWN) Hint(
        "The Duo's own screens change when you open a game. They are normal on the home screen, in Duo Dock, and without a monitor. " +
            "Touch works on whatever a screen shows."
    )
    if (p.view.usesBottom && p.view != View.BOTTOM) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Main screen on the monitor", p.swap, listOf(false to "Top screen", true to "Bottom screen"), Modifier.weight(1f)) { change(p.copy(swap = it)) }
        Choice("Main screen size", p.split, listOf(50, 57, 65, 75, 85).map { it to "$it%" }, Modifier.weight(1f)) { change(p.copy(split = it)) }
    }
}

// --- Picture ---

@Composable
private fun Picture(p: Profile, m: Monitor, change: (Profile) -> Unit) {
    val now = m.mode
    val sizes = m.modes.map { it.width to it.height }.distinct()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice<Pair<Int, Int>?>("Resolution", p.mode?.let { it.width to it.height },
            listOf(null to "Automatic") + sizes.map { (w, h) -> (w to h) to "$w × $h" + if (w >= 3840) " (bottom screen off)" else "" },
            Modifier.weight(1f),
        ) { size ->
            val hz = (p.mode ?: now)?.hz ?: 60f
            change(p.copy(mode = m.modes.filter { it.width == size?.first && it.height == size.second }.minByOrNull { abs(it.hz - hz) }))
        }
        val size = p.mode ?: now
        val rates = m.modes.filter { it.width == size?.width && it.height == size.height }.distinctBy { Mode.hzLabel(it.hz) }
        Choice("Refresh rate", rates.find { it.sameAs(size) }, rates.map { it to "${Mode.hzLabel(it.hz)} Hz" }, Modifier.weight(1f)) { change(p.copy(mode = it)) }
        Choice("Rotation", p.rotation, listOf(-1 to "Automatic", 0 to "0°", 1 to "90°", 2 to "180°", 3 to "270°"), Modifier.weight(1f)) {
            change(p.copy(rotation = it))
        }
    }
    if (p.view != View.SYSTEM) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Fit", p.fill, listOf(false to "Keep proportions", true to "Stretch to fill"), Modifier.weight(1f)) { change(p.copy(fill = it)) }
        val shapes = listOf(0f to "Automatic", -1f to "Off", 16f / 9 to "Monitor is 16:9", 1.6f to "Monitor is 16:10", 64f / 27 to "Monitor is 21:9")
        Choice("Correct a stretched picture", shapes.minBy { abs(it.first - p.panelAspect) }.first, shapes, Modifier.weight(1f)) { change(p.copy(panelAspect = it)) }
        Spacer(Modifier.weight(1f))
    }
    m.wants?.let { Hint("This monitor prefers ${it.label}. A new resolution is undone after 20 seconds unless you keep it.") }
}

// --- Sound ---

@Composable
private fun Sound(p: Profile, change: (Profile) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Play sound on", p.audio,
            listOf(Audio.AUTO to "Automatic", Audio.MONITOR to "Monitor", Audio.HANDHELD to "Duo speakers or headphones"),
            Modifier.weight(1f)) { change(p.copy(audio = it)) }
        Spacer(Modifier.weight(1f))
    }
    Hint(when (p.audio) {
        Audio.AUTO -> "Android decides. That is usually the monitor."
        Audio.MONITOR -> "Games and media play on the monitor, even with headphones connected."
        Audio.HANDHELD -> "Games and media play on headphones if they are connected, otherwise on the Duo's speakers."
    })
    Hint("Stuttering in 3DS games? Keep Match a 60 Hz monitor on in Options. If that is not enough, turn off Enable V-Sync in Azahar's graphics settings.")
}

// --- Options ---

@Composable
private fun Options(s: State, send: ((IHelper) -> Unit) -> Unit) {
    Toggle("Apply automatically", "Use these settings again when a known monitor connects, also after a restart.", s.config.autoApply) { on ->
        send { it.setAutoApply(on) }
    }
    if (s.builtIn > 1) Toggle("Keep the 3DS bottom screen on the Duo",
        "Azahar moves it to the monitor. Duo Dock brings it back.", s.config.keepSecond) { on ->
        send { it.setKeepSecond(on) }
    }
    Toggle("Match a 60 Hz monitor",
        "Runs the Duo's screens at 60 Hz too, which can stop stutter in games. Goes back when you unplug.", s.config.matchRate) { on ->
        send { it.setMatchRate(on) }
    }
    Toggle("Sleep when the lid closes with a monitor",
        "Off: keep playing on the monitor with the lid closed. Without a monitor, closing the lid always sleeps.", s.config.lidSleep) { on ->
        send { it.setLidSleep(on) }
    }
    if (s.builtIn > 1) OutlinedButton({ send { it.turnOnBottom() } }) { Text("Turn on bottom screen") }
    RestoreDefaults { send { it.restoreDefaults() } }
    if (s.canReconnect) Troubleshooting(s, send)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Troubleshooting(s: State, send: ((IHelper) -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = !open }) { Text(if (open) "Hide troubleshooting" else "Troubleshooting") }
    if (!open) return
    var asking by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ send { it.reconnectMonitor() } }) { Text("Reconnect monitor") }
        OutlinedButton({ send { it.resetScreens() } }) { Text("Reset screens") }
        OutlinedButton({ asking = true }) { Text("Restart display service") }
    }
    Hint("Reset screens turns every screen off and on again, which takes about 20 seconds.")
    var driver by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { while (true) { driver = runCatching { HelperClient.helper?.driver }.getOrNull().orEmpty(); delay(1500) } }
    }
    SelectionContainer { Text(driver, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Restart display service?") },
        text = { Text("All apps close, so save your game first. The screens go dark for up to a minute. Wireless debugging may turn off.") },
        confirmButton = { Button({ asking = false; send { it.restartDisplays() } }) { Text("Restart") } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Toggle(title: String, hint: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); Hint(hint) }
        Switch(on, change)
    }
}

@Composable
private fun Notes(notes: List<String>) {
    if (notes.isNotEmpty()) Column { notes.forEach { Text(it, color = MaterialTheme.colorScheme.tertiary) } }
}

@Composable
private fun RestoreDefaults(restore: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    OutlinedButton({ asking = true }) { Text("Restore default display settings") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Restore default display settings?") },
        text = {
            Text("Resolution, rotation, mirroring and sound go back to the device's own automatic choice for every monitor, " +
                "and the bottom screen stays on. Duo Dock leaves monitors alone until you change something again. " +
                "If the picture is wrong afterwards, press Auto fix.")
        },
        confirmButton = { Button({ asking = false; restore() }) { Text("Restore") } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun HelperMissing(retry: () -> Unit) {
    val context = LocalContext.current
    Text("Can't change display settings yet", style = MaterialTheme.typography.headlineSmall)
    Text(
        if (HelperClient.hasFirmwareService) "The helper did not start."
        else "This device doesn't have the Retroid/AYN system service that Duo Dock uses. " +
            "Start the helper from a computer instead. It has to be started again after every restart."
    )
    val cmd = remember { HelperClient.adbCommand(context) }
    SelectionContainer { Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(retry) { Text("Try again") }
        OutlinedButton({
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", cmd))
        }) { Text("Copy command") }
    }
}

@Composable
private fun Confirm(stage: Engine.Stage, seconds: Int, keep: () -> Unit, undo: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (stage == Engine.Stage.SWITCHING) {
                Text("Switching… The monitor goes dark for a few seconds.", style = MaterialTheme.typography.titleMedium)
            } else {
                Column(Modifier.weight(1f)) {
                    Text("Is the picture on the monitor OK?", style = MaterialTheme.typography.titleMedium)
                    Text("Going back to the previous resolution in $seconds s.")
                }
                Button(keep) { Text("Keep") }
                OutlinedButton(undo) { Text("Undo") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A clear outline while focused, so the D-pad is usable. */
@Composable
private fun focusBorder(source: MutableInteractionSource): BorderStroke? {
    val focused by source.collectIsFocusedAsState()
    return if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null
}

@Composable
private fun Pick(label: String, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    FilterChip(selected, { if (!selected) onClick() }, { Text(label) }, interactionSource = source,
        border = focusBorder(source) ?: FilterChipDefaults.filterChipBorder(true, selected))
}

/** A labelled value that opens a list. */
@Composable
private fun <T> Choice(title: String, value: T, options: List<Pair<T, String>>, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val source = remember { MutableInteractionSource() }
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedCard({ open = true }, Modifier.fillMaxWidth(), interactionSource = source,
            border = focusBorder(source) ?: CardDefaults.outlinedCardBorder()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(options.find { it.first == value }?.second ?: "–", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("▾")
            }
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, label) ->
                DropdownMenuItem({ Text(label, color = if (v == value) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    { open = false; if (v != value) onPick(v) })
            }
        }
    }
}
