package nl.slot17.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import nl.slot17.core.FaultNotices
import nl.slot17.core.Sighting
import nl.slot17.core.tr

/** Notification channels and the notices the app posts. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var nextId = 100

    init { makeChannels() }

    /** Made again after a change of language: Android keeps the settings and takes the new names. */
    fun makeChannels() {
        manager.createNotificationChannels(listOf(
            NotificationChannel(LIVE, tr("While listening"), NotificationManager.IMPORTANCE_LOW).apply {
                description = tr("The ongoing notification while Slot17 listens: strongest channel, last sound and buttons.")
                setShowBadge(false)
            },
            NotificationChannel(FAULTS, tr("Pi faults"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = tr("When the detector stops, the receiver hears almost nothing or the Pi has a problem, and when all is well again.")
            },
            NotificationChannel(UPDATES, tr("Updates"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = tr("A new app or Pi version is out.")
            },
        ))
    }

    val allowed: Boolean
        get() = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    val permission: String get() = if (allowed && manager.areNotificationsEnabled()) "Allowed" else "Not allowed"

    /** The ongoing notice can be seen: allowed, and its own kind not switched off in Android's settings. */
    val liveAllowed: Boolean
        get() = allowed && manager.areNotificationsEnabled() && manager.getNotificationChannel(LIVE)?.importance != NotificationManager.IMPORTANCE_NONE

    /** It stands in Android's list now: from Android 14 a person can swipe it away while Slot17 listens. */
    val liveShown: Boolean get() = runCatching { manager.activeNotifications.any { it.id == LIVE_ID } }.getOrDefault(false)

    fun postFault(notice: FaultNotices.Notice) = post(FAULTS, show(notice.title), show(notice.body))

    fun postUpdate(text: String) = post(UPDATES, tr("Slot17: update available"), show("New: $text. See Settings, About."))

    private fun post(channel: String, title: String, body: String) {
        if (!allowed) return
        manager.notify(nextId++, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_slot17)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build())
    }

    companion object {
        const val LIVE = "live"
        const val FAULTS = "faults"
        const val UPDATES = "updates"
        const val LIVE_ID = 17

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun action(context: Context, code: Int, action: String, label: Sighting.Label? = null): PendingIntent =
            PendingIntent.getBroadcast(context, code, Intent(context, ActionReceiver::class.java).setAction(action).apply {
                label?.let { putExtra(ActionReceiver.LABEL, it.name) }
            }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** What the ongoing notice shows; built by the model, drawn here. */
data class LiveNotice(
    val title: String,
    val text: String,
    val muted: Boolean,
    /** A new beep, a problem or STRONG: shown at once instead of waiting for the next regular update. */
    val important: Boolean,
    /** With the readings and the three buttons, or only whether Slot17 listens. */
    val details: Boolean = true,
)

object LiveNotification {
    fun build(context: Context, n: LiveNotice): Notification {
        val b = Notification.Builder(context, Notices.LIVE)
            .setSmallIcon(R.drawable.ic_stat_slot17)
            .setContentTitle(n.title)
            .setContentText(n.text)
            .setStyle(Notification.BigTextStyle().bigText(n.text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(Notices.openApp(context))
        if (n.details) b.addAction(Notification.Action.Builder(null, tr("Saw police"),
                Notices.action(context, 1, ActionReceiver.MARK, Sighting.Label.POLICE)).build())
            .addAction(Notification.Action.Builder(null, tr("Saw nothing"),
                Notices.action(context, 2, ActionReceiver.MARK, Sighting.Label.NOTHING)).build())
            .addAction(Notification.Action.Builder(null, if (n.muted) tr("Unmute") else tr("Mute 30 s"),
                // Each says what it does, so a button from before the last change never does the opposite.
                Notices.action(context, 3, if (n.muted) ActionReceiver.UNMUTE else ActionReceiver.MUTE)).build())
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        // Android 16's Live Updates: asked for by name, so older SDKs simply skip it.
        runCatching { b.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true) }
        return b.build()
    }
}
