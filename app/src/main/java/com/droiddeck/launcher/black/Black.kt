package com.droiddeck.launcher.black

import android.content.Context
import android.os.Build
import com.droiddeck.launcher.steam.SteamFiles
import java.io.File

/** Steamroid runs Windows games with Black. */
object Black {
    /** Black's display server needs SurfaceControl's release fences and frame rates. */
    const val MIN_SDK = 31

    val supported: Boolean get() = Build.VERSION.SDK_INT >= MIN_SDK

    fun bundled(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libblackrun.so")

    fun bundledScreen(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libscreen.so")

    fun socket(context: Context): String = "${context.packageName}.black"

    fun logs(context: Context): File = SteamFiles.logs(context)
}
