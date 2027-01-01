package me.kavishdevar.librepods.services

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent

private const val CHANNEL = "low_battery"

internal class LowBatteryNotifications(
    private val context: Context,
    private val openApp: PendingIntent
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.low_battery_alerts),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.low_battery_alerts_description)
                // AirPods already play their own low battery tone.
                setSound(null, null)
            }
        )
    }

    suspend fun observe(device: AppleDevice) {
        val tracker = LowBatteryTracker()
        val id = device.macAddress.toNotificationId()
        try {
            device.state.map { it.battery }.distinctUntilChanged()
                .combine(device.connectionState) { batteries, connection ->
                    tracker.update(connection, batteries)
                }
                .filterNotNull()
                .collect { action ->
                    when (action) {
                        LowBatteryAction.Dismiss -> manager.cancel(CHANNEL, id)
                        is LowBatteryAction.Show -> show(id, device.metadata.value.name, action.battery)
                    }
                }
        } finally {
            manager.cancel(CHANNEL, id)
        }
    }

    private fun show(id: Int, name: String, battery: Battery) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val message = when (battery.component) {
            BatteryComponent.LEFT -> R.string.low_battery_left
            BatteryComponent.RIGHT -> R.string.low_battery_right
            BatteryComponent.HEADSET -> R.string.low_battery_headset
            BatteryComponent.CASE -> return
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_airpods)
            .setContentTitle(context.getString(R.string.low_battery_title, name.ifBlank { "AirPods" }))
            .setContentText(context.getString(message, battery.level))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000L)
            .build()
        // Use a tag so the warning never replaces the device's ongoing controls.
        manager.notify(CHANNEL, id, notification)
    }
}
