package com.droiddeck.launcher.black

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File

/** A program that the app started, with every one that it started in turn, as Android's own list of processes tells. */
internal object ProcessTree {
    private const val TRIES = 5
    private val PID = Regex("pid=(\\d+)")

    fun pid(process: Process): Int = PID.find(process.toString())?.groupValues?.get(1)?.toInt() ?: 0

    /** Stops them where they are, with all they have in memory. False when it cannot. */
    fun stop(root: Int): Boolean {
        // One that was just starting another may leave it behind, so it looks again until all of them stand still.
        repeat(TRIES) {
            val moving = of(root).filterNot { state(it) in "Tt" }
            if (moving.isEmpty()) return true
            for (pid in moving) if (!signal(pid, OsConstants.SIGSTOP) && pid == root) return false
        }
        return true
    }

    fun go(root: Int) { for (pid in of(root).asReversed()) signal(pid, OsConstants.SIGCONT) }

    private fun signal(pid: Int, signal: Int): Boolean = try {
        Os.kill(pid, signal)
        true
    } catch (e: ErrnoException) {
        false
    }

    /** [root] first and each program after the one that started it. */
    private fun of(root: Int): List<Int> {
        val parents = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.mapNotNull { pid -> stat(pid)?.let { pid to parent(it) } }.toMap()
        return below(root, parents)
    }

    internal fun below(root: Int, parents: Map<Int, Int>): List<Int> {
        if (root !in parents) return emptyList()
        val found = mutableListOf(root)
        var next = 0
        while (next < found.size) {
            val of = found[next++]
            parents.forEach { (pid, parent) -> if (parent == of && pid !in found) found += pid }
        }
        return found
    }

    private fun stat(pid: Int): String? = runCatching { File("/proc/$pid/stat").readText() }.getOrNull()

    private fun state(pid: Int): Char = stat(pid)?.let(::state) ?: 'T'

    /** The name is in parentheses and may hold anything, those included. */
    internal fun state(stat: String): Char = stat.substring(stat.lastIndexOf(')') + 2)[0]

    internal fun parent(stat: String): Int = stat.substring(stat.lastIndexOf(')') + 2).split(' ')[1].toInt()
}
