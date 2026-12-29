package com.droiddeck.launcher.gpu

import org.junit.Assert.assertEquals
import org.junit.Test

class GpuDetectionTest {
    @Test fun modelIsParsedOnlyFromAnAdrenoName() {
        assertEquals(650, GpuInfo.threeDigits("Adreno650"))
        assertEquals(830, GpuInfo.threeDigits("Adreno (TM) 830"))
        assertEquals(740, GpuInfo.threeDigits("Adreno740v2"))
        assertEquals(618, GpuInfo.threeDigits("  adreno 618  "))
        assertEquals(750, GpuInfo.threeDigits("Adreno (TM) 750 (Qualcomm)"))
        assertEquals(0, GpuInfo.threeDigits(""))
        assertEquals(0, GpuInfo.threeDigits("   "))
        assertEquals(0, GpuInfo.threeDigits("Adreno"))
        assertEquals(0, GpuInfo.threeDigits("Adreno 65"))
        assertEquals(850, GpuInfo.threeDigits("Adreno850v2"))
        assertEquals(850, GpuInfo.threeDigits("Adreno (TM) 850"))
        assertEquals(0, GpuInfo.threeDigits("44051431"))
        assertEquals(0, GpuInfo.threeDigits("0x2a02be7"))
        assertEquals(0, GpuInfo.threeDigits("Adreno 8500"))
        assertEquals(0, GpuInfo.threeDigits("Mali-G850"))
    }

    @Test fun platformCodeNamesIncludingCaseAndUnknowns() {
        assertEquals(640, GpuInfo.platformModel("msmnile"))
        assertEquals(650, GpuInfo.platformModel("kona"))
        assertEquals(660, GpuInfo.platformModel("LAHAINA"))
        assertEquals(730, GpuInfo.platformModel("taro"))
        assertEquals(730, GpuInfo.platformModel("cape"))
        assertEquals(830, GpuInfo.platformModel("Sun"))
        assertEquals(0, GpuInfo.platformModel(""))
        assertEquals(0, GpuInfo.platformModel("exynos2400"))
        assertEquals(0, GpuInfo.platformModel("sm6150"))
        assertEquals(0, GpuInfo.platformModel("sm7150"))
        assertEquals(0, GpuInfo.platformModel(" kona "))
    }
}
