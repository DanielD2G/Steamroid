package com.droiddeck.launcher.core

import android.content.Context
import android.os.Build
import com.droiddeck.launcher.R
import java.io.File

object DeviceSupport {
    private val adrenoGpu by lazy {
        adreno(File("/dev/kgsl-3d0"), File("/sys/class/kgsl/kgsl-3d0"), File("/vendor/lib64/hw/vulkan.adreno.so"))
    }

    fun adreno(): Boolean = adrenoGpu

    internal fun adreno(kgslNode: File, kgslSysfs: File, adrenoHal: File): Boolean =
        kgslNode.exists() || kgslSysfs.exists() || adrenoHal.exists()

    fun gpuName(context: Context): String {
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN } else null
        return soc?.let { "$it (${Build.HARDWARE})" } ?: Build.HARDWARE.ifBlank { context.getString(R.string.gpu_this_gpu) }
    }

    fun lowLatencyWifiSafe(): Boolean = Build.VERSION.SDK_INT < 31 || Build.SOC_MODEL != "CQ8725S"
}
