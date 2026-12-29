package com.droiddeck.launcher.core

import android.content.Context
import android.net.ConnectivityManager

/** Network, battery and heat, as background downloads look at them. */
object DeviceConditions {
    /** False only when there is nothing to connect through. What is there may still lead nowhere. */
    fun hasNetwork(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

}
