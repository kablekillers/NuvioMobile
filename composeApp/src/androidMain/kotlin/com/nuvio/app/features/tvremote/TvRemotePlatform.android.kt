package com.nuvio.app.features.tvremote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

actual object TvRemotePlatform {
    private const val PREFS = "kk_tv_remote"
    private const val KEY_DEVICES = "devices"

    private var context: Context? = null
    private val googleClients = ConcurrentHashMap<String, GoogleTvRemoteClient>()
    private val fireClients = ConcurrentHashMap<String, FireTvRemoteClient>()

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    actual val isSupported: Boolean get() = context != null

    private fun ctx(): Context = context ?: throw IllegalStateException("Remote isn't ready")

    // ---- saved sticks (this phone only) ----

    private data class Saved(val device: TvDevice, val fireToken: String?)

    private fun loadSaved(): List<Saved> {
        val raw = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString(KEY_DEVICES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                val kind = runCatching { TvKind.valueOf(o.getString("kind")) }.getOrNull() ?: return@mapNotNull null
                Saved(TvDevice(o.optString("name", "TV"), o.getString("host"), kind), o.optString("token").takeIf { it.isNotBlank() })
            }
        }.getOrDefault(emptyList())
    }

    private fun storeSaved(list: List<Saved>) {
        val array = JSONArray()
        list.forEach { s ->
            array.put(JSONObject().put("name", s.device.name).put("host", s.device.host).put("kind", s.device.kind.name).put("token", s.fireToken ?: ""))
        }
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY_DEVICES, array.toString())?.apply()
    }

    private fun remember(device: TvDevice, fireToken: String? = null) {
        val others = loadSaved().filterNot { it.device.id == device.id }
        storeSaved(listOf(Saved(device, fireToken)) + others)
    }

    actual fun savedDevices(): List<TvDevice> = loadSaved().map { it.device }

    actual fun forget(device: TvDevice) {
        storeSaved(loadSaved().filterNot { it.device.id == device.id })
        googleClients.remove(device.host)?.disconnect()
        fireClients.remove(device.host)
    }

    // ---- finding sticks ----

    actual suspend fun scan(millis: Long): List<TvDevice> = withContext(Dispatchers.Main) {
        val nsd = ctx().getSystemService(Context.NSD_SERVICE) as NsdManager
        val found = ConcurrentHashMap<String, TvDevice>()
        val pending = java.util.concurrent.LinkedBlockingQueue<Pair<NsdServiceInfo, TvKind>>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        for ((type, kind) in listOf("_androidtvremote2._tcp." to TvKind.GoogleTv, "_amzn-wplay._tcp." to TvKind.FireTv)) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                override fun onDiscoveryStarted(serviceType: String?) = Unit
                override fun onDiscoveryStopped(serviceType: String?) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo?) { serviceInfo?.let { pending.offer(it to kind) } }
            }
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener); listeners += listener }
        }
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < millis) {
            val next = pending.poll()
            if (next == null) { delay(150); continue }
            val (info, kind) = next
            resolve(nsd, info)?.let { resolved ->
                val host = resolved.host?.hostAddress?.takeUnless { it.contains(':') } ?: return@let
                val name = resolved.attributes["n"]?.decodeToString()?.takeIf { it.isNotBlank() }
                    ?: resolved.serviceName?.takeIf { it.isNotBlank() && !it.startsWith("amzn.") }
                    ?: if (kind == TvKind.FireTv) "Fire TV" else "Google TV"
                found["${kind.name}@$host"] = TvDevice(name, host, kind)
            }
        }
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        found.values.sortedBy { it.name.lowercase() }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? =
        withTimeoutOrNull(4_000) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) { if (cont.isActive) cont.resume(null) }
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo?) { if (cont.isActive) cont.resume(serviceInfo) }
                    })
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }

    actual suspend fun probe(host: String): TvDevice? = withContext(Dispatchers.IO) {
        val clean = host.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
        if (clean.isBlank()) return@withContext null
        coroutineScope {
            val google = async { portOpen(clean, 6466) || portOpen(clean, 6467) }
            val fire = async { portOpen(clean, 8009) || portOpen(clean, 8080) }
            val (isGoogle, isFire) = listOf(google, fire).awaitAll()
            when {
                isGoogle -> TvDevice("Google TV ($clean)", clean, TvKind.GoogleTv)
                isFire -> TvDevice("Fire TV ($clean)", clean, TvKind.FireTv)
                else -> null
            }
        }
    }

    private fun portOpen(host: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(host, port), 1_500) }
        true
    }.getOrDefault(false)

    // ---- pairing and keys ----

    private fun google(device: TvDevice) = googleClients.getOrPut(device.host) { GoogleTvRemoteClient(ctx(), device.host) }
    private fun fire(device: TvDevice) = fireClients.getOrPut(device.host) {
        FireTvRemoteClient(device.host, loadSaved().firstOrNull { it.device.id == device.id }?.fireToken)
    }

    actual suspend fun startPairing(device: TvDevice) {
        when (device.kind) {
            TvKind.GoogleTv -> google(device).startPairing()
            TvKind.FireTv -> fire(device).startPairing()
        }
    }

    actual suspend fun finishPairing(device: TvDevice, code: String) {
        when (device.kind) {
            TvKind.GoogleTv -> {
                google(device).finishPairing(code)
                remember(device)
            }
            TvKind.FireTv -> remember(device, fire(device).finishPairing(code))
        }
    }

    actual suspend fun press(device: TvDevice, key: TvKey) {
        when (device.kind) {
            TvKind.GoogleTv -> google(device).press(GoogleTvRemoteClient.keyCode(key))
            TvKind.FireTv -> fire(device).press(key)
        }
    }

    actual suspend fun typeText(device: TvDevice, text: String) {
        if (text.isEmpty()) return
        when (device.kind) {
            TvKind.GoogleTv -> google(device).typeText(text)
            TvKind.FireTv -> fire(device).typeText(text)
        }
    }

    actual fun disconnect() {
        googleClients.values.forEach { it.disconnect() }
    }
}
