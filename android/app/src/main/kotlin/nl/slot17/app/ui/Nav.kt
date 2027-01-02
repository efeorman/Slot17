package nl.slot17.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import nl.slot17.app.AppModel
import nl.slot17.app.Tab

/** A page on top of a tab's first page, with what it is about. */
data class Route(val id: String, val arg: String = "")

class DialogButton(val label: String, val danger: Boolean = false, val primary: Boolean = false, val tap: () -> Unit = {})
class DialogSpec(val title: String, val text: String, val buttons: List<DialogButton>)
class SheetSpec(val title: String, val content: @Composable () -> Unit)
class Toast(val text: String, val undo: (() -> Unit)?, val number: Int)

/** Where the person is: a stack of pages per tab, and the sheet, question and short message over them. */
class Nav(val model: AppModel) {
    val stacks = mutableStateMapOf<Tab, List<Route>>()
    var sheet by mutableStateOf<SheetSpec?>(null)
    var dialog by mutableStateOf<DialogSpec?>(null)
    var toast by mutableStateOf<Toast?>(null)
        private set
    private var toasts = 0
    /** The support package being put together. */
    val help = HelpDraft()
    /** How often a language was picked on the first page. */
    val picks = mutableIntStateOf(0)
    /** History: the notes instead of the sounds, and only what made a sound. */
    var historyNotes by mutableStateOf(false)
    var historySounded by mutableStateOf(false)
    private val scrolls = HashMap<String, ScrollState>()
    private val lists = HashMap<String, LazyListState>()

    val stack: List<Route> get() = stacks[model.tab] ?: emptyList()
    val top: Route? get() = stack.lastOrNull()

    /** Scrolled where it was left: also after a change of language, which draws the page again. */
    fun scroll(key: String): ScrollState = scrolls.getOrPut(key) { ScrollState(0) }

    fun list(key: String): LazyListState = lists.getOrPut(key) { LazyListState() }

    fun push(id: String, arg: String = "") {
        sheet = null
        scrolls.remove(key(id, stack.size + 1))
        stacks[model.tab] = stack + Route(id, arg)
    }

    fun back() { stacks[model.tab] = stack.dropLast(1) }

    /** To a tab, and with a page there: Back then leads to that tab's first page. A second tap on a tab goes to its first page. */
    fun go(tab: Tab, id: String? = null, arg: String = "") {
        sheet = null
        val same = tab == model.tab
        model.selectTab(tab)
        if (id != null) { scrolls.remove(key(id, 1)); stacks[tab] = listOf(Route(id, arg)) } else if (same) stacks[tab] = emptyList()
    }

    fun key(id: String, depth: Int) = "${model.tab}/$id/$depth"

    fun open(title: String, content: @Composable () -> Unit) { sheet = SheetSpec(title, content) }
    fun closeSheet() { sheet = null }

    fun ask(title: String, text: String, vararg buttons: DialogButton) { dialog = DialogSpec(title, text, buttons.toList()) }

    fun say(text: String, undo: (() -> Unit)? = null) { toast = Toast(text, undo, ++toasts) }
    fun hideToast(number: Int) { if (toast?.number == number) toast = null }
    fun hideToast() { toast = null }

    /** Another language: what lies over the page was written in the old one. */
    fun closeOver() { sheet = null; dialog = null; toast = null }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("no Nav") }
val LocalModel = staticCompositionLocalOf<AppModel> { error("no model") }
