package me.kavishdevar.librepods.presentation.components.apple

import me.kavishdevar.librepods.core.R
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.DeviceComponent
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryArtworkTest {
    @Test
    fun headsetsNeverUseACaseOrTheEarbudVideo() {
        for (model in AirPodsModel.entries) {
            val spec = AirPodsSpecs.getSpec(model)
            if (spec.components.any { it.type == DeviceComponent.HEADSET }) {
                assertNull(spec.name, spec.caseImageRes)
                assertNotEquals(spec.name, R.raw.airpods_pro_2_prox_loop, spec.videoResId)
            }
        }
    }

    @Test
    fun earbudModelsKeepTheirCaseArtwork() {
        for (model in AirPodsModel.entries) {
            val spec = AirPodsSpecs.getSpec(model)
            if (spec.components.any { it.type == DeviceComponent.CASE }) {
                assertNotNull(spec.name, spec.caseImageRes)
            }
        }
    }
}
