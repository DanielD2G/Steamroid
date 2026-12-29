package com.droiddeck.launcher.agent

import android.content.Context

object AgentAccess {
    const val MAX_REQUEST_CHARS = 256 * 1024
    private const val PREFS = "agent"
    private const val KEY_COMMANDS = "commands"

    const val PROTECTED_PREFS = PREFS

    fun commandsEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_COMMANDS, true)

    fun setCommandsEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(KEY_COMMANDS, enabled).apply()

    fun reset(context: Context) = prefs(context).edit().remove(KEY_COMMANDS).apply()

    fun requireCommands(context: Context) {
        if (!commandsEnabled(context)) throw AgentException(
            "AGENT_COMMANDS_DISABLED",
            "droiddeckctl is off: turn on Setup > Developer > droiddeckctl on the device",
        )
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

class AgentException(val code: String, message: String) : RuntimeException(message)
