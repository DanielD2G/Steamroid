package com.droiddeck.launcher.storage

import java.io.File

/** Reads Steam's own record of each game, an appmanifest file. */
object SteamStorage {
    /** Valve's tools for running games on Linux, which its client installed as if they were games. */
    private val VALVE_TOOLS = setOf(
        228980, 858280, 961940, 1054830, 1070560, 1113280, 1161040, 1245040, 1391110, 1420170, 1493710, 1580130, 1628350, 1826330,
        1887720, 2180100, 2348590, 2805730, 3029110, 3127680, 3658110, 4183110, 4185400, 4427310, 4628710, 4628740, 4690330,
    )

    private val APP_ID = Regex("^\\s*\"appid\"\\s*\"(\\d+)\"", RegexOption.MULTILINE)
    private val NAME = Regex("^\\s*\"name\"\\s*\"([^\"]*)\"", RegexOption.MULTILINE)
    private val INSTALL_DIR = Regex("^\\s*\"installdir\"\\s*\"([^\"]*)\"", RegexOption.MULTILINE)
    private val STATE = Regex("^\\s*\"StateFlags\"\\s*\"(\\d+)\"", RegexOption.MULTILINE)
    private val LAST_PLAYED = Regex("^\\s*\"LastPlayed\"\\s*\"(\\d+)\"", RegexOption.MULTILINE)
    private val MANIFEST = Regex("appmanifest_(\\d+)\\.acf")

    data class Manifest(
        val file: File, val appId: Int, val name: String, val installDir: String?,
        val installed: Boolean, val lastPlayed: Long,
    )

    fun parseManifest(file: File, text: String): Manifest? {
        val id = APP_ID.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: MANIFEST.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val dir = INSTALL_DIR.find(text)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it }
        return Manifest(
            file, id, NAME.find(text)?.groupValues?.get(1)?.trim().orEmpty(), dir,
            (STATE.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0) and 4 != 0,
            LAST_PLAYED.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L,
        )
    }

    /** The records in [steamapps] that can be read. */
    fun manifests(steamapps: File): List<Manifest> = steamapps.listFiles { f -> MANIFEST.matches(f.name) && f.isFile }.orEmpty()
        .sortedBy { it.name }.mapNotNull { f -> runCatching { parseManifest(f, f.readText()) }.getOrNull() }

    /** Every game [steamapps] names, installed or on its way; null when one could not be told. */
    fun listed(steamapps: File): Set<Int>? {
        val names = steamapps.list() ?: return null
        return names.filter { it.startsWith("appmanifest_") }.mapNotNull { MANIFEST.find(it)?.groupValues?.get(1)?.toIntOrNull() }.toSet() +
            File(steamapps, "downloading").list().orEmpty().mapNotNull { it.toIntOrNull() }
    }

    fun isTool(m: Manifest): Boolean = m.appId in VALVE_TOOLS ||
        m.installDir?.let { it.startsWith("Proton ") || it.startsWith("SteamLinuxRuntime") } == true
}
