package com.droiddeck.launcher.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.session.SessionPrefs

internal object LibraryHidden {
    var keys by mutableStateOf<Set<String>>(emptySet())
        private set
    fun load(context: Context) {
        keys = SessionPrefs.libraryHidden(context)
    }

    fun isHidden(key: String): Boolean = key in keys

    fun isHidden(entry: LibraryEntry): Boolean = entry.favoriteKey in keys || entry.item?.key?.let { it in keys } == true

    fun set(context: Context, key: String, hidden: Boolean) {
        keys = if (hidden) keys + key else keys - key
        SessionPrefs.setLibraryHidden(context, keys)
    }
}

@Composable
internal fun rememberHiddenSync() {
    val ctx = LocalContext.current
    remember { LibraryHidden.load(ctx) }
}
