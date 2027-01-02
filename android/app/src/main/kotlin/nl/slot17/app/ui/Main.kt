package nl.slot17.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.slot17.app.AppModel
import nl.slot17.app.FirstStart
import nl.slot17.app.Lang
import nl.slot17.app.Tab
import nl.slot17.core.tr

@Composable
fun MainScreen(model: AppModel, nav: Nav = remember { Nav(model) }) {
    var language by remember { mutableStateOf(Lang.code) }
    LaunchedEffect(Lang.code) { if (language != Lang.code) { language = Lang.code; nav.closeOver() } }
    LocalContextHolder.context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // The first way to a Pi was made (or the last one removed): start again at the first page.
    var wasLinked by remember { mutableStateOf(model.linked) }
    LaunchedEffect(model.linked) {
        if (wasLinked != model.linked) {
            wasLinked = model.linked
            nav.stacks.clear()
            model.selectTab(Tab.LIVE)
        }
    }
    CompositionLocalProvider(LocalNav provides nav, LocalModel provides model) {
        // Another language draws every text again; where the person is stays in [nav].
        key(Lang.code) { Screen(model, nav) }
    }
}

/** Live itself is on the screen, with nothing in front of it: sideways that is the dashboard. */
fun dashboardShown(model: AppModel, nav: Nav): Boolean =
    model.linked && (model.firstStep == null || model.demo && model.firstStep != FirstStart.Step.LANGUAGE) && model.tab == Tab.LIVE && nav.top == null

@Composable
private fun Screen(model: AppModel, nav: Nav) {
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        val covered = nav.sheet != null || nav.dialog != null
        Box(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
            when {
                model.firstStep == FirstStart.Step.LANGUAGE -> FirstLanguagePage(model)
                model.firstStep == FirstStart.Step.WELCOME && !model.demo || !model.linked -> {
                    BackHandler(nav.stack.isNotEmpty()) { nav.back() }
                    PageOf(nav.top ?: Route("welcome"), tabs = false)
                }
                else -> Tabs(model, nav)
            }
            nav.toast?.let { ToastLine(it, nav, Modifier.align(Alignment.BottomCenter)) }
        }
        nav.sheet?.let { s -> key(s) { Sheet(s, nav) } }
        nav.dialog?.let { DialogBox(it, nav) }
    }
}

private val TABS = listOf(Tab.LIVE to "live", Tab.HISTORY to "hist", Tab.PI to "chip", Tab.SETTINGS to "gear")

@Composable
private fun tabName(t: Tab) = when (t) { Tab.LIVE -> tr("Live"); Tab.HISTORY -> tr("History"); Tab.PI -> tr("Pi"); Tab.SETTINGS -> tr("Settings") }

@Composable
private fun Tabs(model: AppModel, nav: Nav) {
    val config = LocalConfiguration.current
    val sideways = config.screenWidthDp > config.screenHeightDp
    val top = nav.top
    BackHandler(top != null || model.tab != Tab.LIVE) { if (top != null) nav.back() else nav.go(Tab.LIVE) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (top != null) PageOf(top) else when (model.tab) {
                Tab.LIVE -> if (sideways) Dashboard(model) else LivePage(model)
                Tab.HISTORY -> PageOf(Route("history"), root = true)
                Tab.PI -> PageOf(Route("pi"), root = true)
                Tab.SETTINGS -> PageOf(Route("settings"), root = true)
            }
        }
        // A page with a main button has that at the bottom, not the tabs.
        if (top == null || top.id !in WITH_MAIN) TabBar(model, nav, sideways)
    }
}

/** Pages whose one main button takes the place of the tabs. */
private val WITH_MAIN = setOf("bt", "link", "help")

@Composable
private fun TabBar(model: AppModel, nav: Nav, sideways: Boolean) {
    val large = LocalLargeText.current
    Row(Modifier.fillMaxWidth().background(pal.s2).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
        .heightIn(min = if (sideways) 48.dp else if (large) 88.dp else 80.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        for ((tab, icon) in TABS) {
            val on = model.tab == tab
            val name = tabName(tab)
            val m = Modifier.weight(1f).selectable(on, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { nav.go(tab) }
            val pill = @Composable {
                Box(Modifier.size(60.dp, 32.dp).clip(CircleShape).background(if (on) pal.sec else Color.Transparent), contentAlignment = Alignment.Center) {
                    Sym(if (on) icon + "F" else icon, 24.dp, if (on) pal.onSec else pal.t2)
                }
            }
            if (sideways) Row(m.height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                // Icon and name in one pill, 4 dp apart: a pill round the icon alone would push the name away.
                val front = if (on) pal.onSec else pal.t2
                Row(Modifier.heightIn(min = 32.dp).clip(CircleShape).background(if (on) pal.sec else Color.Transparent).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Sym(if (on) icon + "F" else icon, 24.dp, front); Spacer(Modifier.width(4.dp))
                    Capped { T(name, 12, color = front, weight = if (on) 700 else 500, lines = 1) }
                }
            } else Column(m.padding(vertical = 8.dp, horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                pill(); Capped { T(name, 12, Modifier.padding(top = 4.dp), if (on) pal.tx else pal.t2, if (on) 700 else 500, lines = 2, align = TextAlign.Center) }
            }
        }
    }
}

// ---- A page ----

class PageButton(val label: String, val enabled: Boolean, val tap: () -> Unit)

/**
 * One page: a bar with Back and the explanation button, the title, the blocks, and at most one main button at the
 * bottom. The title goes into the bar once it has scrolled away.
 */
@Composable
fun Page(title: String, route: Route, root: Boolean = false, intro: String = "", main: PageButton? = null,
         add: Pair<String, () -> Unit>? = null, info: (@Composable () -> Unit)? = null, art: (@Composable () -> Unit)? = null,
         /** Long lists: only what is on the screen is drawn. Comes after [content]. */
         rows: (LazyListScope.() -> Unit)? = null, content: @Composable () -> Unit) {
    val nav = LocalNav.current
    val key = nav.key(route.id + route.arg, nav.stack.size)
    val scroll = nav.scroll(key)
    val list = nav.list(key)
    Column(Modifier.fillMaxSize().semantics { paneTitle = title }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
        val moved by remember(scroll, list) { derivedStateOf { if (rows == null) scroll.value > 90 else list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 90 } }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!root && nav.stack.isNotEmpty()) IconBtn("back", tr("Back")) { nav.back() } else Spacer(Modifier.width(12.dp))
            T(if (moved) title else "", 20, Modifier.weight(1f).padding(horizontal = 8.dp).clearAndSetSemantics {}, weight = 600, lines = 1)
            if (info != null) { val name = tr("About: {page}", "page" to title); IconBtn("info", name, colour = pal.t2) { nav.open(title, info) } }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val below = if (add != null) 96.dp else 24.dp
            val head = @Composable {
                art?.invoke()
                T(title, if (root) 32 else 28, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = if (intro.isEmpty()) 16.dp else 4.dp).semantics { heading() }, weight = 600)
                if (intro.isNotEmpty()) T(intro, 16, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp), pal.t2)
                content()
            }
            if (rows == null) Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = below)) { head() }
            } else LazyColumn(Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize(), list, PaddingValues(start = 16.dp, end = 16.dp, bottom = below)) {
                item("head") { Column { head() } }
                rows()
            }
            if (add != null) Row(Modifier.align(Alignment.BottomEnd).padding(16.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(pal.pri)
                .clickable(role = Role.Button, onClick = add.second).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Sym("plus", 24.dp, pal.onPri); Spacer(Modifier.width(12.dp)); T(add.first, 16, color = pal.onPri, weight = 600)
            }
        }
        if (main != null) Column(Modifier.fillMaxWidth().background(pal.bg)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
            Btn(main.label, Modifier.fillMaxWidth().padding(16.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)), Kind.MAIN, enabled = main.enabled, big = true, tap = main.tap)
        }
    }
}

// ---- Over the page ----

@Composable
private fun Sheet(s: SheetSpec, nav: Nav) {
    BackHandler { nav.closeSheet() }
    val still = LocalStill.current
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(220)) }
    var pulled by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Also with a high status bar or a camera in it, a strip of the page stays to tap on.
        val top = with(LocalDensity.current) { WindowInsets.safeDrawing.getTop(this).toDp() }
        val highest = minOf(maxHeight * 0.92f, maxHeight - top - 8.dp)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(Color.Black.copy(alpha = 0.5f))
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = tr("Close")) { nav.closeSheet() }.clearAndSetSemantics {})
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = highest)
            .graphicsLayer { translationY = (1 - shown.value) * size.height + pulled }
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(pal.s1).clickable(remember { MutableInteractionSource() }, null) {}
            .semantics { paneTitle = s.title }.imePadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            Column(Modifier.fillMaxWidth().draggable(rememberDraggableState { pulled = (pulled + it).coerceAtLeast(0f) }, Orientation.Vertical,
                onDragStopped = { if (pulled > 160f) nav.closeSheet() else pulled = 0f })) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp).size(32.dp, 4.dp).clip(CircleShape).background(pal.outline))
                Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(s.title, 22, Modifier.weight(1f).semantics { heading() }, weight = 600)
                    IconBtn("close", tr("Close")) { nav.closeSheet() }
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                CompositionLocalProvider(LocalInSheet provides true) { s.content() }
            }
        }
    }
}

@Composable
private fun DialogBox(d: DialogSpec, nav: Nav) {
    BackHandler { nav.dialog = null }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null) { nav.dialog = null }
        .windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.s3)
            .clickable(remember { MutableInteractionSource() }, null) {}.semantics { paneTitle = d.title }.verticalScroll(rememberScrollState()).padding(24.dp)) {
            T(d.title, 24, Modifier.semantics { heading() }, weight = 500)
            T(d.text, 14, Modifier.padding(top = 16.dp), pal.t2)
            FlowRow(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (b in d.buttons) Btn(b.label, kind = if (b.danger) Kind.DANGER else if (b.primary) Kind.MAIN else Kind.TEXT) { nav.dialog = null; b.tap() }
            }
        }
    }
}

@Composable
private fun ToastLine(t: Toast, nav: Nav, modifier: Modifier) {
    LaunchedEffect(t.number) { delay(if (t.undo != null) 7000 else 4600); nav.hideToast(t.number) }
    // On Live it stands above the note buttons, so it never covers what the driver taps.
    val low = if (nav.model.tab == Tab.LIVE && nav.top == null && nav.model.linked) 250.dp else 96.dp
    Row(modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 16.dp, end = 16.dp, bottom = low).widthIn(max = 560.dp).fillMaxWidth()
        .clip(RoundedCornerShape(8.dp)).background(pal.inverse).semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        T(t.text, 14, Modifier.weight(1f).padding(vertical = 14.dp), pal.onInverse)
        if (t.undo != null) Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { t.undo.invoke(); nav.hideToast(t.number) }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            T(tr("Undo"), 14, color = pal.onInverse, weight = 700)
        }
    }
}
