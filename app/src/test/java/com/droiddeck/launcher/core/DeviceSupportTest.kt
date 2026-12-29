package com.droiddeck.launcher.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceSupportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun present(name: String): File = tmp.newFile(name)
    private fun absent(name: String): File = File(tmp.root, name)

    @Test fun adrenoIsFoundByTheKgslNodeWhenSysfsAndTheHalPathAreHidden() {
        assertTrue(DeviceSupport.adreno(present("kgsl-3d0"), absent("sysfs"), absent("vulkan.adreno.so")))
    }

    @Test fun adrenoIsStillFoundBySysfsAlone() {
        assertTrue(DeviceSupport.adreno(absent("kgsl-3d0"), present("sysfs"), absent("vulkan.adreno.so")))
    }

    @Test fun adrenoIsStillFoundByTheHalAlone() {
        assertTrue(DeviceSupport.adreno(absent("kgsl-3d0"), absent("sysfs"), present("vulkan.adreno.so")))
    }

    @Test fun aGpuWithoutKgslOrTheAdrenoHalIsNotAdreno() {
        assertFalse(DeviceSupport.adreno(absent("kgsl-3d0"), absent("sysfs"), absent("vulkan.adreno.so")))
    }
}
