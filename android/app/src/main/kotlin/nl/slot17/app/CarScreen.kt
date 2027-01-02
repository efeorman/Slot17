package nl.slot17.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.abs
import nl.slot17.app.ui.DarkPalette
import nl.slot17.app.ui.LightPalette
import nl.slot17.app.ui.Tone
import nl.slot17.app.ui.faultOf
import nl.slot17.app.ui.linked
import nl.slot17.app.ui.noteKinds
import nl.slot17.app.ui.outputName
import nl.slot17.app.ui.readings
import nl.slot17.app.ui.routeName
import nl.slot17.core.Level
import nl.slot17.core.Meters
import nl.slot17.core.tr

/**
 * Slot17's own screen in Android Auto (developer.android.com/training/cars/apps). It is an app for a device of the
 * person's own, the Pi (category IOT), so the car's map stays with the navigation app. Android Auto draws the page from
 * a template; the signal meter in it is a picture made here. Only in the build for Google Play (src/play): Android
 * Auto shows such a screen only for an app from a trusted source.
 */
class Slot17CarService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = CarSession((application as Slot17App).model)
}

class CarSession(private val model: AppModel) : Session(), DefaultLifecycleObserver {
    init { lifecycle.addObserver(this) }

    override fun onCreateScreen(intent: Intent): Screen = CarLiveScreen(carContext, model)
    override fun onStart(owner: LifecycleOwner) = model.carScreenShown(this)
    override fun onStop(owner: LifecycleOwner) = model.carScreenHidden(this)
}

/** Everything on the car's page. Equal to the last one: nothing is sent to the car. */
data class CarView(val picture: CarPicture.Look, val signal: String, val about: String, val connection: String, val route: String,
                   val sound: String, val heard: String, val muted: Boolean)

/**
 * What the page shows now. A signal has its time of day, not its age: Android Auto spaces out changes of a page while
 * driving, and an age that stands still looks newer than it is. [last] keeps that time steady between two steps.
 */
fun carView(m: AppModel, last: CarView? = null): CarView {
    val fault = faultOf(m)
    val all = readings(m)
    val first = all.firstOrNull()
    val blind = !m.linked || fault != null && !fault.alive
    val problem = m.audio.problem?.takeIf { !m.demo || m.audio.armed }
    val heardAt = first?.let { mono() - it.row.age } ?: 0.0
    val same = last?.picture?.takeIf { first != null && it.channel == first.channel && it.level == first.level && abs(it.heardAt - heardAt) <= 2 }
    val time = same?.time ?: first?.let { clock(System.currentTimeMillis() - (it.row.age * 1000).toLong(), seconds = !it.row.approxTime) } ?: ""
    val look = when {
        !m.linked -> CarPicture.Look(title = show("Not set up"), icon = "link")
        blind -> CarPicture.Look(title = fault!!.title, icon = fault.icon, tone = when (fault.level) { Level.BAD -> Tone.STRONG; Level.WARN -> Tone.MEDIUM; else -> Tone.OLD })
        first == null -> if (fault == null) CarPicture.Look(title = tr("Listening"), sub = tr("No recent signal")) else CarPicture.Look(title = fault.title, icon = fault.icon, tone = Tone.MEDIUM)
        else -> CarPicture.Look(first.word, first.channel, first.level, time, first.row.strength, first.tone, m.settings.urgentLevel,
            all.drop(1).take(2).map { CarPicture.Other(it.channel, it.level, it.tone) },
            icon = if (first.row.air) "plane" else first.outcome?.let { if (it.sounded) "bellF" else "bellOff" } ?: "ant", heardAt = same?.heardAt ?: heardAt)
    }
    return CarView(look,
        signal = if (blind) tr("Not live") else if (first == null) tr("No signal") else listOf(first.word, first.channel, first.level).joinToString(" · "),
        about = if (blind || first == null) "" else (listOf(time, first.trend).filter { it.isNotEmpty() } + first.tags.map { it.second }).joinToString(" · "),
        connection = if (!m.linked) show("Not set up") else fault?.title ?: tr("Listening"),
        route = if (m.linked && !blind) m.routeName() else "",
        sound = when {
            !m.settings.sound -> tr("Sound off")
            problem != null -> tr("No sound")
            m.mutedSeconds > 0 -> tr("Muted")
            else -> tr("Sound on")
        },
        heard = if (!m.settings.sound) "" else if (problem != null) show(problem) else first?.outcome?.takeIf { !blind && !it.sounded }?.text ?: outputName(m),
        muted = m.mutedSeconds > 0)
}

/** The live page: the meter as a picture, three lines beside it, and two buttons. */
class CarLiveScreen(carContext: CarContext, private val model: AppModel) : Screen(carContext), DefaultLifecycleObserver {
    private var shown: CarView? = null
    private var shownAt = Double.NEGATIVE_INFINITY
    private var drawn: Triple<CarPicture.Look, String, CarIcon>? = null

    init { lifecycle.addObserver(this) }

    private val later = Handler(Looper.getMainLooper())
    private val again = Runnable { changed() }
    private val listener: () -> Unit = ::changed

    override fun onStart(owner: LifecycleOwner) { model.carChanged = listener; shown = null; changed() }
    override fun onStop(owner: LifecycleOwner) { later.removeCallbacks(again); if (model.carChanged === listener) model.carChanged = null }

    /**
     * While driving Android Auto spaces out the changes of a page. So what matters goes at once, and a small change (the
     * dB within the same bar, a channel further down) waits, or it would hold up the next one that matters. What is
     * held back here is looked at again when its time has come, also if the model has stopped meanwhile.
     */
    private fun changed() {
        val old = shown ?: return invalidate()
        val since = mono() - shownAt
        val now = carView(model, old)
        if (now == old) return
        val wait = (if (matters(old, now)) 0.9 else SMALL_CHANGES_S) - since
        later.removeCallbacks(again)
        if (wait <= 0) invalidate() else later.postDelayed(again, (wait * 1000).toLong() + 20)
    }

    override fun onGetTemplate(): Template {
        val view = carView(model, shown)
        shown = view
        shownAt = mono()
        // The same title, rows and row titles each time: to Android Auto that is the same page, refreshed.
        val pane = Pane.Builder()
            .addRow(row(tr("Signal"), view.signal, view.about))
            .addRow(row(tr("Connection"), view.connection, view.route))
            .addRow(row(tr("Sound"), view.sound, view.heard))
            .addAction(Action.Builder().setTitle(tr("Mark what you saw")).setIcon(icon("note", dark = false))
                .setBackgroundColor(CarColor.createCustom(DarkPalette.pri.toArgb(), DarkPalette.pri.toArgb()))
                .setOnClickListener { screenManager.push(CarNoteScreen(carContext, model)) }
                .apply { if (carContext.carAppApiLevel >= 4) setFlags(Action.FLAG_PRIMARY) }.build())
            .addAction(Action.Builder().setTitle(if (view.muted) tr("Unmute") else tr("Mute 30 s")).setIcon(icon(if (view.muted) "spk" else "spkMute"))
                .setOnClickListener { model.setMuted(!view.muted); shown = null; invalidate() }.build())
        if (carContext.carAppApiLevel >= 4) pane.setImage(picture(view.picture))
        return PaneTemplate.Builder(pane.build()).setTitle("Slot17").setHeaderAction(Action.APP_ICON).build()
    }

    private fun row(title: String, vararg lines: String) = Row.Builder().setTitle(title).apply { lines.filter { it.isNotEmpty() }.take(2).forEach { addText(it) } }.build()

    private fun picture(look: CarPicture.Look): CarIcon {
        drawn?.let { (l, language, icon) -> if (l == look && language == nl.slot17.core.I18n.code) return icon }
        val size = (480 * carContext.resources.displayMetrics.density).toInt().coerceIn(480, 720)
        return carIcon(CarPicture.draw(look, size, Lang.current.rtl)).also { drawn = Triple(look, nl.slot17.core.I18n.code, it) }
    }
}

internal const val SMALL_CHANGES_S = 5.0

internal fun matters(old: CarView, now: CarView): Boolean {
    fun gist(v: CarView) = listOf(v.picture.channel, v.picture.title, v.picture.tone, v.picture.icon, v.picture.sub,
        v.picture.strength?.let { Meters.level(it, v.picture.urgentLevel) }, v.connection, v.route, v.sound, v.muted)
    return gist(old) != gist(now)
}

/** What did you see: one tap, and back to the live page. */
class CarNoteScreen(carContext: CarContext, private val model: AppModel) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
        for (kind in noteKinds()) items.addItem(GridItem.Builder().setTitle(kind.short).setImage(icon(kind.icon), GridItem.IMAGE_TYPE_ICON)
            .setOnClickListener { note(kind.label) }.build())
        return GridTemplate.Builder().setTitle(tr("Mark what you saw")).setHeaderAction(Action.BACK).setSingleList(items.build()).build()
    }

    @VisibleForTesting
    internal fun note(label: nl.slot17.core.Sighting.Label) {
        val context = carContext
        model.carNote(label) { words -> CarToast.makeText(context, words, CarToast.LENGTH_LONG).show() }
        carContext.getCarService(ScreenManager::class.java).popToRoot()
    }
}

private fun carIcon(bitmap: Bitmap) = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
private val icons = HashMap<Pair<String, Boolean?>, CarIcon>()

/** One of the app's own line icons: in the car's colour for texts, or in the one that stands on our light button. */
private fun icon(name: String, dark: Boolean? = null): CarIcon = icons.getOrPut(name to dark) {
    val made = CarIcon.Builder(IconCompat.createWithBitmap(CarPicture.icon(name, 96, (if (dark == false) DarkPalette.onPri else LightPalette.onPri).toArgb())))
    if (dark == null) made.setTint(CarColor.DEFAULT)
    made.build()
}
