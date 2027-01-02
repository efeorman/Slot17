package nl.slot17.app.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.slot17.app.BluetoothRoute
import nl.slot17.app.FirstStart
import nl.slot17.app.Tab
import nl.slot17.app.show
import nl.slot17.core.BluetoothName
import nl.slot17.core.BluetoothWords
import nl.slot17.core.Level
import nl.slot17.core.ServerLink
import nl.slot17.core.tr

/** The first page while the phone has no way to a Pi yet. */
@Composable
fun WelcomePage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    Page("Slot17", route, root = true, intro = tr("The Pi detects TETRA signals. Slot17 shows their strength and may play a sound."), info = {
        Words(tr("Bluetooth goes straight from the Pi to this phone and needs the pairing code. A private link goes through your own server and needs the link from its setup page."),
            tr("You can add the other way later. Android asks once at the first start whether Slot17 may show notifications; every other permission is asked only at the moment it is needed."),
            head = tr("Two ways to connect"))
        Group { nav(tr("What Slot17 cannot tell you")) { nav.push("limits") } }
    }, art = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Mascot(Modifier.size(120.dp)) } }) {
        Group(tr("Connect to your Pi")) {
            nav(tr("Pair with Bluetooth"), sub = tr("Straight from the Pi, without internet"), icon = "bt") { nav.push("bt") }
            nav(tr("Use a private link"), sub = tr("Through your own server"), icon = "link") { nav.push("link") }
        }
        Buttons(tr("Sample signals. No Pi and no permission needed.")) { Btn(tr("Try the demo"), icon = "demo") { startDemo(nav, m) } }
        Group { nav(tr("Language"), nl.slot17.app.Lang.current.name) { nav.push("language") } }
    }
}

fun startDemo(nav: Nav, m: nl.slot17.app.AppModel) {
    m.switchDemo(true)
    nav.stacks.clear()
    nav.hideToast()
    m.selectTab(Tab.LIVE)
}

/**
 * Everything pairing needs from Android: the question for nearby devices, and Android's own list of what it found.
 * Returns the function that starts it.
 */
@Composable
internal fun rememberPairing(bt: BluetoothRoute): () -> Unit {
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
    LaunchedEffect(bt.wantsChooser, activity) { if (bt.wantsChooser) activity?.let { bt.openChooser(it) } }
    LaunchedEffect(bt.chooser) {
        bt.chooser?.let {
            bt.chooser = null
            chooser.launch(IntentSenderRequest.Builder(it).build())
        }
    }
    return {
        val ask = Build.VERSION.SDK_INT >= 31 && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (ask) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) else bt.startPairing()
    }
}

@Composable
fun PairPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val bt = m.bluetooth
    val start = rememberPairing(bt)
    var typed by remember { mutableStateOf("") }              // a key: never in what Android keeps of the page
    var problem by remember { mutableStateOf("") }
    val busy = bt.pairing.busy
    val ready = typed.isNotBlank() || bt.setUpUnavailable == null
    Page(tr("Pair with Bluetooth"), route, main = PageButton(if (busy) tr("Pairing…") else if (bt.paired) tr("Pair again") else tr("Pair"), ready && !busy && !m.demo) {
        val wrong = if (typed.isBlank()) null else bt.useCode(typed)
        if (wrong != null) problem = show(wrong) else { typed = ""; start() }
    }, info = {
        Words(tr("The Pi’s setup shows the code at the end. It is also the line bluetooth_code= in slot17.txt on the Pi’s card."),
            tr("A code is 27 letters and digits in groups of four. You can paste the whole line from slot17.txt; spaces and dashes do not matter."), head = tr("Where the code comes from"))
        Words(tr("Making a code replaces this phone’s key, so a current pairing ends. Write the new code in slot17.txt before the Pi’s first start, or type it when the Pi’s setup asks. The code never goes over the air."),
            head = tr("A code made on this phone"))
        Words(tr("Pairing needs the Pi switched on and nearby. Android asks for “Nearby devices”, and on some phones for Location to be on while it searches. Slot17 does not use your position for this."),
            tr("A copied code is marked as sensitive, so Android hides it in the clipboard preview."), head = tr("Good to know"))
    }) {
        if (m.demo) ActionLine(nl.slot17.app.ActionState(text = tr("Not in the demo"), level = Level.WARN))
        val text = bt.pairing.text
        val refused = Build.VERSION.SDK_INT >= 31 && bt.pairing.level == Level.BAD && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        val locationOff = remember(m.nowMs) { context.getSystemService(LocationManager::class.java)?.let { Build.VERSION.SDK_INT >= 28 && !it.isLocationEnabled } ?: false }
        when {
            refused -> Notice(Level.WARN, "warn", tr("Bluetooth is not allowed"), tr("Without it Slot17 cannot find the Pi. The private link and the demo still work."),
                button = tr("Allow in Android settings"), modifier = Modifier.padding(bottom = 24.dp)) { openAppSettings(context) }
            text == BluetoothRoute.NOT_FOUND && locationOff -> Notice(Level.WARN, "pin", tr("Location is switched off"),
                tr("Android only searches for nearby devices while Location is on. Slot17 does not use your position for this."), button = tr("Switch Location on"), modifier = Modifier.padding(bottom = 24.dp)) {
                runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }
            text.isNotEmpty() -> ActionLine(bt.pairing)
            bt.paired -> Notice(Level.IDLE, "ok", tr("Paired with {name}", "name" to (bt.onCar?.name ?: "Slot17")), tr("The phone connects by itself when the Pi is on."), modifier = Modifier.padding(bottom = 24.dp))
        }
        Field(tr("Code from the Pi"), typed, problem = problem, hint = "XXXX-XXXX-XXXX-…", mono = true,
            keys = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Password, autoCorrectEnabled = false)) { typed = it.take(64); problem = "" }
        Words(tr("Shown at the end of the Pi’s setup."))
        if (m.hasLink && !bt.paired) Group(tr("Without a code")) {
            act(tr("Get the first key through your server"), bt.setUpUnavailable?.let { show(it) } ?: "", "server", enabled = bt.setUpUnavailable == null && !busy && !m.demo) { start() }
        }
        val code = bt.phone.code
        Group(tr("No code yet?"), footer = if (code != null) tr("Write it on the Pi, then pair with it here.") else "") {
            if (code != null) {
                item { SelectionContainer(Modifier.padding(16.dp)) { Text(code, color = pal.tx, fontSize = 20.sp, lineHeight = 30.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) } }
                act(tr("Copy"), icon = "copy") { copySecret(context, code); nav.say(tr("Copied.")) }
                act(tr("Share…"), icon = "share") { shareText(context, "bluetooth_code=$code", tr("Share the pairing code")) }
            }
            act(if (code == null) tr("Make a code on this phone") else tr("Make a new code"), icon = "plus", enabled = !busy && !m.demo) {
                if (code == null && !bt.paired) bt.makeCode()
                else nav.ask(tr("Make a new pairing code?"), tr("This phone’s key is replaced, so a current pairing ends. The Pi and any other phone then need the new code too."), DialogButton(tr("Cancel")),
                    DialogButton(tr("Make a new code"), danger = true) { bt.makeCode() })
            }
        }
    }
}

private fun copySecret(context: Context, code: String) {
    val clip = ClipData.newPlainText("Slot17 pairing code", code)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

fun shareText(context: Context, text: String, title: String) {
    runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title)) }
}

@Composable
fun BluetoothPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val bt = m.bluetooth
    var name by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    Page(tr("Bluetooth"), route, info = {
        Words(tr("Readings, notes, logs and Pi commands, also without internet. Switching Bluetooth on the Pi on for the first time goes through the server."), head = tr("What goes over Bluetooth"))
        Words(tr("1 to 20 characters: letters, digits, spaces, dot, underscore and dash, starting with a letter or digit."), head = tr("The name"))
        Words(tr("Older Pi software asks to confirm a code at every connection. Run the Pi’s setup once more with Bluetooth, forget the Pi in the phone’s Bluetooth settings, and pair again here."), head = tr("If pairing keeps asking"))
    }) {
        val (level, text) = bluetoothState(m)
        if (bt.onCar?.phonesPair == true) Notice(Level.WARN, "warn", tr("The Pi asks to confirm every connection"),
            tr("Older Pi software asks to confirm a code at every connection. Run the Pi’s setup once more with Bluetooth, forget the Pi in the phone’s Bluetooth settings, and pair again here."), modifier = Modifier.padding(bottom = 24.dp))
        Group {
            check(level, tr("This phone and the Pi"), text)
            fact(tr("On the Pi"), show(BluetoothWords.car(bt.onCar)), bt.onCarIsOld?.let { show(it) } ?: "")
            if (bt.paired) fact(tr("Last answer"), show(bt.phoneText))
        }
        val blocked = if (bt.overBluetooth && !m.demo) null else bt.unavailable
        Group(footer = blocked?.let { show(it) } ?: "") {
            if (bt.paired) switch(tr("Use Bluetooth on this phone"), bt.phone.use, tr("Off: only the private link is used"), enabled = !m.demo) { bt.setUse(it) }
            switch(tr("Bluetooth on the Pi"), bt.shownOn, if (bt.carAction.busy) tr("Waiting for the Pi…") else tr("The Pi’s own switch"), enabled = blocked == null && !bt.carAction.busy) { on ->
                if (!on && !m.hasLink) nav.ask(tr("Switch Bluetooth on the Pi off?"), tr("This is the only route to the Pi. Without a server it cannot be switched on again from this phone."), DialogButton(tr("Cancel")),
                    DialogButton(tr("Switch off"), danger = true) { bt.setOnCar(false) })
                else bt.setOnCar(on)
            }
        }
        ActionLine(bt.carAction)
        Field(tr("Name phones show"), name, problem = problem, hint = bt.onCar?.name ?: "Slot17") { name = it.take(BluetoothName.MAX); problem = "" }
        Buttons { Btn(tr("Rename"), enabled = blocked == null && name.isNotBlank() && !bt.carAction.busy) { problem = bt.rename(name)?.let { show(it) } ?: ""; if (problem.isEmpty()) name = "" } }
        Group { nav(if (bt.paired) tr("Pairing code, or pair again") else tr("Pair with Bluetooth")) { nav.push("bt") } }
        if (bt.paired) Buttons { Btn(tr("Remove this Pi from the phone"), kind = Kind.DANGER, enabled = !m.demo) {
            nav.ask(tr("Remove {name}?", "name" to (bt.onCar?.name ?: "Slot17")), tr("This phone forgets the Pi. Other phones stay paired.") + " " +
                if (m.hasLink) tr("The private link keeps the app connected.") else tr("This is the only route to the Pi, so the app goes back to the first screen."),
                DialogButton(tr("Cancel")), DialogButton(tr("Remove"), danger = true) { bt.remove(); nav.say(tr("The Pi is removed from this phone.")) })
        } }
    }
}

@Composable
fun LinkPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }               // a key: never in what Android keeps of the page
    var problem by remember { mutableStateOf("") }
    val typed = ServerLink.parse(text)
    Page(tr("Private link"), route, main = PageButton(tr("Check and save"), text.isNotBlank()) {
        val first = !m.linked
        val wrong = m.setLink(text)
        if (wrong != null) problem = tr("This is not a private link. It looks like https://your-server/?key=… with a key of at least 8 characters.")
        else { text = ""; if (m.demo) m.switchDemo(false); if (!first) nav.back(); nav.say(tr("Private link saved. The first answer of the server shows on Live.")) }
    }, info = {
        Words(tr("The link is on your server’s setup page, and it is the address you open the web page with. It looks like https://your-server/?key=… A hosted server and your own give you the same kind of link."), head = tr("Where to find it"))
        Words(tr("On this phone only."), tr("With plain HTTP everything sent to the server, power off included, is not encrypted."), head = tr("Where it is kept"))
        Words(tr("You can use Bluetooth and a private link together. The app takes whichever answers first, and stays live when one of them fails."), head = tr("Both together"))
    }) {
        if (m.hasLink) Group(tr("In use")) {
            fact(tr("Server"), m.linkHost)
            val ok = m.chain.firstOrNull { it.id == "server" }?.level == Level.OK
            if (m.demo) fact(tr("Answer"), tr("Not in the demo"))
            else check(if (ok) Level.OK else Level.BAD, tr("Answer"), if (m.headline.title == "Link not accepted") tr("Link not accepted") else if (ok) tr("Answers") else tr("No answer"))
            if (!m.linkIsHttps) check(Level.WARN, tr("Encryption"), tr("None (plain HTTP)"))
        }
        Field(if (m.hasLink) tr("New link") else tr("Link from your server"), text, problem = problem, hint = "https://…/?key=…", lines = 2,
            keys = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)) { text = it.trim().take(500); problem = "" }
        if (typed != null && !typed.base.startsWith("https")) ActionLine(nl.slot17.app.ActionState(text = tr("Plain HTTP: not encrypted"), level = Level.WARN))
        Buttons(tr("It holds a key: treat it like a password.")) { Btn(tr("Paste"), icon = "copy") {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.let { text = it.take(500); problem = "" }
        } }
        if (m.hasLink) Buttons { Btn(tr("Remove the link from this phone"), kind = Kind.DANGER) {
            nav.ask(tr("Remove the private link?"), tr("It is removed from this phone only. The server and the Pi keep working.") + " " +
                if (m.bluetooth.paired) tr("Bluetooth keeps the app connected.") else tr("This is the only route to the Pi, so the app goes back to the first screen."),
                DialogButton(tr("Cancel")), DialogButton(tr("Remove"), danger = true) { m.removeLink(); if (m.linked) nav.back(); nav.say(tr("Private link removed from this phone.")) })
        } }
    }
}

fun openAppSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
