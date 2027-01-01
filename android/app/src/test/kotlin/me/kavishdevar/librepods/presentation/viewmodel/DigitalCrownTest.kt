package me.kavishdevar.librepods.presentation.viewmodel

import me.kavishdevar.librepods.core.bluetooth.aacp.packet.ControlCommandPacket
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AppleMetadata
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.core.devices.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DigitalCrownTest {
    private val max = AppleUiState(
        metadata = AppleMetadata(model = AirPodsModel.AIRPODS_MAX_USBC),
        connectionState = ConnectionState.CONNECTED
    )
    private val id = ControlCommandIdentifier.CROWN_ROTATION_DIRECTION

    @Test
    fun onlyAirPodsMaxModelsExposeTheControl() {
        val maxModels = setOf(
            AirPodsModel.AIRPODS_MAX_LIGHTNING,
            AirPodsModel.AIRPODS_MAX_USBC,
            AirPodsModel.AIRPODS_MAX_2
        )
        val state = AppleState(controlStates = mapOf(id to byteArrayOf(1)))
        val visible = AirPodsModel.entries.filter { model ->
            max.copy(state = state, metadata = AppleMetadata(model = model)).digitalCrownReversed != null
        }
        assertEquals(maxModels, visible.toSet())
    }

    @Test
    fun followsPaddedReportsInBothDirections() {
        for ((value, expected) in listOf(1 to true, 2 to false)) {
            val packet = ControlCommandPacket.parse(
                byteArrayOf(4, 0, 4, 0, 9, 0, 0x1C, value.toByte(), 0, 0, 0)
            )
            val command = packet.controlCommand
            val state = AppleState(controlStates = mapOf(command.identifier to command.value))
            assertEquals(expected, max.copy(state = state).digitalCrownReversed)
        }
    }

    @Test
    fun missingAndUnexpectedReportsDoNotGuessADirection() {
        assertNull(max.digitalCrownReversed)
        for (bytes in listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(3), byteArrayOf(1, 2))) {
            val state = AppleState(controlStates = mapOf(id to bytes))
            assertNull(max.copy(state = state).digitalCrownReversed)
        }
    }

    @Test
    fun cachedReportsCannotEnableTheSwitchOffline() {
        val state = AppleState(controlStates = mapOf(id to byteArrayOf(2)))
        for (connection in ConnectionState.entries - ConnectionState.CONNECTED) {
            assertNull(max.copy(state = state, connectionState = connection).digitalCrownReversed)
        }
    }
}
