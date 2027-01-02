package nl.slot17.app

import android.Manifest
import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.content.res.Configuration
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.serialization.builtins.ListSerializer
import nl.slot17.app.ui.faultOf
import nl.slot17.core.BeepStyle
import nl.slot17.core.ChannelRow
import nl.slot17.core.CommandStatus
import nl.slot17.core.Level
import nl.slot17.core.MatchRow
import nl.slot17.core.OpStatus
import nl.slot17.core.PendingCommands
import nl.slot17.core.Sighting
import nl.slot17.core.SoundKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowBluetoothGatt
import org.robolectric.shadows.ShadowLooper

/** One link, one pairing, one session: nothing made for the one may reach, or speak for, the next. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SessionTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val other = "http://127.0.0.1:9/?key=another-for-this-test"

    private fun stored() = Store(context).load("sightings.json", ListSerializer(Sighting.serializer())) ?: emptyList()
    private fun since() = Store(context).prefs.getLong("linkSince", 0)
    private fun call(on: Any, name: String, vararg args: Any?): Any? =
        on::class.java.declaredMethods.first { it.name == name && it.parameterTypes.size == args.size }.apply { isAccessible = true }.invoke(on, *args)
    private fun field(on: Any, name: String): Any? = on::class.java.getDeclaredField(name).apply { isAccessible = true }.get(on)
    private fun wait(what: String, until: () -> Boolean) {
        repeat(300) { ShadowLooper.idleMainLooper(); if (until()) return; Thread.sleep(10) }
        throw AssertionError(what)
    }
    private fun waitsFor(app: TestApp, id: String) = (field(app.model, "pending") as PendingCommands).waits(id)
    private fun ask(app: TestApp, id: String) { call(app.model, "waitFor", id, true, null, { _: ActionState -> }) }
    private fun ops(app: TestApp, kind: String, id: String, state: String) = call(app.model, "applyOps", listOf(OpStatus(id, kind, state, "")), null, 0.0)

    private fun fix(app: TestApp, agoMs: Long = 0) = app.model.location.onLocationChanged(Location(LocationManager.GPS_PROVIDER).apply {
        latitude = 52.0; longitude = 4.0; accuracy = 5f
        time = System.currentTimeMillis() - agoMs
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - agoMs * 1_000_000
    })

    private fun withPlaces(): TestApp {
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val app = TestApp()
        app.model.updateSettings { it.copy(recordLocation = true) }
        app.linked()
        app.model.becameVisible()
        app.model.location.start()
        assertTrue(app.model.location.running)
        Thread.sleep(3)
        return app
    }

    @Test fun anotherKeyOrSchemeIsAnotherLink() {
        val app = TestApp().linked()
        app.report()
        app.model.mark(Sighting.Label.POLICE)
        for (link in listOf(other, other.replace("http:", "https:"))) {
            val before = since()
            app.model.requestStop()
            Thread.sleep(3)
            assertNull(app.model.setLink(link))
            assertTrue(since() > before)
            assertEquals(Sighting.Phase.FAILED, app.model.sightings.first().phase)
            assertEquals(ActionState(), app.model.stopAction)
            app.model.mark(Sighting.Label.FIRE)
            assertEquals("a new note does go", Sighting.Phase.SENDING, app.model.sightings.first().phase)
            app.model.deleteSighting(app.model.sightings.first().id)
        }
        val before = since()
        Thread.sleep(3)
        assertNull(app.model.setLink(other.replace("http:", "https:")))
        assertEquals("the same link again", before, since())
    }

    @Test fun aPlaceFromBeforeTheLinkStaysBehind() {
        val app = withPlaces()
        fix(app)
        app.model.mark(Sighting.Label.POLICE)
        assertNotNull(app.model.sightings.first().place)
        Thread.sleep(3)
        app.model.setLink(other)
        app.model.mark(Sighting.Label.FIRE)
        assertNull(app.model.sightings.first().place)
        fix(app, agoMs = 5_000)                                  // an older fix that Android hands out later
        app.model.mark(Sighting.Label.AMBULANCE)
        assertNull(app.model.sightings.first().place)
        Thread.sleep(3)
        fix(app)
        app.model.mark(Sighting.Label.UNKNOWN)
        assertNotNull(app.model.sightings.first().place)
    }

    @Test fun aNoteFromBeforeTheLinkStaysOnThePhone() {
        val app = TestApp().linked()
        app.model.mark(Sighting.Label.POLICE, secondsAgo = 600.0)
        assertEquals(Sighting.Phase.FAILED, app.model.sightings.single().phase)
        // Android ended the app between the new link and the list of notes: the old queue must not come back.
        val old = Sighting("old", Sighting.Label.FIRE, "", since() - 5_000, Sighting.Phase.SENDING, "", false)
        Store(context).saveNow("sightings.json", ListSerializer(Sighting.serializer()), listOf(old))
        val again = TestApp()
        again.model.becameVisible()
        again.tick(20)
        assertEquals(Sighting.Phase.FAILED, again.model.sightings.single { it.id == "old" }.phase)
    }

    @Test fun theTrackStandsStillInTheDemo() {
        val app = withPlaces()
        fix(app)
        assertEquals(1, app.model.location.track.size)
        app.model.switchDemo(true)
        assertFalse(app.model.location.running)
        app.model.location.start()
        app.model.becameVisible()
        assertFalse(app.model.location.running)
        Thread.sleep(3)
        fix(app)
        assertEquals(1, app.model.location.track.size)
        assertNull(app.model.location.place)
        app.model.switchDemo(false)
        assertTrue(app.model.location.running)
        assertNull("only a new fix", app.model.location.place)
    }

    @Test fun aFixAfterSwitchingOffIsNotRecorded() {
        val app = withPlaces()
        fix(app)
        app.model.updateSettings { it.copy(recordLocation = false) }
        Thread.sleep(3)
        fix(app)                                                  // was already on its way
        assertEquals(1, app.model.location.track.size)
        app.model.updateSettings { it.copy(recordLocation = true) }
        assertNull(app.model.location.place)
        shadowOf(context).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        Thread.sleep(3)
        fix(app)
        assertEquals(1, app.model.location.track.size)
    }

    @Test fun theRestOfADriveIsStillToSend() {
        val app = TestApp().linked()
        assertEquals(false, call(app.model, "getHasNewDriveData"))
        Store(context).prefs.edit().putBoolean(DRIVE_MORE, true).commit()
        assertEquals(true, call(app.model, "getHasNewDriveData"))
        app.model.setLink(other)
        assertEquals("the next server gets none of it", false, call(app.model, "getHasNewDriveData"))
        Store(context).prefs.edit().putLong("lastDriveUpload", System.currentTimeMillis() + 60_000).commit()
        app.model.uploadDriveData()
        assertFalse("the clock went back", app.model.driveUpload.busy)
    }

    @Test fun theServersLevelsLeaveTheNoteWindow() {
        val app = TestApp()
        app.model.updateSettings { it.copy(summaryWindow = 300.0, red = 50.0) }
        app.model.useServerSettings()
        assertEquals(300.0, app.model.settings.summaryWindow, 0.0)
        assertEquals(nl.slot17.core.AlertSettings().red, app.model.settings.red, 0.0)
        assertEquals(setOf("summaryWindow"), app.model.settings.overrides)
    }

    @Test fun anUnfinishedFirstStartOfAnOlderBuildEndsWithTheUpdate() {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        fun start(installed: Long, updated: Long): FirstStart.Step? {
            shadowOf(context.packageManager).installPackage(info.apply { firstInstallTime = installed; lastUpdateTime = updated })
            Store(context).prefs.edit().clear().putString("firstStart", "LANGUAGE").commit()
            return FirstStart.check(context)
        }
        assertEquals(FirstStart.Step.LANGUAGE, start(5, 5))
        assertNull(start(5, 9))
    }

    @Test fun androidsOwnChoiceEndsAnOlderOneHere() {
        val manager = context.getSystemService(android.app.LocaleManager::class.java)
        Store(context).prefs.edit().putString("language", "nl").commit()
        manager.applicationLocales = android.os.LocaleList.forLanguageTags("de")
        Lang.start(context)
        assertEquals("de", Lang.code)
        manager.applicationLocales = android.os.LocaleList.getEmptyLocaleList()
        Lang.update(context)
        assertNull(Lang.chosen)
        Lang.useTable("en", emptyMap())
    }

    @Test fun aListOfPackagesGoesWithItsServer() {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        var demo = false
        val client = ServerClient(scope, {}, {}, {}).apply { configure(nl.slot17.core.ServerLink.parse(other)) }
        val route = SupportRoute(context, scope, client, { _, _, _ -> }, { null }, { _, _, _ -> }, {}, demo = { demo })
        val p = nl.slot17.core.SupportPackage("a.zip", 10, 1.0)
        call(route, "setPackages", listOf(p))
        demo = true
        route.delete(p); assertFalse(route.fileAction.busy)
        demo = false
        route.forgetRequests()
        route.sendToTeam(p); route.shareFile(p); assertFalse(route.fileAction.busy)
        call(route, "setPackages", listOf(p))
        route.delete(p); assertTrue(route.fileAction != ActionState())
    }

    @Test fun theDemoIsSilentWithTheScreenOff() {
        val app = TestApp().linked()
        app.model.becameVisible()
        app.model.switchDemo(true)
        app.model.becameHidden()
        assertEquals(false, field(app.model, "listening"))
        assertFalse((field(app.model, "audio") as SoundPlayer).armed)
        app.model.becameVisible()
        assertEquals(true, field(app.model, "listening"))
        assertTrue(app.model.demo)
    }

    @Test fun theDemoLeavesThePairingAlone() {
        val app = TestApp()
        app.model.bluetooth.makeCode()
        val before = app.model.bluetooth.phone
        app.model.switchDemo(true)
        assertEquals("Not in the demo", app.model.bluetooth.useCode(nl.slot17.core.PairingCode.make()))
        app.model.bluetooth.makeCode()
        app.model.bluetooth.startPairing()
        app.model.bluetooth.setUse(false)
        app.model.bluetooth.remove()
        assertEquals(before, app.model.bluetooth.phone)
        assertFalse(app.model.bluetooth.pairing.busy || app.model.bluetooth.wantsChooser)
    }

    @Test fun anotherPairingEndsWhatWasAsked() {
        val app = TestApp().linked()
        app.model.bluetooth.makeCode()
        ask(app, "stop-1")
        app.model.bluetooth.setUse(true)
        assertTrue("the same Pi", waitsFor(app, "stop-1"))
        app.model.bluetooth.makeCode()
        assertFalse("another key", waitsFor(app, "stop-1"))
        ask(app, "stop-2")
        app.model.bluetooth.remove()
        assertFalse("no Pi", waitsFor(app, "stop-2"))
    }

    @Test fun aNoteForTheOldPiNeverReachesTheNext() {
        shadowOf(context).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val app = TestApp()
        val bt = app.model.bluetooth
        bt.makeCode()
        app.model.mark(Sighting.Label.POLICE)
        call(bt, "chosen", "AA:BB:CC:DD:EE:01")
        assertTrue("the first Pi gets what waited for it", app.model.sightings.single().needsSending)
        bt.setUse(false); bt.setUse(true); bt.restart()
        assertTrue("only out of range", app.model.sightings.single().needsSending)
        Thread.sleep(3)
        bt.makeCode()
        assertEquals(Sighting.Phase.FAILED, app.model.sightings.single().phase)
        app.model.mark(Sighting.Label.FIRE)
        val fire = app.model.sightings.first()
        app.model.deleteSighting(fire.id)
        Thread.sleep(3)
        bt.remove()
        app.model.restoreSighting(fire)                          // Undo, after the Pi went
        app.linked()
        app.tick(20)
        assertEquals(Sighting.Phase.FAILED, app.model.sightings.first { it.id == fire.id }.phase)
    }

    @Test fun anOldFailureDoesNotEndTheNewStop() {
        val stops = java.util.concurrent.atomic.AtomicInteger()
        val answered = CountDownLatch(1)
        val server = ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) { while (!server.isClosed) runCatching {
            val x = server.accept()
            kotlin.concurrent.thread(isDaemon = true) { runCatching { x.use {
                val first = "command" in x.getInputStream().bufferedReader().readLine() && stops.incrementAndGet() == 1
                if (!first) Thread.sleep(5_000)
                x.getOutputStream().write("HTTP/1.1 500 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".encodeToByteArray())
                if (first) answered.countDown()
            } } }
        } }
        val app = TestApp()
        app.model.setLink("http://127.0.0.1:${server.localPort}/?key=only-for-this-test")
        app.model.requestStop()
        assertTrue(answered.await(5, TimeUnit.SECONDS))
        app.model.requestStop()                                  // before the first one's failure came back
        repeat(30) { ShadowLooper.idleMainLooper(); Thread.sleep(10) }
        assertTrue(app.model.stopAction.toString(), app.model.stopAction.busy && waitsFor(app, "stop"))
        server.close()
    }

    @Test fun withoutThisPhonesFilesNoOthersAreAsked() {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val client = ServerClient(scope, {}, {}, {}).apply { configure(nl.slot17.core.ServerLink.parse(other)) }
        val state = TestApp.state(emptyList(), emptyList(), TestApp.running)
        for (arrived in listOf(true, false)) {
            var asked = ""
            val route = SupportRoute(context, scope, client, { _, fields, _ -> asked = fields.toString() }, { state }, { _, _, then -> then(arrived) }, {})
            route.create("quick", null, null, false, true, true)
            assertEquals(arrived, "\"places\":true" in asked && "\"phone_log\":true" in asked)
        }
    }

    @Test fun aSupportRequestEndsByTheInboxOrByTime() {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val server = ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use { x ->
            x.getInputStream().bufferedReader().readLine()
            val body = """{"code":"S17-T","state":"done","size":5}"""
            x.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".encodeToByteArray())
        } } }
        val state = TestApp.state(emptyList(), emptyList(), TestApp.running)
        val route = SupportRoute(context, scope, ServerClient(scope, {}, {}, {}), { _, _, _ -> }, { state }, { _, _, _ -> }, {}, inbox = TeamInbox("http://127.0.0.1:${server.localPort}"))
        fun waiting() = call(route, "setRequest", ActionState("r", "Waiting for the Pi…", Level.IDLE, true))
        waiting()
        route.checkWaiting(0.0); route.checkWaiting(599.0)
        assertTrue(route.request.busy)
        route.checkWaiting(600.0)
        assertEquals(PendingCommands.NO_CONFIRMATION, route.request.text)
        waiting()
        call(route, "setSent", listOf(nl.slot17.core.TeamTicket("S17-T", "u", "d")))
        route::class.java.getDeclaredField("teamCode").apply { isAccessible = true }.set(route, "S17-T")
        route.refreshSent()
        wait("the inbox has it") { !route.request.busy }
        assertEquals(Level.OK, route.request.level)
        server.close()
    }

    @Test fun anAnswerToAnOldBeepInTheDemoIsNotMarked() {
        val app = TestApp().linked()
        app.model.switchDemo(true)
        var done = false
        app.model.carReply("police") { done = true }
        assertTrue(done && app.model.sightings.isEmpty())
    }

    @Test fun aClipOfTheDemoEndsWithIt() {
        val player = SoundPlayer(context) {}
        var results = 0
        var begun = 0
        player.onResult = { results++ }
        player.onStarted = { begun = it }
        assertNull(player.play(SoundKind.CHIME, of = 7))
        ShadowLooper.idleMainLooper()
        assertEquals(7, begun)
        assertEquals(1, (field(player, "playing") as List<*>).size)
        player.stopPlaying()
        ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS)
        assertEquals(0, results)
        assertTrue((field(player, "playing") as List<*>).isEmpty())
    }

    @Test fun aFailureCountsForItsOwnAlert() {
        val app = TestApp().linked()
        app.model.becameVisible()
        app.report()
        fun burst(id: String) = app.report(listOf(ChannelRow(119, 382.9875, 60.0, 0.3, 1, false)), listOf(MatchRow(id, 119, 60.0, 0.3)))
        burst("a"); app.tick(5); burst("b")
        val (b, a) = app.model.alerts
        assertEquals(listOf(SoundKind.URGENT, SoundKind.URGENT), listOf(a.sound, b.sound))
        call(app.model, "soundFailed", a.token, "the sound failed: x")
        assertEquals(listOf(SoundKind.URGENT, null), app.model.alerts.map { it.sound })
    }

    @Test fun pairCanBeTappedAfterAnotherLink() {
        val app = TestApp().linked()
        app.report()
        // Waiting for the key through the server; asking for it here could be refused before the next line.
        call(app.model.bluetooth, "setPairing", ActionState("p", "Waiting for the Pi…", Level.IDLE, true))
        app.model.setLink(other)
        assertFalse(app.model.bluetooth.pairing.busy)
    }

    @Test fun workUnderWayEndsWithItsSession() { teamPackage(changed = false); teamPackage(changed = true) }

    private fun teamPackage(changed: Boolean) {
        val reserved = CountDownLatch(1)
        val asked = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use { x ->
            asked += x.getInputStream().bufferedReader().readLine().substringBefore(' ')
            reserved.await(5, TimeUnit.SECONDS)
            val body = """{"code":"S17-TEST01","upload_token":"u","delete_token":"d","expires_utc":"2100-01-01T00:00:00Z"}"""
            x.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".encodeToByteArray())
        } } }
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        var session = CoroutineScope(Dispatchers.Main.immediate)
        var files = 0
        var sent = 0
        val state = TestApp.state(emptyList(), emptyList(), TestApp.running)
        val route = SupportRoute(context, scope, ServerClient(scope, {}, {}, {}), { _, _, _ -> sent++ }, { state }, { _, _, _ -> }, {},
            { _, _ -> files++; emptyList() }, TeamInbox("http://127.0.0.1:${server.localPort}"), session = { session })
        try {
            route.create("quick", null, null, false, true, false, toTeam = true)
            assertTrue(route.request.busy)
            wait("the inbox was asked") { asked.isNotEmpty() }
            if (changed) {
                session.cancel()
                session = CoroutineScope(Dispatchers.Main.immediate)
                route.forgetRequests()
            }
            reserved.countDown()
            if (!changed) { wait("the Pi was asked") { sent == 1 && files == 1 }; return }
            repeat(30) { ShadowLooper.idleMainLooper(); Thread.sleep(10) }
            assertEquals(listOf("POST"), asked.toList())
            assertEquals(0, files + sent)
            assertEquals(ActionState(), route.request)
        } finally { server.close() }
    }

    @Test fun everyChangeEndsTheSession() {
        val app = TestApp().linked()
        var now = field(app.model, "session") as CoroutineScope
        fun changed(what: String, work: () -> Unit) {
            assertTrue(now.isActive); work(); assertFalse(what, now.isActive)
            now = field(app.model, "session") as CoroutineScope
        }
        changed("link") { app.model.setLink(other) }
        changed("pairing") { app.model.bluetooth.makeCode() }
        changed("demo") { app.model.switchDemo(true) }
        changed("out of it") { app.model.switchDemo(false) }
        changed("no link") { app.model.removeLink() }
        assertTrue(now.isActive)
    }

    @Test fun aSoundStillOnItsWayIsFetchedAgain() {
        val app = TestApp().linked()
        assertEquals(false, field(app.model, "soundRetryNeeded"))
        call(app.model, "loadServerSound", SoundKind.CHIME, "a.wav")
        app.model.switchDemo(true)
        app.model.switchDemo(false)
        assertEquals(true, field(app.model, "soundRetryNeeded"))
    }

    @Test fun aWidgetNoteIsOnThePhoneBeforeItSaysSaved() {
        val app = TestApp().linked()
        var said: String? = null
        var kept: List<Sighting>? = null
        app.model.markFromWidget(Sighting.Label.POLICE, System.currentTimeMillis()) { said = it; kept = stored() }
        assertNull("not before it is written", said)
        wait("no answer") { said != null }
        assertEquals("Saved", said)
        assertEquals(app.model.sightings.single().id, kept!!.single().id)
        app.model.markFromWidget(Sighting.Label.POLICE, System.currentTimeMillis()) { said = it }
        assertEquals("Already noted a moment ago", said)
    }

    @Test fun anOldPowerOffExplainsNoNewFault() {
        val app = TestApp().linked()
        app.report()
        call(app.model, "setPowerOff", ActionState("p", "Powering off", Level.OK))
        app.model.setLink(other)
        assertEquals(ActionState(), app.model.powerOff)
        // It runs again afterwards: the next outage has another cause.
        app.report()
        call(app.model, "setPowerOff", ActionState("p", "Powering off", Level.OK))
        app.report()
        assertEquals(ActionState(), app.model.powerOff)
        // And what is certain goes first.
        call(app.model, "setPowerOff", ActionState("p", "Powering off", Level.OK))
        call(app.model, "setHeadline", app.model.headline.copy(title = "Link not accepted", level = Level.BAD))
        assertTrue(faultOf(app.model)?.title != "The Pi is switched off")
    }

    @Test fun aLateWaitingHoldsNoButton() {
        val app = TestApp().linked()
        call(app.model, "setPowerOff", ActionState("p", PendingCommands.NO_CONFIRMATION, Level.BAD))
        ops(app, "poweroff", "p", "pending")
        assertFalse(app.model.powerOff.busy)
        ops(app, "poweroff", "p", "done")
        assertEquals(Level.OK, app.model.powerOff.level)
    }

    @Test fun theEndOfAnEarlierStopIsNotThisOne() {
        val app = TestApp().linked()
        call(app.model, "setStopAction", ActionState("stop", "Sending…", Level.IDLE, true))
        app.model::class.java.getDeclaredField("stopBefore").apply { isAccessible = true }.set(app.model, 960.0)
        // However late the frame: by the server's clock it is the same stop as before.
        call(app.model, "applyOps", emptyList<OpStatus>(), CommandStatus("stop", "done", 44.9), 1005.0)
        assertTrue(app.model.stopAction.busy)
        call(app.model, "applyOps", emptyList<OpStatus>(), CommandStatus("stop", "done", 2.0), 1006.0)
        assertEquals(Level.OK, app.model.stopAction.level)
    }

    @Test fun aLateLogEndsOnlyItsOwnRequest() {
        val app = TestApp().linked()
        call(app.model, "setPiLogs", ActionState("b", "Sending…", Level.IDLE, true))
        ask(app, "b")
        fun arrives(op: String) = call(app.model, "bluetoothFile", """{"op":"$op","kind":"pi-log","text":"$op"}""".encodeToByteArray())
        arrives("a")
        wait("the late one is kept") { app.model.phonePiLogs.isNotEmpty() }
        assertTrue(app.model.piLogs.busy && waitsFor(app, "b"))
        // The Pi handed it to its Bluetooth link; that is not yet a file here.
        call(app.model, "applyOps", listOf(OpStatus("b", "logs", "done", "Sent over Bluetooth (12 KB)")), null, 0.0)
        assertTrue(app.model.piLogs.busy && waitsFor(app, "b"))
        arrives("b")
        assertFalse("no second request", waitsFor(app, "b"))
        wait("its own") { app.model.piLogs.level == Level.OK }
    }

    @Test fun aReplacedConnectionSaysNothing() {
        var frames = 0
        val link = BluetoothLink(context, { frames++ }, {}, {})
        val gatts = List(2) { ShadowBluetoothGatt.newInstance(ShadowBluetoothDevice.newInstance("AA:BB:CC:DD:EE:0$it")) }
        link::class.java.getDeclaredField("gatt").apply { isAccessible = true }.set(link, gatts[1])
        val callback = field(link, "callback") as BluetoothGattCallback
        val c = BluetoothGattCharacteristic(BluetoothLink.FRAMES, 0, 0)
        for (g: BluetoothGatt in gatts) { callback.onCharacteristicChanged(g, c, byteArrayOf(1)); callback.onMtuChanged(g, if (g === gatts[0]) 23 else 517, 0) }
        ShadowLooper.idleMainLooper()
        assertEquals(1, frames)
        assertEquals(517, link.mtu)
    }

    @Test fun aMutedBeepLeavesNoCarMessage() {
        shadowOf(context.getSystemService(UiModeManager::class.java)).currentModeType = Configuration.UI_MODE_TYPE_CAR
        for (mute in listOf(false, true)) {
            val app = TestApp().linked()
            app.model.updateSettings { it.copy(carMessages = true, beepStyle = BeepStyle.DUCK) }
            app.model.becameVisible()
            app.report()
            context.getSystemService(NotificationManager::class.java).cancelAll()
            app.report(listOf(ChannelRow(119, 382.9875, 60.0, 0.3, 1, false)), listOf(MatchRow("m$mute", 119, 60.0, 0.3)))
            assertEquals(SoundKind.URGENT, app.model.alerts.first().sound)
            if (mute) {
                // The car answers first, the beep has not begun yet.
                Thread.sleep(100); shadowOf(android.os.Looper.getMainLooper()).idle()
                app.model.setMuted(true); assertNull(app.model.alerts.first().sound) }
            repeat(20) { Thread.sleep(10); shadowOf(android.os.Looper.getMainLooper()).runToNextTask() }
            val messages = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
                .filter { it.extras.containsKey("android.messages") }
            assertEquals(if (mute) 0 else 1, messages.size)
        }
    }
}
