package com.nuvio.app.features.tvremote

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Fire TV's own phone-remote service (what Amazon's Fire TV app uses): a PIN shown on the TV
 * gives a token, then each button is one small request on port 8080. No developer settings needed.
 */
internal class FireTvRemoteClient(val host: String, var token: String?) {
    private val ssl: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(TvRemoteCert.TrustAllManager), java.security.SecureRandom()) }
    }

    /** The remote service sleeps until woken through the TV's app-launch port. */
    private fun wake() {
        runCatching {
            (URL("http://$host:8009/apps/FireTVRemote").openConnection() as HttpURLConnection).run {
                requestMethod = "POST"; connectTimeout = 3_000; readTimeout = 3_000; doOutput = true
                outputStream.use { }
                responseCode
                disconnect()
            }
        }
    }

    private fun post(path: String, body: String? = null, auth: Boolean = true): String {
        val connection = (URL("https://$host:8080$path").openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = ssl.socketFactory
            hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 8_000
            setRequestProperty("X-Api-Key", "0987654321")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "okhttp/4.10.0")
            if (auth) token?.let { setRequestProperty("X-Client-Token", it) }
            doOutput = true
        }
        try {
            connection.outputStream.use { it.write((body ?: "").encodeToByteArray()) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401 || code == 403) throw TvNotPairedException()
            if (code !in 200..299) throw IOException("Fire TV answered $code")
            return text
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun call(path: String, body: String? = null, auth: Boolean = true): String = withContext(Dispatchers.IO) {
        try {
            post(path, body, auth)
        } catch (e: java.net.ConnectException) {
            wake()
            post(path, body, auth)
        } catch (e: java.net.SocketTimeoutException) {
            wake()
            post(path, body, auth)
        }
    }

    suspend fun startPairing() {
        withContext(Dispatchers.IO) { wake() }
        call("/v1/FireTV/pin/display", JSONObject().put("friendlyName", "Kable Killers").toString(), auth = false)
    }

    /** Returns the token to keep for this TV. */
    suspend fun finishPairing(pin: String): String {
        val text = call("/v1/FireTV/pin/verify", JSONObject().put("pin", pin.trim()).toString(), auth = false)
        val json = runCatching { JSONObject(text) }.getOrNull()
        val newToken = json?.optString("description")?.takeIf { it.isNotBlank() }
            ?: json?.optString("clientToken")?.takeIf { it.isNotBlank() }
            ?: throw IOException("That PIN didn't work. Try again.")
        token = newToken
        return newToken
    }

    suspend fun press(key: TvKey) {
        if (token.isNullOrBlank()) throw TvNotPairedException()
        when (key) {
            TvKey.PlayPause -> call("/v1/media?action=play")
            TvKey.Rewind, TvKey.FastForward -> {
                val direction = if (key == TvKey.Rewind) "back" else "forward"
                for (type in listOf("keyDown", "keyUp")) {
                    call(
                        "/v1/media?action=scan",
                        JSONObject().put("direction", direction).put("keyAction", JSONObject().put("keyActionType", type)).toString(),
                    )
                }
            }
            else -> {
                val action = when (key) {
                    TvKey.Up -> "dpad_up"; TvKey.Down -> "dpad_down"; TvKey.Left -> "dpad_left"; TvKey.Right -> "dpad_right"
                    TvKey.Ok -> "select"; TvKey.Back -> "back"; TvKey.Home -> "home"; TvKey.Menu -> "menu"
                    TvKey.Power -> "sleep"
                    TvKey.VolumeUp -> "volume_up"; TvKey.VolumeDown -> "volume_down"; TvKey.Mute -> "mute"
                    TvKey.Delete -> "delete"
                    else -> return
                }
                call("/v1/FireTV?action=$action")
            }
        }
    }

    suspend fun typeText(text: String) {
        if (token.isNullOrBlank()) throw TvNotPairedException()
        call("/v1/FireTV/keyboard", JSONObject().put("text", text).toString())
    }
}
