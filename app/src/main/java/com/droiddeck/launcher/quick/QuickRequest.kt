package com.droiddeck.launcher.quick

import org.json.JSONArray
import org.json.JSONObject

/** What tools/black/play.sh asks for. */
data class QuickRequest(
    val id: String, val app: String, val black: String? = null, val env: Map<String, String> = emptyMap(),
    val args: String? = null, val patches: List<String> = emptyList(),
) {
    class Invalid(message: String) : Exception(message)

    companion object {
        private const val MAX_TEXT = 4096
        private const val MAX_ENV = 64
        private val ID = Regex("[0-9a-f]{8,32}")
        private val APP = Regex("[1-9][0-9]{0,9}")
        private val BLACK_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._ -]{0,39}")
        private val ENV_NAME = Regex("BLACK_[A-Z0-9_]{1,60}")
        private val PATCH = Regex("[a-z0-9][a-z0-9-]{0,39}@[1-9][0-9]{0,5}")
        private val FIELDS = setOf("id", "app", "black", "env", "args", "patches")

        /** Set by the launcher from the installed game and the display; another value would point Black elsewhere. */
        private val OWNED = setOf("BLACK_LAB_DIR", "BLACK_OFFSCREEN", "BLACK_PRESENT_FD", "BLACK_PRESENT_UID", "BLACK_STEAM_ROOT",
            "BLACK_GAME_ROOT", "BLACK_GAME_EXE", "BLACK_GAME_ARGS", "BLACK_STEAM_PID")

        /** Whether something other than the launcher may set [name]. */
        fun mayBeSet(name: String): Boolean = ENV_NAME.matches(name) && name !in OWNED

        fun validId(id: String?): Boolean = id != null && ID.matches(id)

        fun parse(text: String): QuickRequest {
            val o = try { JSONObject(text) } catch (e: org.json.JSONException) { throw Invalid("the request is not JSON") }
            o.keys().forEach { if (it !in FIELDS) throw Invalid("unknown field: $it") }
            fun field(name: String): String? = when (val value = o.opt(name)) {
                null -> null
                is String -> value
                else -> throw Invalid("$name must be text")
            }
            val id = field("id")
            if (!validId(id)) throw Invalid("invalid request id")
            val app = field("app") ?: throw Invalid("no app was asked for")
            if (!APP.matches(app) || app.toLong() > UInt.MAX_VALUE.toLong()) throw Invalid("not a Steam app id: $app")
            val black = field("black")
            if (black != null && !BLACK_NAME.matches(black)) throw Invalid("not a Black version name: $black")
            val args = field("args")?.also { plain("args", it) }?.trim()?.ifEmpty { null }
            return QuickRequest(id!!, app, black, environment(o.opt("env")), args, patches(o.opt("patches")))
        }

        /** Names for the log and the report. What the patches do is already in env and args. */
        private fun patches(value: Any?): List<String> {
            if (value == null) return emptyList()
            if (value !is JSONArray || value.length() > MAX_ENV) throw Invalid("patches must be a short list")
            return (0 until value.length()).map { i -> (value.opt(i) as? String)?.takeIf(PATCH::matches) ?: throw Invalid("not a patch: ${value.opt(i)}") }
        }

        private fun environment(value: Any?): Map<String, String> {
            if (value == null) return emptyMap()
            if (value !is JSONObject) throw Invalid("env must be an object")
            if (value.length() > MAX_ENV) throw Invalid("too many env variables")
            return value.keys().asSequence().associateWith { name ->
                if (!ENV_NAME.matches(name)) throw Invalid("only BLACK_* variables are accepted: $name")
                if (name in OWNED) throw Invalid("$name is set by the launcher")
                val text = value.opt(name) as? String ?: throw Invalid("$name must be text")
                plain(name, text)
                text
            }
        }

        private fun plain(name: String, text: String) {
            if (text.length > MAX_TEXT) throw Invalid("$name is too long")
            if (text.any(Char::isISOControl)) throw Invalid("$name has control characters")
        }
    }
}
