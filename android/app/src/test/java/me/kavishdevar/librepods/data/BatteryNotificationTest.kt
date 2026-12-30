/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.data

import me.kavishdevar.librepods.bluetooth.BleBattery
import me.kavishdevar.librepods.bluetooth.decodeBleBattery
import me.kavishdevar.librepods.presentation.overlays.popupLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryNotificationTest {
    private val notification = AirPodsNotifications.BatteryNotification()

    @Test
    fun bleChargingBitIsIndependentOfThePercentage() {
        for (level in 0..100) {
            assertEquals(BleBattery(level, false), decodeBleBattery(level.toByte()))
            assertEquals(BleBattery(level, true), decodeBleBattery((level or 0x80).toByte()))
        }
        for (level in 101..127) {
            assertNull(decodeBleBattery(level.toByte()))
            assertNull(decodeBleBattery((level or 0x80).toByte()))
        }
    }

    @Test
    fun missingBleReadingsStayHiddenUntilAnUpdateArrives() {
        notification.setBatteryDirect(1, false, null, true, null, false)
        val (_, right, case) = notification.getBattery()
        assertEquals(BatteryStatus.DISCONNECTED, right.status)
        assertEquals(BatteryStatus.DISCONNECTED, case.status)

        notification.setBatteryDirect(null, false, 82, true, 65, false)
        val updated = notification.getBattery()
        assertEquals(BatteryStatus.DISCONNECTED, updated[0].status)
        assertEquals(Battery(BatteryComponent.RIGHT, 82, BatteryStatus.CHARGING), updated[1])
        assertEquals(Battery(BatteryComponent.CASE, 65, BatteryStatus.NOT_CHARGING), updated[2])
    }

    @Test
    fun unavailableEarbudDoesNotHideValidLowOrEmptyBatteries() {
        notification.setBatteryDirect(1, false, 127, true, 0, false)

        val (left, right, case) = notification.getBattery()
        assertEquals("1%", left.popupLabel("").trim())
        assertEquals("", right.popupLabel("R"))
        assertEquals("0%", case.popupLabel("").trim())
    }

    @Test
    fun popupRejectsInvalidLevelsEvenWhenReceivedDirectlyByBroadcast() {
        for (level in listOf(-1, 101, 127, 255)) {
            val battery = Battery(BatteryComponent.RIGHT, level, BatteryStatus.CHARGING)
            assertEquals("", battery.popupLabel("R"))
        }
    }

    @Test
    fun invalidPacketLevelsAreIgnoredPerComponentEvenWhenRightComesFirst() {
        notification.setBattery(byteArrayOf(
            4, 0, 4, 0, 4, 0, 3,
            2, 1, 127, 2, 1,
            4, 1, 100, 5, 1,
            8, 1, 0xff.toByte(), 2, 1
        ))

        val (left, right, case) = notification.getBattery()
        assertEquals(Battery(BatteryComponent.LEFT, 100, BatteryStatus.OPTIMIZED_CHARGING), left)
        assertEquals(Battery(BatteryComponent.RIGHT, 0, BatteryStatus.DISCONNECTED), right)
        assertEquals(Battery(BatteryComponent.CASE, 0, BatteryStatus.DISCONNECTED), case)
    }

    @Test
    fun missingPacketLevelDoesNotChangeChargingStateForAudioRouting() {
        notification.setBattery(byteArrayOf(
            4, 0, 4, 0, 4, 0, 3,
            4, 1, 101, 1, 1,
            2, 1, 80, 1, 1,
            8, 1, 65, 2, 1
        ))

        assertTrue(notification.bothPodsCharging)
        assertEquals(BatteryStatus.DISCONNECTED, notification.getBattery().first().status)
    }
}
