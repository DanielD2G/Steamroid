package com.droiddeck.launcher.agent

import android.content.Context
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ui.SettingsEntry
import com.droiddeck.launcher.ui.SettingsIndex
import com.droiddeck.launcher.ui.SettingsJump
import com.droiddeck.launcher.ui.SetupTabs
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

/** The panel over the game, for droiddeckctl. */
object AgentDrawer {
    interface Host {
        /** Opens or closes the panel when asked; answers its state. */
        fun drawer(open: Boolean?): JSONObject
    }

    private var gameHost: WeakReference<Host>? = null

    fun game(h: Host, active: Boolean) {
        if (active) gameHost = WeakReference(h) else if (gameHost?.get() === h) gameHost = null
    }

    fun handle(request: JSONObject): JSONObject {
        val h = gameHost?.get() ?: throw AgentException("NO_GAME", "The panel belongs to a game; launch one first")
        val open = when (val op = request.optString("op", "state")) {
            "state" -> null
            "open" -> true
            "close" -> false
            else -> throw AgentException("INVALID_REQUEST", "drawer op '$op' is not state, open or close")
        }
        return AgentUi.onMain { h.drawer(open) }.put("ok", true).put("command", "drawer")
    }
}

/** Settings by their on-screen label or test tag, through the same controls a person uses. */
object AgentSettings {
    private const val MENU_SETTLE_MS = 450L
    private const val APPLY_SETTLE_MS = 150L
    private const val SETTLE_READS = 8
    private const val TAG_PREFIX = "setting-"

    fun handle(context: Context, request: JSONObject): JSONObject = when (val op = request.optString("op", "list")) {
        "list" -> list(context, request.optString("query"))
        "open" -> open(context, request.optString("query"))
        "get" -> control(context, request, null)
        "set" -> {
            AgentAccess.requireCommands(context)
            if (!request.has("value") || request.isNull("value")) throw AgentException("INVALID_REQUEST", "settings set needs a value")
            control(context, request, request.optString("value"))
        }
        else -> throw AgentException("INVALID_REQUEST", "settings op '$op' is not list, open, get or set")
    }.put("ok", true).put("command", "settings")

    private fun entries(context: Context, query: String): List<SettingsEntry> {
        return if (query.isBlank()) SettingsIndex.entries.filter { it.shown() }
        else SettingsIndex.search(context, query)
    }

    private fun describe(context: Context, entry: SettingsEntry): JSONObject = JSONObject()
        .put("title", context.getString(entry.title))
        .put("path", JSONArray(entry.path(context)))
        .put("section", entry.section.key)
        .put("opens", true)

    private fun list(context: Context, query: String): JSONObject =
        JSONObject().put("settings", JSONArray(entries(context, query).map { describe(context, it) }))

    private fun open(context: Context, query: String): JSONObject {
        if (query.isBlank()) throw AgentException("INVALID_REQUEST", "settings open needs a label or search words")
        val found = entries(context, query)
        val entry = found.firstOrNull { context.getString(it.title).equals(query.trim(), ignoreCase = true) } ?: found.firstOrNull()
            ?: throw AgentException("NOT_IN_SETTINGS", "No setting matches '$query'")
        val title = context.getString(entry.title)
        AgentUi.onMain {
            SettingsJump.to(title)
            SetupTabs.openSection = entry.section
        }
        return JSONObject().put("setting", describe(context, entry))
    }

    private class Hit(val node: SemanticsNode, val origin: IntArray, val window: Int, val windowId: Int)

    private fun flatten(): List<Hit> {
        val out = mutableListOf<Hit>()
        AgentUi.roots().forEachIndexed { index, (view, root) ->
            val origin = IntArray(2).also { view.getLocationOnScreen(it) }
            val id = System.identityHashCode(view)
            fun visit(node: SemanticsNode) {
                out += Hit(node, origin, index, id)
                node.children.forEach(::visit)
            }
            visit(root.semanticsOwner.rootSemanticsNode)
        }
        return out
    }

    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.trim()
    private fun SemanticsNode.description() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.trim()
    private fun SemanticsNode.isSwitch() = config.getOrNull(SemanticsProperties.Role) == Role.Switch ||
        config.contains(SemanticsProperties.ToggleableState)
    private fun SemanticsNode.isSlider() = config.contains(SemanticsActions.SetProgress)
    private fun SemanticsNode.clickable() = config.contains(SemanticsActions.OnClick)

    private fun locate(tag: String?, label: String?): Hit {
        val all = flatten()
        if (tag != null) {
            return all.firstOrNull { it.node.tag() == tag } ?: all.firstOrNull { it.node.tag() == TAG_PREFIX + tag }
                ?: throw AgentException("NO_SUCH_SETTING", "No control tagged '$tag' on screen; open its page first (settings open, drawer open)")
        }
        val want = label!!.trim()
        all.firstOrNull { it.node.description().equals(want, true) && (it.node.isSwitch() || it.node.isSlider()) }?.let { return it }
        for ((i, hit) in all.withIndex()) {
            if (!hit.node.text().equals(want, true)) continue
            val bounds = hit.node.boundsInWindow
            // The first control after the label is its own: a setting chip, switch or slider, or a plain button
            val control = all.drop(i + 1).firstOrNull { other ->
                other.window == hit.window && (other.node.tag()?.startsWith(TAG_PREFIX) == true || other.node.isSwitch() ||
                    other.node.isSlider() || other.node.clickable())
            } ?: continue
            if (controlBelongs(bounds.top, bounds.bottom, control.node.boundsInWindow.top)) return control
        }
        throw AgentException("NO_SUCH_SETTING", "No setting labelled '$want' on screen; open its page first (settings open, drawer open)")
    }

    /** A row's control sits beside its label or under it with the hint, never rows further down. */
    internal fun controlBelongs(labelTop: Float, labelBottom: Float, controlTop: Float): Boolean =
        controlTop <= labelBottom + (labelBottom - labelTop).coerceAtLeast(1f) * 6f

    private fun read(context: Context, hit: Hit): JSONObject {
        val node = hit.node
        val json = AgentUi.describe(node, hit.origin)
        when {
            node.isSlider() -> {
                val range = node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) ?: ProgressBarRangeInfo.Indeterminate
                json.put("kind", "slider").put("value", range.current.toDouble())
                    .put("min", range.range.start.toDouble()).put("max", range.range.endInclusive.toDouble())
            }
            node.isSwitch() -> {
                val state = node.config.getOrNull(SemanticsProperties.ToggleableState)
                val on = if (state != null) state == ToggleableState.On
                else node.config.getOrNull(SemanticsProperties.StateDescription) == context.getString(R.string.widgets_on)
                json.put("kind", "switch").put("value", on)
            }
            node.clickable() && node.tag()?.startsWith(TAG_PREFIX) == true ->
                json.put("kind", "choice").put("value", (node.text() ?: node.description())?.let(::chipText) ?: JSONObject.NULL)
            node.clickable() -> json.put("kind", "button").put("value", node.text() ?: node.description() ?: JSONObject.NULL)
            else -> json.put("kind", "text").put("value", node.text() ?: JSONObject.NULL)
        }
        return json
    }

    private fun control(context: Context, request: JSONObject, value: String?): JSONObject {
        val tag = request.optString("tag").takeIf { it.isNotBlank() }
        val label = request.optString("label").takeIf { it.isNotBlank() }
        if (tag == null && label == null) throw AgentException("INVALID_REQUEST", "Name the setting by label or tag")
        val before = AgentUi.onMain { locate(tag, label).let { AgentUi.requireUnprotected(it.node); read(context, it) } }
        val result = JSONObject().put("setting", before)
        if (value == null) return result
        val refind = before.optString("tag").takeIf { it.isNotEmpty() }
        val changed = when (before.optString("kind")) {
            "switch" -> {
                val want = switchValue(value) ?: throw AgentException("INVALID_VALUE", "'$value' is not on or off")
                if (want != before.optBoolean("value")) {
                    AgentUi.onMain { click(locate(refind, label)) }
                    true
                } else false
            }
            "slider" -> {
                val number = value.toFloatOrNull() ?: throw AgentException("INVALID_VALUE", "'$value' is not a number")
                if (number < before.optDouble("min").toFloat() || number > before.optDouble("max").toFloat()) {
                    throw AgentException("INVALID_VALUE", "$value is outside ${before.opt("min")}..${before.opt("max")}")
                }
                if (number.toDouble() != before.optDouble("value")) {
                    AgentUi.onMain {
                        val action = locate(refind, label).node.config.getOrNull(SemanticsActions.SetProgress)?.action
                        if (action?.invoke(number) != true) throw AgentException("NOT_EDITABLE", "The slider did not take $value")
                    }
                    true
                } else false
            }
            "choice" -> if (before.optString("value").equals(value.trim(), true)) false else { choose(refind, label, value); true }
            "button" -> throw AgentException("NOT_EDITABLE", "Here that setting is a button ('${before.optString("value")}'), " +
                "not a value; click it with ui click, or set it where it is a value")
            else -> throw AgentException("NOT_EDITABLE", "That control shows text only")
        }
        var after = AgentUi.onMain { read(context, locate(refind, label)) }
        if (changed) {
            // A chip cross-fades its old and new text for a moment; read until two reads agree.
            for (attempt in 0 until SETTLE_READS) {
                Thread.sleep(APPLY_SETTLE_MS)
                val next = AgentUi.onMain { read(context, locate(refind, label)) }
                val same = next.opt("value") == after.opt("value")
                after = next
                if (same && attempt > 0) break
            }
        }
        val moved = changed && before.opt("value") != after.opt("value")
        return result.put("previous", before.opt("value")).put("setting", after).put("changed", moved)
    }

    /** A choice chip's text without the menu arrow drawn after it. */
    internal fun chipText(text: String): String = text.trim().trimEnd('▾', '▼', '⌄').trim()

    private fun click(hit: Hit) {
        val action = hit.node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AgentException("NOT_CLICKABLE", "That control has no click action")
        action()
    }

    private fun choose(tag: String?, label: String?, value: String) {
        val shown = AgentUi.onMain {
            val known = flatten().map { it.windowId to it.node.id }.toSet()
            click(locate(tag, label))
            known
        }
        Thread.sleep(MENU_SETTLE_MS)
        val options = AgentUi.onMain {
            flatten().filter { (it.windowId to it.node.id) !in shown && it.node.clickable() && !it.node.text().isNullOrBlank() }
        }
        val labels = options.map { it.node.text()!! }
        val pick = optionIndex(labels, value)
        AgentUi.onMain {
            if (pick == null) {
                runCatching { click(locate(tag, label)) }
                throw AgentException("INVALID_VALUE", if (labels.isEmpty()) "No menu opened for that setting"
                    else "'$value' is not one of: ${labels.joinToString(", ")}")
            }
            val fresh = flatten().firstOrNull { it.windowId == options[pick].windowId && it.node.id == options[pick].node.id }
                ?: throw AgentException("NO_SUCH_NODE", "The menu closed before the choice")
            click(fresh)
        }
    }

    /** The option a value names: an exact label, else the only label containing it. */
    internal fun optionIndex(labels: List<String>, value: String): Int? {
        val want = value.trim()
        labels.indexOfFirst { it.trim().equals(want, ignoreCase = true) }.takeIf { it >= 0 }?.let { return it }
        val partial = labels.withIndex().filter { it.value.contains(want, ignoreCase = true) }
        return partial.singleOrNull()?.index
    }

    internal fun switchValue(value: String): Boolean? = when (value.trim().lowercase()) {
        "on", "true", "1", "yes", "enable", "enabled" -> true
        "off", "false", "0", "no", "disable", "disabled" -> false
        else -> null
    }
}
