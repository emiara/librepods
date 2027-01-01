package me.kavishdevar.librepods.services

import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LowBatteryTrackerTest {
    private val tracker = LowBatteryTracker()

    private fun reading(
        level: Int,
        component: BatteryComponent = BatteryComponent.LEFT,
        status: BatteryStatus = BatteryStatus.NOT_CHARGING,
        source: BatterySource = BatterySource.AACP
    ) = Battery(component, level, status, source, timestamp = 1L)

    private fun report(vararg batteries: Battery) =
        tracker.update(ConnectionState.CONNECTED, batteries.toSet())

    @Test
    fun warnsOnceAtEachThresholdDespiteRepeatedReadingsAndSmallFluctuations() {
        val levels = listOf(100, 21, 20, 20, 21, 20, 19, 11, 10, 11, 10, 6, 5, 6, 5, 0)
        val warnings = levels.mapNotNull { report(reading(it)) }
        assertEquals(listOf(20, 10, 5).map { LowBatteryAction.Show(reading(it)) }, warnings)
    }

    @Test
    fun firstLowReadingAndSkippedThresholdsShowTheActualLevelOnlyOnce() {
        val headset = reading(17, BatteryComponent.HEADSET)
        assertEquals(LowBatteryAction.Show(headset), report(headset))
        val critical = headset.copy(level = 4)
        assertEquals(LowBatteryAction.Show(critical), report(critical))
        assertNull(report(critical.copy(timestamp = 2L)))
    }

    @Test
    fun warnsForTheLowerBudWithoutRepeatingWhenTheOtherBudCatchesUp() {
        val right = reading(18, BatteryComponent.RIGHT)
        assertEquals(LowBatteryAction.Show(right), report(reading(22), right))
        assertNull(report(reading(20), right))
        assertNull(report(reading(17)))
        assertEquals(LowBatteryAction.Show(reading(9)), report(right, reading(9)))
        assertNull(report(right.copy(level = 8)))
    }

    @Test
    fun caseUnavailableAndInvalidReadingsNeitherTriggerNorRearmAnotherWarning() {
        val low = reading(9)
        assertEquals(LowBatteryAction.Show(low), report(low))
        assertNull(report())
        assertNull(report(reading(1, BatteryComponent.CASE)))
        assertNull(report(reading(-1)))
        assertNull(report(reading(127)))
        assertNull(report(reading(80, status = BatteryStatus.UNKNOWN)))
        assertNull(report(low))
    }

    @Test
    fun chargingOrDisconnectedComponentsDoNotCompeteWithAnActiveBud() {
        val active = reading(16, BatteryComponent.RIGHT)
        val inactive = reading(1, status = BatteryStatus.CHARGING)
        assertEquals(LowBatteryAction.Show(active), report(inactive, active))
        assertEquals(
            LowBatteryAction.Dismiss,
            report(
                inactive.copy(status = BatteryStatus.OPTIMIZED_CHARGING),
                active.copy(status = BatteryStatus.DISCONNECTED)
            )
        )
        assertNull(report(inactive))
        assertEquals(LowBatteryAction.Show(active), report(active))
    }

    @Test
    fun aRechargeRearmsOnlyThresholdsThatTheBatteryRecoveredPast() {
        report(reading(4))
        assertEquals(LowBatteryAction.Dismiss, report(reading(15)))
        assertEquals(LowBatteryAction.Show(reading(10)), report(reading(10)))
        assertEquals(LowBatteryAction.Dismiss, report(reading(90)))
        assertEquals(LowBatteryAction.Show(reading(19)), report(reading(19)))
    }

    @Test
    fun puttingTheLowestBudInItsCaseClearsItsWarningAndKeepsTheOtherBudsHistory() {
        val left = reading(5)
        val right = reading(14, BatteryComponent.RIGHT)
        assertEquals(LowBatteryAction.Show(left), report(left, right))
        assertEquals(LowBatteryAction.Dismiss, report(left.copy(status = BatteryStatus.CHARGING), right))
        assertNull(report(right))
        val lower = right.copy(level = 10)
        assertEquals(LowBatteryAction.Show(lower), report(lower))
    }

    @Test
    fun invalidAndUnavailableLevelsCannotMasqueradeAsAnEmptyBattery() {
        assertNull(report(reading(-1), reading(127, BatteryComponent.RIGHT)))
        assertNull(report(reading(0, status = BatteryStatus.DISCONNECTED)))
        assertNull(report(reading(0, status = BatteryStatus.UNKNOWN)))
        assertNull(report(reading(0, status = BatteryStatus.OPTIMIZED_CHARGING)))
        assertEquals(LowBatteryAction.Show(reading(0)), report(reading(0)))
    }

    @Test
    fun nearbyAndCachedReadingsDoNotWarnOnConnection() {
        val low = reading(5)
        assertNull(tracker.update(ConnectionState.AVAILABLE, setOf(low)))
        assertNull(report(low.copy(source = BatterySource.CASE_ADVERT)))
        assertNull(report(low.copy(source = BatterySource.BUDS_ADVERT)))
        assertEquals(LowBatteryAction.Show(low), report(low))
        assertEquals(LowBatteryAction.Dismiss, tracker.update(ConnectionState.DISCONNECTED, setOf(low)))
        assertNull(tracker.update(ConnectionState.CONNECTING, setOf(low)))
        assertEquals(LowBatteryAction.Show(low), report(low))
    }

    @Test
    fun devicesHaveIndependentAlertHistory() {
        val low = reading(20)
        assertEquals(LowBatteryAction.Show(low), report(low))
        assertEquals(
            LowBatteryAction.Show(low),
            LowBatteryTracker().update(ConnectionState.CONNECTED, setOf(low))
        )
    }
}
