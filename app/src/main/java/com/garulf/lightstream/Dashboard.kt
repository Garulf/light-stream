package com.garulf.lightstream

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garulf.lightstream.sync.Phase
import com.garulf.lightstream.sync.Response
import com.garulf.lightstream.sync.SyncState
import com.garulf.lightstream.update.UpdateState

private val Ink = Color(0xff08101d)
private val Soft = Color(0xffb4b9ce)
private val White = Color(0xfffafaff)
private val Panel = Color(0xff222639)

@Composable
private fun Label(
    text: String,
    size: Int = 15,
    color: Color = White,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    lines: Int = Int.MAX_VALUE,
) = BasicText(
    text, modifier, style = TextStyle(color, size.sp, weight,
        lineHeight = (if (size >= 30) size * 1.1f else size * 1.37f).sp,
        letterSpacing = (if (size >= 30) -1.1 else 0.0).sp),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Control(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    primary: Boolean = false,
    search: Boolean = false,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)
    val fill = when {
        focus -> Mint
        primary -> Color(0xff235052)
        else -> Panel
    }
    val text = if (focus) Ink else if (enabled) White else Soft
    Row(
        modifier.height(44.dp).clip(shape).background(fill)
            .onFocusChanged { focus = it.isFocused }
            .clickable(role = Role.Button, enabled = enabled, onClick = action)
            .padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (search) {
            Canvas(Modifier.size(17.dp)) {
                drawCircle(text, size.width * .32f, Offset(size.width * .4f, size.height * .4f),
                    style = Stroke(1.8.dp.toPx()))
                drawLine(text, Offset(size.width * .65f, size.height * .65f),
                    Offset(size.width * .94f, size.height * .94f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            Spacer(Modifier.width(9.dp))
        }
        Label(title, 15, text, FontWeight.SemiBold, if (value != null) Modifier.weight(1f) else Modifier, 1)
        if (value != null) Label(value, 14, if (focus) Ink else Mint, FontWeight.Medium, lines = 1)
    }
}

@Composable
private fun Header(model: StreamModel, sync: SyncState) {
    val status = when (sync.phase) {
        Phase.LIVE -> "Syncing"
        Phase.STARTING -> "Starting"
        Phase.STOPPING -> "Stopping"
        Phase.IDLE -> when {
            model.area != null -> "Ready"
            model.paired -> "Paired"
            else -> "Not connected"
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            Mark(Modifier.size(33.dp))
            Spacer(Modifier.width(9.dp))
            Label("Light Stream", 20, weight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Tab.entries.forEach { tab ->
                var focus by remember { mutableStateOf(false) }
                val selected = tab == model.tab
                val shade = when {
                    focus -> White
                    selected -> Panel
                    else -> Color.Transparent
                }
                Box(
                    Modifier.clip(CircleShape).background(shade)
                        .onFocusChanged { focus = it.isFocused }
                        .clickable(enabled = model.busy == null, role = Role.Tab) { model.navigate(tab) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Label(tab.label, 14, if (focus) Ink else if (selected) White else Soft, FontWeight.Medium)
                }
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(if (model.paired || sync.phase != Phase.IDLE) Mint else Soft, CircleShape))
            Spacer(Modifier.width(9.dp))
            Label(status, 13, Soft, FontWeight.Medium)
        }
    }
}

@Composable
fun Dashboard(
    model: StreamModel,
    sync: SyncState,
    update: UpdateState,
    start: () -> Unit,
    stop: () -> Unit,
    check: () -> Unit,
    automatic: (Boolean) -> Unit,
    beta: (Boolean) -> Unit,
) {
    val first = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val initial = Modifier.focusRequester(first)
    val busy = model.busy
    val active = sync.phase != Phase.IDLE
    BackHandler(busy != null || model.tab != Tab.SYNC || model.setup != Setup.START, model::back)
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.linearGradient(
        listOf(Color(0xff0a1020), Color(0xff0b0c19), Color(0xff140e23)),
    ))) {
        val scale = minOf(constraints.maxWidth / 960f, constraints.maxHeight / 540f)
        CompositionLocalProvider(LocalDensity provides Density(scale)) {
            Box(Modifier.requiredSize(960.dp, 540.dp).align(Alignment.Center)) {
                Room(Modifier.align(Alignment.CenterEnd).offset(x = 10.dp).size(560.dp, 400.dp),
                    if (model.area == null) 1f else model.tuning.brightness / 100f)
                Column(Modifier.fillMaxSize().padding(horizontal = 52.dp, vertical = 30.dp)) {
                    Header(model, sync)
                    Box(Modifier.weight(1f).width(382.dp).padding(vertical = 15.dp), contentAlignment = Alignment.CenterStart) {
                        key(model.tab, model.setup, busy) {
                            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                when {
                                    model.tab == Tab.SYNC && active ->
                                        SyncControls(model, sync, initial, start, stop)
                                    busy != null -> {
                                        Heading(busy)
                                        Control("Cancel", initial, action = model::back)
                                    }
                                    model.tab == Tab.UPDATES -> {
                                        Heading("Updates")
                                        Label(update.status, 16, Soft)
                                        Control(if (update.busy) "Please wait" else update.action, initial,
                                            primary = true, enabled = !update.busy, action = check)
                                        Control("Automatic updates", Modifier.fillMaxWidth(),
                                            if (update.automatic) "On" else "Off", enabled = !update.busy) { automatic(!update.automatic) }
                                        Control("Release channel", Modifier.fillMaxWidth(),
                                            if (update.beta) "Beta" else "Stable", enabled = !update.busy) { beta(!update.beta) }
                                        Label("Checks every six hours. Android may ask you to confirm installation.", 13, Soft)
                                    }
                                    active -> {
                                        Heading("Hue Bridge")
                                        Label("Stop sync to change your bridge or Entertainment area.", 16, Soft)
                                        Control("Back to sync", initial) { model.navigate(Tab.SYNC) }
                                    }
                                    model.setup != Setup.START || !model.paired ->
                                        Pairing(model, initial)
                                    model.tab == Tab.BRIDGE || model.area == null -> {
                                        Heading("Hue Bridge")
                                        Label(model.address, 16, Soft)
                                        model.area?.let { Label(it.name + "  ·  " + it.channels.size + " channels", 16, Mint) }
                                        Control(if (model.area == null) "Refresh areas" else "Change area", initial,
                                            primary = true, action = model::refresh)
                                        Control("Forget bridge") { model.navigate(model.tab, Setup.FORGET) }
                                    }
                                    else -> SyncControls(model, sync, initial, start, stop)
                                }
                                val message = model.message ?: sync.error?.takeIf { model.tab == Tab.SYNC && !active }
                                if (message != null && busy == null) Label(message, 14, Color(0xffffc298), lines = 3)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        KeyHint("✥", "Navigate")
                        KeyHint("OK", "Select")
                        KeyHint("↶", "Back")
                        Spacer(Modifier.weight(1f))
                        Label("v${BuildConfig.VERSION_NAME}", 12, Soft)
                    }
                }
            }
        }
        LaunchedEffect(model.tab, model.setup, busy, active, update.busy && model.tab == Tab.UPDATES) {
            if (!update.busy || model.tab != Tab.UPDATES) {
                input.requestInputMode(InputMode.Keyboard)
                withFrameNanos { first.requestFocus() }
            }
        }
    }
}

@Composable
private fun KeyHint(symbol: String, label: String) {
    Box(Modifier.border(1.dp, Color(0xff606479), RoundedCornerShape(5.dp))
        .widthIn(min = 23.dp).height(20.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Label(symbol, if (symbol.length > 1) 10 else 13, Soft, FontWeight.Bold)
    }
    Spacer(Modifier.width(7.dp))
    Label(label, 12, Soft)
    Spacer(Modifier.width(21.dp))
}

@Composable
private fun Heading(text: String) = Label(text, 39, weight = FontWeight.Bold, lines = 2)

@Composable
private fun Pairing(model: StreamModel, initial: Modifier) {
    when (model.setup) {
        Setup.START -> {
            Heading("Connect your\nHue Bridge")
            Label("Sync your lights with the screen. Make sure your bridge and TV are on the same network.",
                16, Soft, modifier = Modifier.width(345.dp))
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Control("Find bridge", initial, primary = true, search = true, action = model::discover)
                Control("Enter IP address") { model.navigate(model.tab, Setup.MANUAL) }
            }
        }
        Setup.MANUAL -> AddressPad(initial, model::chooseAddress)
        Setup.FOUND -> {
            Heading("Select a bridge")
            model.found.forEachIndexed { index, address ->
                Control(address, if (index == 0) initial else Modifier) { model.chooseAddress(address) }
            }
        }
        Setup.LINK -> {
            Heading("Link your bridge")
            Label("Press the round button on the Hue Bridge at ${model.address}, then select Connect within 30 seconds.", 16, Soft)
            Control("Connect", initial, primary = true, action = model::pair)
            Control("Use another address") { model.navigate(model.tab, Setup.MANUAL) }
        }
        Setup.AREAS -> {
            Heading("Choose an area")
            Label("Light positions come from your Hue Entertainment area.", 16, Soft)
            model.areas.forEachIndexed { index, area ->
                Control(area.name, (if (index == 0) initial else Modifier).fillMaxWidth(),
                    value = "${area.channels.size} channels") { model.select(area) }
            }
        }
        Setup.FORGET -> {
            Heading("Forget bridge?")
            Label("This removes the pairing and area from this TV. You can pair again with the bridge button.", 16, Soft)
            Control("Keep bridge", initial, action = model::back)
            Control("Forget bridge", action = model::forget)
        }
    }
}

@Composable
private fun AddressPad(initial: Modifier, submit: (String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    val valid = address.split('.').let { parts ->
        parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString() == it }
    }
    Label("Bridge IP address", 24, weight = FontWeight.Bold)
    Label(address.ifEmpty { "192.168.1.10" }, 22, if (address.isEmpty()) Soft else Mint)
    for (row in listOf("123.", "4560", "789⌫")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (key in row) {
                Control(key.toString(), (if (key == '1') initial else Modifier).width(65.dp)) {
                    when {
                        key == '⌫' -> address = address.dropLast(1)
                        key == '.' && address.isNotEmpty() && address.last() != '.' && address.count { it == '.' } < 3 -> address += key
                        key.isDigit() && address.substringAfterLast('.').length < 3 -> address += key
                    }
                }
            }
        }
    }
    Control("Continue", enabled = valid, primary = true) { submit(address) }
}

@Composable
private fun SyncControls(model: StreamModel, sync: SyncState, initial: Modifier, start: () -> Unit, stop: () -> Unit) {
    val live = sync.phase != Phase.IDLE
    val tuning = model.tuning
    Heading(model.area?.name ?: "Light sync")
    Label(when (sync.phase) {
        Phase.IDLE -> "Share your screen to sync. Protected video and HDMI inputs may appear black."
        Phase.STARTING -> "Connecting to your Hue Bridge…"
        Phase.LIVE -> "Press Home and open a video or game. Return here to stop syncing."
        Phase.STOPPING -> "Disconnecting from your bridge…"
    }, 15, Soft)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Control(if (live) "Stop sync" else "Start sync", initial, primary = true, action = if (live) stop else start)
        if (!live) Control("Test lights", action = model::testLights)
    }
    fun brightness(step: Int) = model.tune(tuning.copy(brightness = (tuning.brightness + 5 * step).coerceIn(5, 100)))
    fun response(step: Int) {
        val choices = Response.entries
        model.tune(tuning.copy(response = choices[(tuning.response.ordinal + step + choices.size) % choices.size]))
    }
    Control("Brightness", Modifier.fillMaxWidth().adjust(::brightness), "‹   ${tuning.brightness}%   ›") {
        model.tune(tuning.copy(brightness = if (tuning.brightness == 100) 5 else tuning.brightness + 5))
    }
    Control("Response", Modifier.fillMaxWidth().adjust(::response), "‹   ${tuning.response.title}   ›") { response(1) }
}

private fun Modifier.adjust(change: (Int) -> Unit) = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (event.key) {
        Key.DirectionLeft -> change(-1)
        Key.DirectionRight -> change(1)
        else -> return@onPreviewKeyEvent false
    }
    true
}
