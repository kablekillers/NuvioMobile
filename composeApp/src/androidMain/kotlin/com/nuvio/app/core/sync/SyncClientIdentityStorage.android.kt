package com.nuvio.app.core.sync

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import java.security.MessageDigest

actual object SyncClientIdentityStorage {
    private const val preferencesName = "nuvio_sync_client_identity"
    private const val clientIdKey = "client_instance_id"

    private var preferences: SharedPreferences? = null
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    /** Android's per-app ID, hashed so the raw value never leaves the phone. */
    actual fun stableSeed(): String? {
        val context = appContext ?: return null
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()?.trim()?.lowercase()
        if (androidId.isNullOrBlank() || androidId.all { it == '0' } || androidId == "9774d56d682e549c") return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("kk-backup:${context.packageName}:$androidId".toByteArray())
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    actual fun loadClientId(): String? =
        preferences?.getString(clientIdKey, null)

    actual fun saveClientId(clientId: String) {
        preferences
            ?.edit()
            ?.putString(clientIdKey, clientId)
            ?.commit()
    }
}
