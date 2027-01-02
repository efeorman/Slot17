package nl.slot17.app

import android.Manifest
import android.app.Service
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import nl.slot17.core.Sighting
import nl.slot17.core.tr

/**
 * Keeps Slot17 listening with the screen off: a foreground service with the ongoing notice, and a
 * partial wake lock so the link and the sound timers keep running. On iPhone the audio session does
 * this. It stops when the app goes to sleep after parking (Settings, Behaviour).
 */
class LinkService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Without the notice Android may not keep this alive, and a lock without listening only costs the battery.
        runCatching { foreground() }.onFailure {
            (application as Slot17App).model.serviceFailed(it)
            stopSelf()
            return
        }
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "slot17:listening").apply { acquire() }
        (application as Slot17App).model.serviceRunning = true
    }

    /** Android refuses a kind of work whose permission went away: then the sound alone, which needs none. */
    private fun foreground() {
        for ((place, device) in listOf(true to true, false to true, true to false)) if (runCatching { foreground(place, device) }.isSuccess) return
        foreground(place = false, device = false)
    }

    private fun foreground(place: Boolean, device: Boolean) {
        val model = (application as Slot17App).model
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (place && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        // Android 14 asks for a type per kind of work; this one needs Nearby devices allowed (BLUETOOTH_CONNECT).
        if (device && Build.VERSION.SDK_INT >= 31 && model.bluetooth.paired &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        val notification = LiveNotification.build(this, model.liveNotice())
        if (Build.VERSION.SDK_INT >= 29) startForeground(Notices.LIVE_ID, notification, type)
        else startForeground(Notices.LIVE_ID, notification)
    }

    /**
     * Also at every return to the app: Location or Bluetooth may have been allowed since. Not started again by Android
     * after it stopped the app: nothing would listen then, until the person opens it.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { foreground() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        (application as Slot17App).model.serviceRunning = false
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, LinkService::class.java)) }
                .onFailure { (context.applicationContext as? Slot17App)?.model?.serviceFailed(it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LinkService::class.java))
        }
    }
}

/** The buttons in the ongoing notice and on the home screen widget. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val model = (context.applicationContext as Slot17App).model
        when (intent.action) {
            MARK -> intent.getStringExtra(LABEL)?.let { name ->
                runCatching { Sighting.Label.valueOf(name) }.getOrNull()?.let {
                    val result: PendingResult? = goAsync()                // the app stays until the note is kept
                    model.markFromWidget(it, System.currentTimeMillis()) { result?.finish() }
                }
            }
            MUTE -> model.setMuted(true)
            UNMUTE -> model.setMuted(false)
        }
    }

    companion object {
        const val MARK = "nl.slot17.app.MARK"
        const val MUTE = "nl.slot17.app.MUTE"
        const val UNMUTE = "nl.slot17.app.UNMUTE"
        const val LABEL = "label"
    }
}

/** Home screen widget: the last sighting, and two buttons for the driver who is not looking. */
class MarkWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        refresh(context, (context.applicationContext as Slot17App).model.widgetLine())

    companion object {
        fun refresh(context: Context, line: String) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, MarkWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_mark).apply {
                // The launcher draws in the phone's direction; these words are in the app's language.
                setInt(R.id.widget_root, "setLayoutDirection", if (Lang.current.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
                setTextViewText(R.id.widget_status, line)
                setTextViewText(R.id.widget_police, tr("Saw police"))
                setTextViewText(R.id.widget_nothing, tr("Saw nothing"))
                setOnClickPendingIntent(R.id.widget_police, Notices.action(context, 11, ActionReceiver.MARK, Sighting.Label.POLICE))
                setOnClickPendingIntent(R.id.widget_nothing, Notices.action(context, 12, ActionReceiver.MARK, Sighting.Label.NOTHING))
                setOnClickPendingIntent(R.id.widget_title, Notices.openApp(context))
            }
            manager.updateAppWidget(ids, views)
        }
    }
}

/** Quick Settings tiles, the Android counterpart of the iPhone's Control Center controls. */
abstract class MarkTile(private val mark: Sighting.Label) : TileService() {
    private val title get() = if (mark == Sighting.Label.POLICE) tr("Saw police") else tr("Saw nothing")

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = title
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Slot17"
            updateTile()
        }
    }

    override fun onClick() {
        (application as Slot17App).model.markFromWidget(mark, System.currentTimeMillis()) { words ->
            qsTile?.apply {
                state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= 29) subtitle = words
                updateTile()
            }
        }
    }
}

/** After a change of language Android asks each tile for its words again. */
fun refreshTiles(context: Context) {
    for (tile in listOf(PoliceTile::class.java, NothingTile::class.java)) {
        runCatching { TileService.requestListeningState(context, ComponentName(context, tile)) }
    }
}

class PoliceTile : MarkTile(Sighting.Label.POLICE)
class NothingTile : MarkTile(Sighting.Label.NOTHING)
