package nl.slot17.app

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.car.app.model.CarColor
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.car.app.notification.CarPendingIntent
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import nl.slot17.app.ui.DarkPalette
import nl.slot17.core.Sighting
import nl.slot17.core.tr

/**
 * A beep as a pop-up on the car's screen, also over the map. Android Auto spaces out the changes of a page while driving;
 * a notification is not a change of a page. Only in the build for Google Play, with [Slot17CarService].
 */
class CarPopup(private val context: Context) {
    fun post(title: String, text: String, look: CarPicture.Look, shownMs: Long = SHOWN_MS) {
        val open = CarPendingIntent.getCarApp(context, 51, Intent(Intent.ACTION_VIEW).setComponent(ComponentName(context, Slot17CarService::class.java)),
            PendingIntent.FLAG_UPDATE_CURRENT)
        val picture = CarPicture.draw(look, 256, Lang.current.rtl)
        val police = Notices.action(context, 11, ActionReceiver.MARK, Sighting.Label.POLICE)
        val nothing = Notices.action(context, 12, ActionReceiver.MARK, Sighting.Label.NOTHING)
        CarNotificationManager.from(context).notify(ID, NotificationCompat.Builder(context, AutoMessages.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_slot17).setContentTitle(title).setContentText(text).setLargeIcon(picture)
            .setCategory(NotificationCompat.CATEGORY_EVENT).setContentIntent(Notices.openApp(context)).setAutoCancel(true)
            .setTimeoutAfter(shownMs)
            .extend(CarAppExtender.Builder()
                .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH).setContentTitle(title).setContentText(text).setLargeIcon(picture)
                .setColor(CarColor.createCustom(DarkPalette.strongFill.toArgb(), DarkPalette.strongFill.toArgb())).setContentIntent(open)
                .addAction(R.drawable.ic_stat_slot17, tr("Saw police"), police).addAction(R.drawable.ic_stat_slot17, tr("Saw nothing"), nothing)
                .build()))
    }

    /** Another Pi, or the demo: its buttons would note something for the wrong one. */
    fun clear() = NotificationManagerCompat.from(context).cancel(ID)

    companion object {
        const val ID = 19
        /** Gone after this: an old signal must not look new. */
        const val SHOWN_MS = 12_000L
    }
}
