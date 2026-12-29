package com.droiddeck.launcher.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.SessionPrefs

/** What was searched for in Settings, newest first. */
internal object SettingsSearchHistory {
    const val MAX = 8

    var items by mutableStateOf<List<String>>(emptyList())
        private set

    fun load(context: Context) { items = SessionPrefs.settingsSearches(context) }

    fun add(context: Context, query: String) {
        val next = withSearch(items, query)
        if (next == items) return
        items = next
        SessionPrefs.setSettingsSearches(context, next)
    }

    fun clear(context: Context) {
        items = emptyList()
        SessionPrefs.setSettingsSearches(context, emptyList())
    }

    fun withSearch(items: List<String>, query: String): List<String> {
        val text = query.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return items
        return (listOf(text) + items.filterNot { it.equals(text, ignoreCase = true) }).take(MAX)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSearchHistoryList(onPick: (String) -> Unit, onClear: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GroupTitle(stringResource(R.string.settings_search_history), modifier = Modifier.weight(1f))
            SmallIconButton(Icons.Outlined.Delete, stringResource(R.string.settings_search_history_clear), tint = colors.onSurfaceVariant, onClick = onClear)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSearchHistory.items.forEach { SecondaryButton(it, compact = true) { onPick(it) } }
        }
    }
}
