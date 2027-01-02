package nl.slot17.app

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.MacAddress
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.lang.reflect.Proxy
import java.time.Duration
import kotlinx.serialization.json.JsonObject
import nl.slot17.app.ui.LocalModel
import nl.slot17.app.ui.LocalNav
import nl.slot17.app.ui.Nav
import nl.slot17.app.ui.PairPage
import nl.slot17.app.ui.Route
import nl.slot17.core.Level
import nl.slot17.core.OpStatus
import nl.slot17.core.PairingCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothDevice

/**
 * Setting Bluetooth up, on each Android version's own CompanionDeviceManager: only the system service behind it is a
 * stand-in. Until 1.14.0 "Set up" crashed on Android 8 to 12L, where that class casts its context to an Activity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 31, 32, 33, 35], shadows = [PairingTest.AndroidsOwn::class])
class PairingTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** Empty: Robolectric's own stand-in for the class would hide the crash. */
    @Implements(CompanionDeviceManager::class)
    class AndroidsOwn

    /** The service's side: each search's callback, as Android would hold it. */
    private val searches = mutableListOf<Any>()

    private fun manager(context: Context): CompanionDeviceManager {
        val api = Class.forName("android.companion.ICompanionDeviceManager")
        val service = Proxy.newProxyInstance(api.classLoader, arrayOf(api)) { _, method, args ->
            if (method.name == "associate") searches += args.first { it.javaClass.name.contains("CompanionDeviceManager") }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                else -> null
            }
        }
        val make = CompanionDeviceManager::class.java.declaredConstructors.first { it.parameterTypes.firstOrNull() == api }
        make.isAccessible = true
        return make.newInstance(service, context) as CompanionDeviceManager
    }

    private inner class Screen : Activity() {
        private var own: CompanionDeviceManager? = null
        override fun getSystemService(name: String): Any? =
            if (name == Context.COMPANION_DEVICE_SERVICE) own ?: manager(this).also { own = it } else super.getSystemService(name)
    }

    private val app = RuntimeEnvironment.getApplication()
    private val screen = Screen().also { a ->
        val attach = android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(a, app)
        val field = Activity::class.java.getDeclaredField("mApplication")
        field.isAccessible = true
        field.set(a, app)
    }
    private val asked = mutableListOf<String>()
    private var answerTo: ((ActionState) -> Unit)? = null

    private fun route(withKey: Boolean = true): BluetoothRoute {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP, true)
        return BluetoothRoute(app, Store(app), { kind, _: JsonObject, set -> asked += kind; answerTo = set }, { null }, { _, _ -> }, {}, {})
            .also { if (withKey) it.makeCode() }
    }

    private fun pass(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun answer(search: Any, legacy: String, modern: String, value: Any) {
        val name = if (Build.VERSION.SDK_INT >= 33) modern else legacy
        val method = search.javaClass.declaredMethods.first { it.name == name && it.parameterTypes.size == 1 }
        method.isAccessible = true
        method.invoke(search, value)
        pass()
    }

    private fun found(search: Any) = answer(search, "onSuccess", "onAssociationPending",
        PendingIntent.getActivity(app, 1, Intent("choose"), PendingIntent.FLAG_IMMUTABLE))

    private fun failed(search: Any) = answer(search, "onFailure", "onFailure", "No devices found")

    /** What the closed chooser hands back when [ADDRESS] was picked. */
    private fun picked(): Intent {
        if (Build.VERSION.SDK_INT >= 33) {
            val make = AssociationInfo::class.java.declaredConstructors.filter { AssociationInfo::class.java !in it.parameterTypes }
                .maxBy { it.parameterTypes.size }
            make.isAccessible = true
            var texts = 0
            val info = make.newInstance(*make.parameterTypes.map { type ->
                when (type) {
                    Int::class.javaPrimitiveType -> 1
                    Long::class.javaPrimitiveType -> 1L
                    Boolean::class.javaPrimitiveType -> false
                    String::class.java -> if (texts++ == 0) app.packageName else null
                    MacAddress::class.java -> MacAddress.fromString(ADDRESS)
                    CharSequence::class.java -> "Slot17"
                    else -> null
                }
            }.toTypedArray())
            return Intent().putExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, info as AssociationInfo)
        }
        @Suppress("DEPRECATION")
        val result = ScanResult(ShadowBluetoothDevice.newInstance(ADDRESS) as BluetoothDevice, null, -50, 0L)
        @Suppress("DEPRECATION")
        return Intent().putExtra(CompanionDeviceManager.EXTRA_DEVICE, result)
    }

    private fun setUp(bt: BluetoothRoute) {
        bt.startPairing()
        assertTrue(bt.wantsChooser)
        bt.openChooser(screen)
        pass()
    }

    @Test
    fun setUpOpensTheChooserAndTakesTheChoice() {
        val bt = route()
        setUp(bt)
        assertEquals("one search, and no crash", 1, searches.size)
        assertTrue(bt.pairing.busy)
        found(searches[0])
        assertNotNull(bt.chooser)
        bt.chooserResult(bt.attempt, true, picked())
        assertEquals(ADDRESS, bt.phone.address)
        assertEquals(Level.OK, bt.pairing.level)
        failed(searches[0])                                    // too late: it is set up
        assertEquals(Level.OK, bt.pairing.level)
    }

    @Test
    fun nothingFoundEndsByItself() {
        val bt = route()
        setUp(bt)
        pass(BluetoothRoute.SEARCH_MS - 1_000)
        assertTrue(bt.pairing.busy)
        pass(2_000)
        assertFalse("Set up can be tapped again", bt.pairing.busy)
        assertEquals(BluetoothRoute.NOT_FOUND, bt.pairing.text)
        found(searches[0])                                     // an answer to the search that ended
        assertNull(bt.chooser)
        setUp(bt)
        found(searches[1])
        assertNotNull(bt.chooser)
        failed(searches[0])                                    // the first search again
        assertNotNull("the second one goes on", bt.chooser)
    }

    @Test
    fun theListMayStayOpenAsLongAsItTakes() {
        val bt = route()
        setUp(bt)
        found(searches[0])
        pass(10 * BluetoothRoute.SEARCH_MS)
        bt.chooserResult(bt.attempt, true, picked())
        assertEquals(ADDRESS, bt.phone.address)
    }

    @Test
    fun cancellingAndRefusingCanBeTriedAgain() {
        val bt = route()
        setUp(bt)
        found(searches[0])
        bt.chooserResult(bt.attempt, false, null)
        assertEquals("No Pi was chosen", bt.pairing.text)
        setUp(bt)
        failed(searches[1])
        assertEquals("No devices found", bt.pairing.text)
        assertFalse(bt.pairing.busy)
        bt.permissionRefused()
        assertEquals(Level.BAD, bt.pairing.level)
        assertNull(bt.phone.address)
    }

    @Test
    fun aListThatClosesLateSaysNothingAboutTheNextOne() {
        val bt = route()
        setUp(bt)
        found(searches[0])
        val first = bt.attempt
        failed(searches[0])                                    // Android gave up; its list has yet to close
        setUp(bt)
        found(searches[1])
        bt.chooserResult(first, false, null)
        bt.chooserResult(first, true, picked())
        assertNull(bt.phone.address)
        bt.chooserResult(bt.attempt, true, picked())
        assertEquals(ADDRESS, bt.phone.address)
    }

    /** The pairing page itself: the button, the permission, the Activity it hands over, and the list's answer. */
    @Test
    fun theCardSetsItUp() {
        if (Build.VERSION.SDK_INT >= 31) shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP, true)
        val model = AppModel(app).also { it.stopTickLoop(); it.bluetooth.makeCode() }
        val bt = model.bluetooth
        val name = android.content.ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        host.setContent {
            CompositionLocalProvider(LocalActivity provides screen, LocalModel provides model, LocalNav provides Nav(model)) { PairPage(Route("bt")) }
        }
        compose.onNodeWithText("Pair").performClick()
        compose.waitForIdle()
        assertEquals(1, searches.size)
        found(searches[0])
        compose.waitForIdle()
        assertNull("the page opened the list", bt.chooser)
        val opened = shadowOf(host).nextStartedActivityForResult
        assertEquals("choose", opened.intent.action)
        shadowOf(host).receiveResult(opened.intent, Activity.RESULT_OK, picked())
        compose.waitForIdle()
        assertEquals(ADDRESS, bt.phone.address)
        assertEquals(Level.OK, bt.pairing.level)
    }

    @Test
    fun aRepeatedServerAnswerSearchesOnce() {
        val key = "key:" + PairingCode.key(PairingCode.make())!!.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val bt = route(withKey = false)
        val waiting = BluetoothRoute::class.java.getDeclaredMethod("setPairing", ActionState::class.java)
        waiting.isAccessible = true
        waiting.invoke(bt, ActionState("op1", "Waiting for the Pi…", Level.IDLE, true))
        val done = OpStatus("op1", "bluetooth", "done", key)
        bt.apply(done)
        assertTrue(bt.wantsChooser)
        bt.openChooser(screen)
        repeat(5) { bt.apply(done); bt.openChooser(screen); pass(2_000) }
        assertEquals(1, searches.size)
        found(searches[0])
        repeat(5) { bt.apply(done); bt.openChooser(screen); pass(2_000) }
        assertEquals(1, searches.size)
        bt.chooserResult(bt.attempt, true, picked())
        assertEquals(ADDRESS, bt.phone.address)
    }

    @Test
    fun aPhoneWithoutTheChooserSaysSo() {
        val bt = route()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP, false)
        setUp(bt)
        assertEquals("This phone cannot pair companion devices", bt.pairing.text)
        assertFalse(bt.pairing.busy)
    }

    private companion object {
        const val ADDRESS = "00:11:22:33:44:55"
    }
}
