package com.droiddeck.launcher.agent

import android.content.Context
import org.json.JSONObject

object AgentPrefs {
    fun set(context: Context, file: String, key: String, type: String, value: String?): JSONObject {
        AgentAccess.requireCommands(context)
        validateFile(file)
        if (file == AgentAccess.PROTECTED_PREFS) throw AgentException("PROTECTED_PREFS", "The agent preferences are set on the device only")
        if (file.isBlank() || key.isBlank()) throw AgentException("INVALID_PREF", "file and key are required")
        val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
        val previous = prefs.all[key]
        val editor = prefs.edit()
        try {
            when (type) {
                "remove" -> editor.remove(key)
                "bool" -> editor.putBoolean(key, value?.toBooleanStrictOrNull() ?: throw NumberFormatException("not true/false"))
                "int" -> editor.putInt(key, value!!.toInt())
                "long" -> editor.putLong(key, value!!.toLong())
                "float" -> editor.putFloat(key, value!!.toFloat())
                "string" -> editor.putString(key, value ?: "")
                else -> throw AgentException("INVALID_PREF", "type must be bool, int, long, float, string or remove")
            }
        } catch (e: RuntimeException) {
            if (e is AgentException) throw e
            throw AgentException("INVALID_PREF", "The value is not a $type")
        }
        if (!editor.commit()) throw AgentException("PREF_WRITE_FAILED", "Could not write $file/$key")
        return JSONObject().put("file", file).put("key", key).put("type", type)
            .put("previous", previous ?: JSONObject.NULL).put("value", prefs.all[key] ?: JSONObject.NULL)
    }

    fun get(context: Context, file: String): JSONObject {
        AgentAccess.requireCommands(context)
        validateFile(file)
        val all = context.getSharedPreferences(file, Context.MODE_PRIVATE).all
        return JSONObject().put("file", file).put("values", JSONObject(all.mapValues { it.value ?: JSONObject.NULL }))
            .put("types", JSONObject(all.mapValues { typeName(it.value) }))
    }

    /** JSON numbers lose Int/Long/Float, so `get` reports each stored type for `set` to keep. */
    internal fun typeName(value: Any?): String = when (value) {
        is Boolean -> "bool"
        is Int -> "int"
        is Long -> "long"
        is Float -> "float"
        is String -> "string"
        is Set<*> -> "stringSet"
        else -> "null"
    }

    private fun validateFile(file: String) {
        if (!Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}").matches(file)) {
            throw AgentException("INVALID_PREF", "Preference files must be simple names")
        }
    }
}
