package com.droiddeck.launcher.gpu

import android.content.Context
import android.os.Build
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.DeviceSupport
import com.droiddeck.launcher.core.FileUtils
import java.io.File

/** The device's GPU. [model] is an Adreno's number, 0 when nothing tells it or it is another maker's. */
data class GpuInfo(val name: String, val model: Int) {
    /** Black runs on any Vulkan driver and is tested on these. */
    val tested: Boolean get() = model in 800..899

    fun displayName(context: Context): String = name.ifEmpty { context.getString(R.string.gpu_this_gpu) }

    companion object {
        fun detect(): GpuInfo {
            if (!DeviceSupport.adreno()) return GpuInfo(Build.HARDWARE.takeUnless { it == Build.UNKNOWN }.orEmpty(), 0)
            val model = threeDigits(FileUtils.readString(File("/sys/class/kgsl/kgsl-3d0/gpu_model")).orEmpty()).takeIf { it > 0 } ?: platformModel()
            return GpuInfo(if (model > 0) "Adreno $model" else "Adreno", model)
        }

        internal fun threeDigits(text: String): Int =
            Regex("""(?i)\badreno\s*(?:\(TM\)\s*)?(\d{3})(?!\d)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        private val PLATFORMS = mapOf(
            "msmnile" to 640, "kona" to 650, "lahaina" to 660, "taro" to 730, "cape" to 730,
            "kalama" to 740, "pineapple" to 750, "sun" to 830,
        )

        internal fun platformModel(
            platform: String = systemProperty("ro.board.platform"),
            qtiSocName: String = systemProperty("ro.vendor.qti.soc_name"),
        ): Int = PLATFORMS[platform.lowercase()] ?: PLATFORMS[qtiSocName.lowercase()] ?: 0

        fun systemProperty(name: String): String = try {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as? String ?: ""
        } catch (_: Exception) {
            ""
        }
    }
}
