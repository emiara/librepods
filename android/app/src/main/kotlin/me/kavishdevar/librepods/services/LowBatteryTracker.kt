package me.kavishdevar.librepods.services

import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ConnectionState

internal sealed interface LowBatteryAction {
    data class Show(val battery: Battery) : LowBatteryAction
    data object Dismiss : LowBatteryAction
}

/** One tracker per device. Partial reports may omit the bud that triggered the last alert. */
internal class LowBatteryTracker {
    private val thresholds = intArrayOf(5, 10, 20)
    private val warned = mutableMapOf<BatteryComponent, Int>()

    fun update(connection: ConnectionState, batteries: Set<Battery>): LowBatteryAction? {
        val previous = warned.values.minOrNull()
        if (connection != ConnectionState.CONNECTED) {
            warned.clear()
            return if (previous != null) LowBatteryAction.Dismiss else null
        }

        var lowest: Battery? = null
        for (battery in batteries) {
            val component = battery.component
            // The app also retains nearby devices' BLE readings between connections.
            if (component == BatteryComponent.CASE || battery.source != BatterySource.AACP) continue
            when (battery.status) {
                BatteryStatus.UNKNOWN -> continue
                BatteryStatus.NOT_CHARGING -> if (battery.level !in 0..100) continue
                BatteryStatus.CHARGING, BatteryStatus.OPTIMIZED_CHARGING, BatteryStatus.DISCONNECTED -> {
                    warned.remove(component)
                    continue
                }
            }

            // A one-point bounce above a threshold shouldn't trigger the same warning twice.
            val last = warned[component]
            val threshold = thresholds.firstOrNull { limit ->
                val margin = if (last != null && last <= limit) 1 else 0
                battery.level <= limit + margin
            }
            if (threshold == null) {
                warned.remove(component)
            } else {
                warned[component] = threshold
                if (lowest == null || battery.level < lowest.level) lowest = battery
            }
        }

        val current = warned.values.minOrNull()
        return when {
            current == previous -> null
            current == null || (previous != null && current > previous) -> LowBatteryAction.Dismiss
            lowest != null -> LowBatteryAction.Show(lowest)
            else -> null
        }
    }
}
