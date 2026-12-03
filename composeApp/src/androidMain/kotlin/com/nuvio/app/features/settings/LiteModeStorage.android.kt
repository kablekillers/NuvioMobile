package com.nuvio.app.features.settings

import android.content.Context
import android.content.SharedPreferences

internal actual object LiteModeStorage {
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences("kk_lite_mode", Context.MODE_PRIVATE)
    }

    actual fun load(profileId: Int): String? = preferences?.getString("p$profileId", null)

    actual fun save(profileId: Int, payload: String?) {
        preferences?.edit()?.apply { if (payload == null) remove("p$profileId") else putString("p$profileId", payload) }?.apply()
    }
}
