package com.droiddeck.launcher.quick

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.util.Log

/** Where `am start` enters for tools/black/play.sh. The manifest lets only the shell open it, and it shows nothing. */
class QuickLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id")
        try {
            val text = intent.getStringExtra("request")?.takeIf { it.length <= MAX_REQUEST } ?: throw QuickRequest.Invalid("no request")
            val json = try { String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8) }
                catch (e: IllegalArgumentException) { throw QuickRequest.Invalid("the request is not base64") }
            QuickLaunch.begin(this, QuickRequest.parse(json))
        } catch (e: QuickRequest.Invalid) {
            Log.w("QuickLaunch", "refused: ${e.message}")
            if (id != null && QuickRequest.validId(id)) QuickLaunch.reject(id, e.message.orEmpty())
        }
        finish()
    }

    private companion object {
        const val MAX_REQUEST = 64 * 1024
    }
}
