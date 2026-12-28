package nl.slot17.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import nl.slot17.app.AppModel
import nl.slot17.app.BluetoothRoute
import nl.slot17.core.BeepStyle
import nl.slot17.core.BluetoothName
import nl.slot17.core.BluetoothWords
import nl.slot17.core.Fmt
import nl.slot17.core.MeterColour
import nl.slot17.core.SoundKind
import nl.slot17.core.StandbySound

const val GITHUB = "https://github.com/efeorman/Slot17"
const val DISCORD = "https://discord.gg/rSFPWSWNfh"
const val WEBSITE = "https://slot17.cloud"

fun open(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun SettingsScreen(model: AppModel, editLink: () -> Unit) {
    val context = LocalContext.current
    val s = model.settings
    var confirmRemove by remember { mutableStateOf(false) }
    Screen {
        ScreenTitle("Settings")
        Card("Connection") {
            LabelledRow("Server", model.linkHost.ifEmpty { "Not set" })
            ActionButton(if (model.hasLink) "Change the private link" else "Add your private link", editLink,
                tint = if (model.hasLink) C.raised else C.blue, foreground = if (model.hasLink) C.text else Color.Black)
            if (model.hasLink) ActionButton("Remove the link from this phone", { confirmRemove = true }, foreground = C.red)
            Hint(if (!model.hasLink || model.linkIsHttps) "The link works with your own server or a hosted one. An https link is encrypted all the way."
                else "This server uses plain HTTP, so the link and everything sent to it, including power off, is not encrypted.")
        }
        Card("Quiet mode") {
            ToggleRow("Quiet mode", s.quiet) { v -> model.updateSettings { it.copy(quiet = v) } }
            Hint("For busy roads. Chimes only from ${Fmt.fixed(max(s.red, s.quietRed), 0)} dB and at most one per " +
                "${Fmt.fixed(max(s.anyGap, s.quietGap), 0)} s. Urgent beeps (${Fmt.fixed(s.urgentLevel, 0)} dB and up) stay exactly the same. It may miss or delay a useful chime.")
        }
        Card("Sound") {
            ToggleRow("Sound", s.sound) { v -> model.updateSettings { it.copy(sound = v) } }
            ToggleRow("Urgent beep from ${Fmt.fixed(s.urgentLevel, 0)} dB", s.urgent) { v -> model.updateSettings { it.copy(urgent = v) } }
            Hint("Strong signal only. Not police, not a distance, and a quiet radio gives no beep.")
            ToggleRow("Sound for aircraft", s.aircraftSound) { v -> model.updateSettings { it.copy(aircraftSound = v) } }
            Row(verticalAlignment = Alignment.Top) {
                Icon(AircraftIcon, null, tint = C.blue, modifier = Modifier.padding(end = 6.dp).size(15.dp))
                Hint("Police and ambulance helicopters in the air use their own channels, L190 to L199, and show with this mark. Off: they still show, without a sound. A helicopter low over the road uses the normal channels.")
            }
            Text("Sound for radios on standby", color = C.text, fontSize = 16.sp)
            Segmented(StandbySound.entries.map { it to it.title }, s.standbySound) { v -> model.updateSettings { it.copy(standbySound = v) } }
            Hint("A radio that is switched on but not talking sends a short pulse every 4 seconds; a strong one shows in violet. Very close: a double pip when one is very strong (50 dB). Strong new radio: also a soft pip when a strong one appears. Each at most once a minute per channel. Off: they only show. Not police by themselves, and not a distance.")
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Volume", color = C.text, fontSize = 16.sp)
                    Text("${(s.volume * 100).toInt()}%", color = C.dim, fontSize = 15.sp)
                }
                androidx.compose.material3.Slider(s.volume.toFloat(), { v -> model.updateSettings { it.copy(volume = (kotlin.math.round(v * 20) / 20.0).coerceIn(0.1, 1.0)) } },
                    valueRange = 0.1f..1f, colors = androidx.compose.material3.SliderDefaults.colors(activeTrackColor = C.green, thumbColor = Color.White))
            }
            Text("With music playing", color = C.text, fontSize = 16.sp)
            Segmented(BeepStyle.entries.map { it to it.title }, s.beepStyle) { v -> model.updateSettings { it.copy(beepStyle = v) } }
            Hint(when (s.beepStyle) {
                BeepStyle.MIX -> "The beep plays on top of the music. Nothing is turned down."
                BeepStyle.DUCK -> "The music dips for the beep, which adds about a quarter of a second."
                BeepStyle.PROMPT -> "Like a navigation voice. The music dips and spoken audio may pause. Some cars handle this differently."
            })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Test beep", { model.test(SoundKind.URGENT) }, modifier = Modifier.weight(1f))
                ActionButton("Test chime", { model.test(SoundKind.CHIME) }, modifier = Modifier.weight(1f))
                ActionButton("Warning", { model.test(SoundKind.LINK_LOST) }, modifier = Modifier.weight(1f))
            }
            if (model.soundTest.isNotEmpty()) Text(model.soundTest, color = if (model.soundTestOK) C.dim else C.red, fontSize = 13.sp)
            Text(model.soundLine, color = if (model.soundOK) C.dim else C.red, fontSize = 13.sp)
            Hint("Sounds use the media volume and follow the phone's audio to the car, like a navigation app.")
        }
        Card("Levels") {
            LevelSlider("Red (sound) from", s.red, 10f..45f) { v -> model.updateSettings { it.copy(red = v) } }
            LevelSlider("Yellow from", s.yellow, 6f..40f) { v -> model.updateSettings { it.copy(yellow = v) } }
            ToggleRow("Repeat needed", s.repeatNeeded) { v -> model.updateSettings { it.copy(repeatNeeded = v) } }
            Hint("Chime only if a channel matched twice in a minute. Fewer chimes, but a vehicle that transmits once stays silent. It is not a distance test.")
            Rule()
            MeterLegend(model)
        }
        Card("Behaviour") {
            ToggleRow("Warn when the link is lost", s.linkLostTone) { v -> model.updateSettings { it.copy(linkLostTone = v) } }
            Hint("One tone after ${Fmt.fixed(s.linkLostAfter, 0)} seconds without the car, so silence is not mistaken for nothing nearby.")
            ToggleRow("Warn when the receiver hears nothing", s.antennaWarning) { v -> model.updateSettings { it.copy(antennaWarning = v) } }
            ToggleRow("Keep the screen on in the dashboard", s.keepScreenOn) { v -> model.updateSettings { it.copy(keepScreenOn = v) } }
            Text("Sleep when closed and no car data", color = C.text, fontSize = 16.sp)
            Segmented(listOf(15 to "15 min", 30 to "30 min", 120 to "2 h", 0 to "Never"), s.autoSleepMinutes) { v ->
                model.updateSettings { it.copy(autoSleepMinutes = v) }
            }
            Hint("Saves battery after parking. Once asleep, open the app to listen again.")
            ToggleRow("Demo mode (fake data)", model.demo) { model.switchDemo(it) }
        }
        Card("Running in the background") {
            LabelledRow("Listening service", if (model.serviceRunning) "Running" else "Stopped")
            LabelledRow("Battery optimisation", if (model.ignoringBatteryOptimisation) "Off for Slot17" else "On")
            if (!model.ignoringBatteryOptimisation) ActionButton("Let Slot17 run in the background", { askBatteryExemption(context) })
            Hint("Slot17 keeps a notice while it listens, so Android does not stop it with the screen off. Some phones (Samsung, Xiaomi, Huawei) also need battery optimisation off for Slot17.")
        }
        Card("Ongoing notice") {
            ToggleRow("Show the strongest channel and the last beep", s.liveActivity) { v -> model.updateSettings { it.copy(liveActivity = v) } }
            Hint("In the notification shade and on the lock screen, with Saw police, Saw nothing and Mute buttons. On Android 16 it can show as a Live Update.")
        }
        Card("Android Auto") {
            ToggleRow("Show urgent beeps on the car screen", s.carMessages) { v -> model.updateSettings { it.copy(carMessages = v) } }
            Hint("An urgent beep becomes a message from Slot17, which Android Auto shows and reads out, at most one every 30 seconds and only while Android Auto is connected. Reply police, ambulance, fire or nothing to mark what you saw.")
            Hint("Slot17 isn't from Google Play, so Android Auto only shows it with Unknown sources on: in the Android Auto settings on your phone, tap Version 10 times, then open Developer settings from the menu and tick Unknown sources.")
        }
        Card("Fault messages") {
            ToggleRow("Show faults as notifications from this app", s.faultNotices) { v -> model.updateSettings { it.copy(faultNotices = v) } }
            if (s.faultNotices) LabelledRow("Android permission", model.noticePermission)
            Hint("The faults Pushover sends: detector degraded, receiver hears nothing, detector stopped, and once when all is well again. Only while this app listens.")
            Rule()
            ToggleRow("Pushover messages from the car computer", model.pushoverShown,
                enabled = model.pushoverUnavailable == null && !model.pushoverAction.busy) { model.setPushover(it) }
            model.pushoverOnCar?.let { LabelledRow("On the car computer", if (it.configured == false) "Pushover not set up" else if (it.pushover) "On" else "Off") }
            ActionNote(model.pushoverAction)
            model.pushoverUnavailable?.let { Hint(it) }
            Hint("Off stops every Pushover message from the car, faults included; switch the notifications above on first so you still hear about faults. A change made while the car is off waits up to a day and applies at the next drive.")
        }
        BluetoothCard(model.bluetooth, model.nowMs)
        Card("Location") {
            ToggleRow("Record where alerts and sightings happen", s.recordLocation) { v -> model.updateSettings { it.copy(recordLocation = v) } }
            LabelledRow("Status", model.locationStatus)
            Hint("Stays on this phone, and goes to your own server with sightings and drive data. Used only to learn which roads and distances the alerts come with. It never changes when a sound plays.")
        }
        Card("Settings from the server") {
            LabelledRow("In use", model.configStatus)
            if (s.overrides.isNotEmpty()) {
                LabelledRow("Your own changes", s.overrides.sorted().joinToString(", "))
                ActionButton("Use the server settings again", model::useServerSettings)
            }
            ActionButton("Check for new settings", model::fetchConfig, icon = Icons.Filled.Refresh, enabled = model.hasLink && !model.demo)
            Hint("Sounds, levels, timings and messages can be changed on the server without a new app. Anything you change here stays yours.")
        }
        Card("About") {
            LabelledRow("Version", AppModel.version)
            model.release?.let { r ->
                val newer = model.appUpdate
                if (newer != null) {
                    Text("App $newer is available", color = C.green, fontSize = 15.sp)
                    ActionButton("Download and install $newer", model::installUpdate, enabled = !model.demo)
                    model.updateState?.let { Hint(it) }
                    Hint("Android asks you to confirm. It installs over this app, so your settings stay.")
                } else r.android?.let { LabelledRow("Newest release", "app $it, software ${r.software}") }
                r.url?.let { url -> ActionButton("Open the release on GitHub", { open(context, url) }, icon = Icons.Filled.Public) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Website", { open(context, WEBSITE) }, modifier = Modifier.weight(1f))
                ActionButton("GitHub", { open(context, GITHUB) }, modifier = Modifier.weight(1f))
                ActionButton("Discord", { open(context, DISCORD) }, modifier = Modifier.weight(1f))
            }
            Hint("This app reports that a TETRA radio transmitted. It cannot identify a radio or vehicle or measure distance, and a silent vehicle is invisible.")
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false }, containerColor = C.panel,
        title = { Text("Remove the private link?") },
        confirmButton = { TextButton({ model.removeLink(); confirmRemove = false }) { Text("Remove", color = C.red) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } })
}

@SuppressLint("BatteryLife")
private fun askBatteryExemption(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** What the meter colours mean, from the current levels and the server's colours and words. */
@Composable
private fun MeterLegend(model: AppModel) {
    val s = model.settings
    val style = model.style
    Text("METER COLOURS", color = C.dim, fontSize = 12.sp)
    @Composable fun row(colour: Color, text: String, outline: Boolean = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val box = Modifier.size(22.dp, 14.dp).background(colour, RoundedCornerShape(4.dp))
            Box(if (outline) box.border(2.dp, C.hex(style.strongOutline) ?: Color.White, RoundedCornerShape(4.dp)) else box)
            Text(text, color = C.text, fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp))
        }
    }
    row(C.meter(MeterColour.WEAK, style), "Heard, weak (below ${Fmt.fixed(s.yellow, 0)} dB)")
    row(C.meter(MeterColour.YELLOW, style), "Heard, silent (${Fmt.fixed(s.yellow, 0)}–${Fmt.fixed(s.effectiveRed, 0)} dB)")
    row(C.meter(MeterColour.RED, style), "Chime level (${Fmt.fixed(s.effectiveRed, 0)} dB and up)")
    row(C.meter(MeterColour.RED, style), "${style.strongBadge}: urgent beep level (${Fmt.fixed(s.urgentLevel, 0)} dB and up)", outline = true)
    Hint("Colours show what the app does with a signal, not how far away it is or what kind of vehicle. The bar is full only at the urgent level.")
}

@Composable
fun LinkDialog(model: AppModel, close: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, containerColor = C.panel, title = { Text("Private link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Paste the private link you open the web dashboard with, from your own server or a hosted one. It stays on this phone.",
                    color = C.dim, fontSize = 14.sp)
                OutlinedTextField(text, { text = it }, placeholder = { Text("https://…/?key=…") }, minLines = 2,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                ActionButton("Paste", {
                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                    text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString() ?: text
                }, icon = Icons.Filled.ContentPaste)
                if (problem.isNotEmpty()) Text(problem, color = C.red, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton({ model.setLink(text)?.let { problem = it } ?: close() }) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}


/**
 * The Bluetooth route (1.4.0): the car computer's switch and name, this phone's link to it, and which route brought
 * matches first. [nowMs] is read so the "last frame" line moves on by itself.
 */
@Composable
internal fun BluetoothCard(bt: BluetoothRoute, @Suppress("UNUSED_PARAMETER") nowMs: Long) {
    val context = LocalContext.current
    // One launcher per attempt, so the answer of a list that closes late is not taken for the next one's.
    val attempt = bt.attempt
    val chooser = key(attempt) {
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            bt.chooserResult(attempt, result.resultCode == Activity.RESULT_OK, result.data)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) bt.startPairing() else bt.permissionRefused()
    }
    val activity = LocalActivity.current
    LaunchedEffect(bt.wantsChooser, activity) {
        if (bt.wantsChooser) activity?.let { bt.openChooser(it) }
    }
    LaunchedEffect(bt.chooser) {
        bt.chooser?.let {
            bt.chooser = null
            chooser.launch(IntentSenderRequest.Builder(it).build())
        }
    }
    var name by remember { mutableStateOf("") }
    var nameProblem by remember { mutableStateOf<String?>(null) }
    var typedCode by remember { mutableStateOf("") }
    var codeProblem by remember { mutableStateOf<String?>(null) }
    var confirmNewCode by remember { mutableStateOf(false) }
    val setUp = {
        val asked = Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (asked) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) else bt.startPairing()
    }
    Card("Bluetooth to the car computer") {
        Hint("Everything also comes straight from the car computer over Bluetooth: alerts, its state, the Pi screen. With this phone connected, sightings, stop, power off, the Pi log and the other actions go over Bluetooth too, so it all works without internet. Switching Bluetooth on and support packages go through the server; without a server, set Bluetooth up with a pairing code, below.")
        ToggleRow("Bluetooth on the car computer", bt.shownOn,
            enabled = (bt.unavailable == null || bt.overBluetooth) && !bt.carAction.busy) { bt.setOnCar(it) }
        LabelledRow("On the car computer", BluetoothWords.car(bt.onCar))
        bt.onCarIsOld?.let { Hint(it) }
        if (bt.onCar?.phonesPair == true) {
            Hint("This car computer makes phones confirm a pairing at every connection. Run the installer once more on it " +
                "(bash setup.sh car --bluetooth) and it stops; then unpair \"${bt.onCar?.name ?: "Slot17"}\" in Android's Bluetooth settings.", C.red)
        }
        bt.onCar?.name?.let { LabelledRow("Name phones show", it) }
        OutlinedTextField(value = name, onValueChange = { name = it.take(BluetoothName.MAX); nameProblem = null },
            label = { Text("New name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        ActionButton("Rename", onClick = {
            nameProblem = bt.rename(name)
            if (nameProblem == null) name = ""
        }, enabled = (bt.unavailable == null || bt.overBluetooth) && name.isNotBlank() && !bt.carAction.busy)
        nameProblem?.let { Hint(it, C.red) }
        ActionNote(bt.carAction)
        bt.unavailable?.let { Hint(it) }
        Rule()
        LabelledRow("This phone", bt.phoneText)
        if (bt.paired) ToggleRow("Use Bluetooth on this phone", bt.phone.use) { bt.setUse(it) }
        ActionButton(if (bt.paired) "Set up again" else "Set up", onClick = setUp,
            enabled = bt.setUpUnavailable == null && !bt.pairing.busy)
        if (bt.paired) ActionButton("Remove from this phone", onClick = { bt.remove() })
        ActionNote(bt.pairing)
        Rule()
        Text("Without a server", color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Hint("This phone and the car computer share a key made from a pairing code. Make one here and write it in slot17.txt on the car computer's card (bluetooth_code=) before its first start, or type it at the setup's question (bash ~/Slot17/setup.sh car --bluetooth). Or type in the code the car computer's setup showed. The code never goes over the air; a new code replaces this phone's key, so the car computer then needs it too.")
        bt.phone.code?.let { code ->
            Text(code, color = C.text, fontSize = 18.sp, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Copy", onClick = {
                    val clip = ClipData.newPlainText("Slot17 pairing code", code)
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                }, modifier = Modifier.weight(1f))
                ActionButton("Share", onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, code)
                    context.startActivity(Intent.createChooser(send, "Share the pairing code"))
                }, modifier = Modifier.weight(1f))
            }
        }
        ActionButton(if (bt.phone.code == null) "Make a pairing code" else "Make a new pairing code",
            onClick = { if (bt.phone.code != null || bt.paired) confirmNewCode = true else bt.makeCode() }, enabled = !bt.pairing.busy)
        if (confirmNewCode) AlertDialog(onDismissRequest = { confirmNewCode = false }, containerColor = C.panel,
            title = { Text("Make a new pairing code?") },
            text = { Text("This phone's key is replaced. The car computer and any other phone then need the new code.") },
            confirmButton = { TextButton({ bt.makeCode(); confirmNewCode = false }) { Text("Make a new code", color = C.red) } },
            dismissButton = { TextButton({ confirmNewCode = false }) { Text("Cancel") } })
        OutlinedTextField(value = typedCode, onValueChange = { typedCode = it.take(64); codeProblem = null },
            label = { Text("Code from the car computer") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
        ActionButton("Use the code", onClick = {
            codeProblem = bt.useCode(typedCode)
            if (codeProblem == null) {
                typedCode = ""
                setUp()
            }
        }, enabled = typedCode.isNotBlank() && !bt.pairing.busy)
        codeProblem?.let { Hint(it, C.red) }
        val s = bt.stats
        if (s.bluetoothFirst + s.serverFirst + s.bluetoothOnly > 0) {
            Rule()
            LabelledRow("First over Bluetooth", "${s.bluetoothFirst}")
            LabelledRow("First over the server", "${s.serverFirst}")
            s.medianLead?.let { LabelledRow("Bluetooth ahead by", "%.2f s, median".format(it)) }
            LabelledRow("Only over Bluetooth", "${s.bluetoothOnly}")
        }
        Hint("Setting up needs the car computer on and nearby, and Location on while Android looks for it. Android asks once to allow Nearby devices. The car computer's key comes through the server once, or from a pairing code without one, never over Bluetooth; after that, setting up again needs no internet.")
    }
}
