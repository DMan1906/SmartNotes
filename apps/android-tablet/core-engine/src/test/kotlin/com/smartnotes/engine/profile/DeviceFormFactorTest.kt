package com.smartnotes.engine.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceFormFactorTest {

    @Test
    fun detectsPhoneWhenSmallestScreenWidthBelow600dp() {
        val detected = DeviceFormFactorResolver.resolve(
            smallestScreenWidthDp = 412,
            windowWidthDp = 412,
            override = FormFactorOverride.AUTO,
        )
        assertEquals(DeviceFormFactor.PHONE, detected)
    }

    @Test
    fun detectsPhoneInNarrowSplitScreenOnTablet() {
        val detected = DeviceFormFactorResolver.resolve(
            smallestScreenWidthDp = 800,
            windowWidthDp = 460,
            override = FormFactorOverride.AUTO,
        )
        assertEquals(DeviceFormFactor.PHONE, detected)
    }

    @Test
    fun detectsTabletOnXiaomiPad8ProFullScreen() {
        val detected = DeviceFormFactorResolver.resolve(
            smallestScreenWidthDp = 840,
            windowWidthDp = 1280,
            override = FormFactorOverride.AUTO,
        )
        assertEquals(DeviceFormFactor.TABLET, detected)
    }

    @Test
    fun respectsManualOverrideInSettings() {
        assertEquals(
            DeviceFormFactor.PHONE,
            DeviceFormFactorResolver.resolve(840, 1280, FormFactorOverride.FORCE_PHONE),
        )
        assertEquals(
            DeviceFormFactor.TABLET,
            DeviceFormFactorResolver.resolve(412, 412, FormFactorOverride.FORCE_TABLET),
        )
    }
}
