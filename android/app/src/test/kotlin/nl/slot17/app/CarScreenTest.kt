package nl.slot17.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.car.app.testing.TestScreenManager
import androidx.lifecycle.Lifecycle
import java.io.File
import nl.slot17.app.ui.Tone
import nl.slot17.core.ChannelRow
import nl.slot17.core.Sighting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page on the car's own screen, through Google's own test kit for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CarScreenTest {
    private val context = TestCarContext.createCarContext(RuntimeEnvironment.getApplication()).apply { updateHandshakeInfo(androidx.car.app.HandshakeInfo("com.google.android.projection.gearhead", 7)) }
    private val rows = listOf(ChannelRow(154, 383.8625, 55.0, 2.0, 3), ChannelRow(107, 382.6875, 31.0, 6.0, 3), ChannelRow(196, 384.9, 14.0, 12.0, 3))

    @After fun english() { Lang.useTable("en", emptyMap()) }

    private fun texts(t: PaneTemplate) = t.pane.rows.map { r -> r.title.toString() to r.texts.joinToString(" | ") { it.toString() } }
    private fun save(name: String, look: CarPicture.Look, rtl: Boolean = false) {
        val folder = File(System.getProperty("slot17.screens") ?: return).apply { mkdirs() }
        File(folder, "car-$name.png").outputStream().use { CarPicture.draw(look, 720, rtl).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun aReadingAndItsRefresh() {
        val app = TestApp().linked()
        app.report(rows)
        val screen = CarLiveScreen(context, app.model)
        ScreenController(screen).moveToState(Lifecycle.State.STARTED)
        val one = screen.onGetTemplate() as PaneTemplate
        assertNotNull("the meter", one.pane.image)
        assertEquals("Urgent · L154 · 55 dB", texts(one)[0].second.substringBefore(" | "))
        assertEquals("Listening | Private link", texts(one)[1].second)
        app.report(listOf(ChannelRow(107, 382.6875, 31.0, 1.0, 3)))
        val two = screen.onGetTemplate() as PaneTemplate
        assertTrue(texts(two)[0].second, texts(two)[0].second.contains("L107"))
        // What makes it the same page for Android Auto, however often it changes: its title, its rows and their titles.
        assertEquals(texts(one).map { it.first }, texts(two).map { it.first })
        assertEquals(one.title.toString(), two.title.toString())
    }

    /** Android Auto slows a page that keeps changing: without news it must stand still. */
    @Test fun withoutNewsThePageStaysTheSame() {
        val app = TestApp().linked()
        app.report(rows)
        var last = carView(app.model)
        val first = last
        repeat(20) { app.tick(); last = carView(app.model, last) }
        assertEquals(first.picture, last.picture)
        assertEquals(first.about, last.about)
    }

    @Test fun aLostPiIsNeverShownAsLive() {
        val app = TestApp().linked()
        app.report(rows)
        repeat(60) { app.tick() }
        val view = carView(app.model)
        assertEquals("Not live", view.signal)
        assertEquals("", view.picture.channel)
        assertNull(view.picture.strength)
    }

    @Test fun withoutAPiItSaysWhatToDo() {
        val view = carView(TestApp().model)
        assertEquals("Not set up", view.picture.title)
    }

    @Test fun muteAndUnmute() {
        val app = TestApp().linked()
        app.report(rows)
        val screen = CarLiveScreen(context, app.model)
        fun tapMute() = (screen.onGetTemplate() as PaneTemplate).pane.actions[1].let { a ->
            a.onClickDelegate!!.sendClick(object : androidx.car.app.OnDoneCallback {}); org.robolectric.shadows.ShadowLooper.idleMainLooper(); a.title.toString() }
        assertEquals("Mute 30 s", tapMute())
        assertTrue(app.model.mutedSeconds > 0)
        assertEquals("Unmute", tapMute())
        assertEquals(0, app.model.mutedSeconds)
    }

    @Test fun onlyWhatMattersGoesAtOnce() {
        val app = TestApp().linked()
        fun view(ch: Int, db: Double) = app.report(listOf(ChannelRow(ch, 383.0, db, 1.0, 3))).let { carView(app.model) }
        val one = view(154, 31.0)
        assertFalse("the same bar", matters(one, view(154, 31.4)))
        assertTrue("another channel", matters(one, view(107, 31.0)))
        assertTrue("much stronger", matters(one, view(154, 52.0)))
        app.model.setMuted(true)
        assertTrue("muted", matters(one, carView(app.model)))
    }

    @Test fun aBeepPopsUpInTheCar() {
        val phone = RuntimeEnvironment.getApplication()
        withService()
        CarPopup(phone).post("L154 · Urgent", "55 dB", CarPicture.Look("Urgent", "L154", "55 dB", "10:42:02", 55.0, Tone.URGENT, icon = "bellF"))
        val posted = org.robolectric.Shadows.shadowOf(phone.getSystemService(android.app.NotificationManager::class.java)).getNotification(CarPopup.ID)
        val car = androidx.car.app.notification.CarAppExtender(posted)
        assertEquals("L154 · Urgent", car.contentTitle.toString())
        assertEquals(androidx.core.app.NotificationManagerCompat.IMPORTANCE_HIGH, car.importance)
        assertEquals(2, car.actions.size)
        assertEquals(CarPopup.SHOWN_MS, posted.timeoutAfter)
    }

    private fun beep(app: TestApp, token: Int, kind: nl.slot17.core.SoundKind, ageS: Double = 0.0): Any {
        val type = AppModel::class.java.declaredClasses.first { it.simpleName == "CarLine" }
        val line = type.declaredConstructors.first { it.parameterTypes.size == 4 }.apply { isAccessible = true }.newInstance("x", kind, 150 + token, 55.0)
        fun set(name: String, value: Any) = type.getDeclaredField(name).apply { isAccessible = true }.set(line, value)
        set("started", true); set("inCar", true)
        if (ageS > 0) set("at", mono() - ageS)
        @Suppress("UNCHECKED_CAST")
        (AppModel::class.java.getDeclaredField("carLines").apply { isAccessible = true }.get(app.model) as HashMap<Int, Any>)[token] = line
        return line
    }

    private fun popup(): String? = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.app.NotificationManager::class.java))
        .getNotification(CarPopup.ID)?.extras?.getCharSequence("android.title")?.toString()

    @Test fun anOldBeepNeverLooksNew() {
        withService()
        val app = TestApp().linked().also { it.model.carApp = true }
        val tell = AppModel::class.java.getDeclaredMethod("tellCar", Int::class.java).apply { isAccessible = true }
        fun send(token: Int, kind: nl.slot17.core.SoundKind, age: Double = 0.0) { beep(app, token, kind, age); tell.invoke(app.model, token) }
        val urgent = nl.slot17.core.SoundKind.URGENT
        send(1, urgent, 30.0); assertNull("too old", popup())
        send(2, nl.slot17.core.SoundKind.CHIME); assertNull("a chime over the map", popup())
        send(3, urgent); assertEquals("L153 · Urgent", popup())
        send(4, urgent, 5.0); assertEquals("an older one after it", "L153 · Urgent", popup())
        app.model.switchDemo(true); assertNull("the demo takes it away", popup())
        app.model.stopTickLoop()
    }

    /** What is held back still comes when nothing else happens any more. */
    @Test fun aRemovedLinkReachesTheCar() {
        val app = TestApp().linked()
        app.report(rows)
        val controller = ScreenController(CarLiveScreen(context, app.model)).moveToState(Lifecycle.State.STARTED)
        controller.screen.onGetTemplate()
        app.model.removeLink()
        app.model.stopTickLoop()
        val before = context.getCarService(androidx.car.app.testing.TestAppManager::class.java)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        assertNotNull(before)
        val asked = CarLiveScreen::class.java.getDeclaredField("shown").apply { isAccessible = true }.get(controller.screen) as CarView
        assertEquals("Not live", asked.signal)
    }

    private fun withService() = RuntimeEnvironment.getApplication().let { phone ->
        org.robolectric.Shadows.shadowOf(phone.packageManager).installPackage(phone.packageManager.getPackageInfo(phone.packageName, 0).apply { services = arrayOf(android.content.pm.ServiceInfo().apply { packageName = phone.packageName; name = Slot17CarService::class.java.name; applicationInfo = phone.applicationInfo }) })
    }

    @Test fun aNoteFromTheCar() {
        val app = TestApp().linked()
        app.report(rows)
        val screen = CarNoteScreen(context, app.model)
        context.getCarService(TestScreenManager::class.java).push(CarLiveScreen(context, app.model))
        assertEquals(5, (screen.onGetTemplate() as GridTemplate).singleList!!.items.size)
        screen.note(Sighting.Label.POLICE)
        assertEquals(Sighting.Label.POLICE, app.model.sightings.first().label)
    }

    @Test fun openingItInTheCarStartsListening() {
        val app = TestApp().linked()
        val session = CarSession(app.model)
        SessionController(session, context, Intent()).moveToState(Lifecycle.State.STARTED)
        val listening = AppModel::class.java.getDeclaredField("listening").apply { isAccessible = true }
        assertTrue(listening.getBoolean(app.model))
        app.model.stopTickLoop()
    }

    @Test fun theDemoStaysWhileTheCarShowsIt() {
        val app = TestApp().demo()
        val listening = AppModel::class.java.getDeclaredField("listening").apply { isAccessible = true }
        app.model.becameVisible(); app.model.carScreenShown(); app.model.becameHidden()
        assertTrue(listening.getBoolean(app.model))
        app.model.carScreenHidden()
        assertFalse(listening.getBoolean(app.model))
        app.model.stopTickLoop()
    }

    @Test fun everyIconCanBeDrawn() {
        for (name in nl.slot17.app.ui.Icons17.names) {
            val b = CarPicture.icon(name, 48, android.graphics.Color.WHITE)
            assertTrue(name, (0 until 48).any { x -> (0 until 48).any { y -> b.getPixel(x, y) ushr 24 > 0 } })
        }
    }

    @Test fun pictures() {
        val others = listOf(CarPicture.Other("L107", "31 dB", Tone.STRONG), CarPicture.Other("L196", "14 dB", Tone.IDLE))
        save("urgent", CarPicture.Look("Urgent", "L154", "55 dB", "10:42:02", 55.0, Tone.URGENT, 50.0, others, "bellF"))
        save("strong", CarPicture.Look("Strong", "L107", "34 dB", "10:42:04", 34.0, Tone.STRONG, 50.0, others.drop(1), "bellF"))
        save("medium", CarPicture.Look("Medium", "L60", "24 dB", "10:42:08", 24.0, Tone.MEDIUM, icon = "bellOff"))
        save("weak", CarPicture.Look("Weak", "L12", "9.8 dB", "10:42:35", 9.8, Tone.WEAK))
        save("idle", CarPicture.Look("Idle radio", "L184", "24 dB", "10:42:03", 24.0, Tone.IDLE))
        save("none", CarPicture.Look("Listening", sub = "No recent signal"))
        save("lost", CarPicture.Look("Connection lost", icon = "lost", tone = Tone.STRONG))
        Lang.start(RuntimeEnvironment.getApplication())
        for (code in listOf("de", "el", "ar", "fi")) {
            val app = TestApp().linked()
            Lang.choose(RuntimeEnvironment.getApplication(), code)
            app.report(rows)
            save("live-$code", carView(app.model).picture, Lang.current.rtl)
            save("setup-$code", CarPicture.Look(show("Not set up"), icon = "link"), Lang.current.rtl)
        }
    }
}
