package com.droiddeck.launcher.stores

import java.io.File
import com.droiddeck.launcher.frontend.AddedGames

object StoreExe {
    fun pickWindows(folder: File, hint: String?, title: String): String {
        val games = AddedGames.candidates(folder).filter { it.extension.equals("exe", true) && inside(folder, it) }
        fun key(name: String) = name.lowercase().filter { it.isLetterOrDigit() }
        val target = hint?.replace('\\', '/')?.trimStart('/')
        val best = games.find { it.relativeTo(folder).invariantSeparatorsPath.equals(target, true) }
            ?: games.find { key(it.nameWithoutExtension) == key(title) }
            ?: games.firstOrNull() ?: return ""
        return best.relativeTo(folder).invariantSeparatorsPath
    }

    /** Whether [f], with any links resolved, is inside [root]: a link out of the game folder is never the program. */
    internal fun inside(root: File, f: File): Boolean = runCatching {
        val base = root.canonicalPath
        f.canonicalPath.let { it == base || it.startsWith(base + File.separator) }
    }.getOrDefault(false)
}
