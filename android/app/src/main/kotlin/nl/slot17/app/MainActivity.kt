package nl.slot17.app

import android.Manifest
import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import nl.slot17.app.ui.MainScreen
import nl.slot17.app.ui.Nav
import nl.slot17.app.ui.Slot17Theme
import nl.slot17.app.ui.dashboardShown

class Slot17App : Application() {
    lateinit var model: AppModel
        private set

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Lang.update(this)                           // the phone's language, or the app's own in Android's settings
    }

    override fun onCreate() {
        super.onCreate()
        val first = FirstStart.check(this)          // before anything below writes a file
        Lang.start(this)
        model = AppModel(this, first)
        Lang.onChange = { model.languageChanged() }
    }
}

class MainActivity : ComponentActivity() {
    private val model get() = (application as Slot17App).model

    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { model.noticePermissionChanged() }
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        asked = savedInstanceState?.getBoolean(ASKED) ?: false
        setContent {
            val dark = model.settings.darkMode
            // The bars' clock and icons, and the window behind the app, go with the app's choice, not the phone's.
            LaunchedEffect(dark) {
                val none = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(none) else SystemBarStyle.light(none, none)
                enableEdgeToEdge(bars, bars)
                window.setBackgroundDrawableResource(if (dark) R.color.window_dark else R.color.window_light)
                hideNavigationBar()
            }
            Slot17Theme(dark) {
                val nav = remember { Nav(model) }
                val awake = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE && model.settings.keepScreenOn && dashboardShown(model, nav)
                // The dashboard is for a phone in a holder: it may keep the screen on.
                LaunchedEffect(awake) {
                    if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                // Once per start, and not over the language page: Android shows its question on top of the app.
                LaunchedEffect(model.firstStep) { if (model.firstStep != FirstStart.Step.LANGUAGE) askNotifications() }
                MainScreen(model, nav)
            }
        }
        hideNavigationBar()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKED, asked)
    }

    /** The ongoing notification keeps the listening visible. Every other permission is asked where it is needed. */
    private fun askNotifications() {
        if (asked || Build.VERSION.SDK_INT < 33 || model.notices.allowed) return
        asked = true
        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** The system's navigation bar (its buttons, or the gesture line) stays out of sight under the app's own tabs; a
     *  swipe up from the bottom edge shows it for a moment (1.12.1, the operator's wish for a user's Samsung). The
     *  status bar stays. Android shows the bar again after a dialog or the keyboard, so this runs at every focus. */
    private fun hideNavigationBar() {
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideNavigationBar()
    }

    override fun onResume() {
        super.onResume()
        model.becameVisible()
    }

    override fun onPause() {
        model.becameHidden()
        super.onPause()
    }

    private companion object { const val ASKED = "askedNotifications" }
}
