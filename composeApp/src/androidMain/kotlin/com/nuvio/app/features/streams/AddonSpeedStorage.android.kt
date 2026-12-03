package com.nuvio.app.features.streams

import android.content.Context
import android.content.SharedPreferences

internal actual object AddonSpeedStorage {
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences("kk_addon_speed", Context.MODE_PRIVATE)
    }

    actual fun load(): String? = preferences?.getString("records", null)

    actual fun save(payload: String) {
        preferences?.edit()?.putString("records", payload)?.apply()
    }
}
