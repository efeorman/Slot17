package nl.slot17.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import nl.slot17.app.show
import nl.slot17.core.tr

/** One log as text. It is English and reads from the left, in every language. */
@Composable
fun LogTextPage(route: Route) {
    val m = LocalModel.current
    val kind = route.arg.substringBefore(':')
    val name = route.arg.substringAfter(':')
    if (kind == "recent") NeedsDetails()
    var loaded by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(route.arg) {
        when (kind) {
            "phone" -> loaded = m.phonePiLogs.firstOrNull { it.name == name }?.let { m.readPhonePiLog(it) } ?: ""
            "server" -> m.fetchServerLog(name) { loaded = it }
        }
    }
    val text = if (kind == "recent") m.logLines.takeLast(80).reversed().joinToString("\n") else loaded?.takeLast(60_000)
    Page(when (kind) { "recent" -> tr("Recent events"); "phone" -> tr("From the Pi"); else -> name }, route,
        intro = if (kind == "recent") tr("This phone, newest first, at most {n}.", "n" to 80) else "",
        info = { Words(tr("The last {n} characters are shown. Touch and hold to select.", "n" to 60_000), head = tr("About this view")) }) {
        Card17 {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                if (text == null) T(tr("Loading…"), 16, color = pal.t2) else SelectionContainer {
                    Text(text.ifEmpty { tr("(empty)") }.let { if (it.startsWith("Could not")) show(it) else it }, Modifier.fillMaxWidth(), color = pal.tx, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/** The same lines as at the top of the phone log and in a support package. */
@Composable
fun DiagnosticsPage(route: Route) {
    val m = LocalModel.current
    NeedsDetails()
    Page(tr("Diagnostics"), route, intro = tr("What the app knows right now."), info = {
        Words(tr("These lines go into the phone log and into a support package, so whoever helps you sees the same."), head = tr("What this is for"))
    }) { Group { for ((name, value) in m.diagnostics) fact(show(name), show(value)) } }
}
