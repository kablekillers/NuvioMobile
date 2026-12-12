package com.nuvio.app.features.tvremote

import android.content.Context
import android.os.Build
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android TV Remote protocol v2 (what Google's own phone remote uses on onn / Google TV sticks):
 * pairing on port 6467 with a 6-character code shown on the TV, then key presses on port 6466.
 * No developer settings needed on the stick.
 */
internal class GoogleTvRemoteClient(private val context: Context, val host: String) {
    private var pairingSocket: SSLSocket? = null
    private var remoteSocket: SSLSocket? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()

    @Volatile var ready = false
        private set
    @Volatile private var imeCounter = 0L
    @Volatile private var fieldCounter = 0L

    private fun open(port: Int): SSLSocket {
        val factory = TvRemoteCert.sslContext(context).socketFactory
        val plain = java.net.Socket().apply { connect(InetSocketAddress(host, port), 5_000); soTimeout = 0 }
        val socket = factory.createSocket(plain, host, port, true) as SSLSocket
        socket.soTimeout = 10_000
        socket.startHandshake()
        return socket
    }

    // ---- pairing (port 6467) ----

    private fun outer(build: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().int(1, 2).int(2, 200).apply(build).toByteArray()

    private fun sendPairing(socket: SSLSocket, payload: ByteArray) = ProtoWriter.writeFramed(socket.outputStream, payload)

    private fun readPairing(socket: SSLSocket): ProtoMessage {
        val message = ProtoMessage(ProtoWriter.readFramed(socket.inputStream))
        val status = message.long(2) ?: 200
        if (status != 200L) {
            throw IOException(if (status == 402L) "That code didn't match. Try again." else "The TV refused pairing (status $status).")
        }
        return message
    }

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        closePairing()
        val socket = open(6467)
        pairingSocket = socket
        sendPairing(socket, outer { message(10) { string(1, "com.kablekillers.mobile"); string(2, "Kable Killers") } })
        readPairing(socket) // pairing_request_ack
        val hex6: ProtoWriter.() -> Unit = { int(1, 3); int(2, 6) } // HEXADECIMAL, 6 symbols
        sendPairing(socket, outer { message(20) { message(1, hex6); int(3, 1) } })
        readPairing(socket) // options
        sendPairing(socket, outer { message(30) { message(1, hex6); int(2, 1) } })
        readPairing(socket) // configuration_ack: the TV now shows the code
        Unit
    }

    suspend fun finishPairing(code: String) = withContext(Dispatchers.IO) {
        val socket = pairingSocket ?: throw IOException("Start pairing again")
        val clean = code.trim().uppercase().filter { it.isLetterOrDigit() }
        if (clean.length != 6 || clean.any { it !in "0123456789ABCDEF" }) throw IOException("Enter the 6 letters/numbers shown on the TV")
        val client = TvRemoteCert.identity(context).certificate.publicKey as RSAPublicKey
        val server = (socket.session.peerCertificates.first() as X509Certificate).publicKey as RSAPublicKey
        val digest = MessageDigest.getInstance("SHA-256").run {
            update(unsigned(client.modulus)); update(unsigned(client.publicExponent))
            update(unsigned(server.modulus)); update(unsigned(server.publicExponent))
            update(hexBytes(clean.substring(2)))
            digest()
        }
        if ((digest[0].toInt() and 0xFF) != clean.substring(0, 2).toInt(16)) {
            throw IOException("That code didn't match. Check the code on the TV.")
        }
        sendPairing(socket, outer { message(40) { bytes(1, digest) } })
        readPairing(socket) // secret_ack
        closePairing()
    }

    private fun closePairing() {
        runCatching { pairingSocket?.close() }
        pairingSocket = null
    }

    // ---- remote (port 6466) ----

    /** Connects (once) and finishes the TV's hello; throws [TvNotPairedException] if the TV doesn't know us. */
    suspend fun ensureConnected() = withContext(Dispatchers.IO) {
        if (ready && remoteSocket?.isClosed == false) return@withContext
        disconnect()
        val socket = try {
            open(6466)
        } catch (e: javax.net.ssl.SSLException) {
            throw TvNotPairedException()
        }
        remoteSocket = socket
        socket.soTimeout = 0
        val hello = kotlinx.coroutines.CompletableDeferred<Unit>()
        readerJob = scope.launch {
            try {
                while (true) handleRemote(socket, ProtoMessage(ProtoWriter.readFramed(socket.inputStream)), hello)
            } catch (e: Throwable) {
                ready = false
                // A TV that doesn't know this phone drops the connection before saying hello.
                if (!hello.isCompleted) hello.completeExceptionally(
                    if (e is javax.net.ssl.SSLException || e is java.io.EOFException) TvNotPairedException() else e,
                )
            }
        }
        try {
            kotlinx.coroutines.withTimeout(8_000) { hello.await() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            disconnect()
            throw IOException("The TV didn't answer")
        }
    }

    private fun sendRemote(build: ProtoWriter.() -> Unit) {
        val socket = remoteSocket ?: throw IOException("Not connected")
        synchronized(writeLock) { ProtoWriter.writeFramed(socket.outputStream, ProtoWriter().apply(build).toByteArray()) }
    }

    private fun handleRemote(socket: SSLSocket, message: ProtoMessage, hello: kotlinx.coroutines.CompletableDeferred<Unit>) {
        when {
            message.has(1) -> sendRemote { // remote_configure: tell the TV who we are
                message(1) {
                    int(1, 622)
                    message(2) {
                        string(1, Build.MODEL ?: "Phone"); string(2, Build.MANUFACTURER ?: "Android")
                        int(3, 1); string(4, "1"); string(5, "com.kablekillers.mobile"); string(6, "1.0.0")
                    }
                }
            }
            message.has(2) -> { // remote_set_active
                sendRemote { message(2) { int(1, 622) } }
                ready = true
                if (!hello.isCompleted) hello.complete(Unit)
            }
            message.has(8) -> { // ping: answer or the TV hangs up
                val value = message.message(8)?.long(1) ?: 0
                sendRemote { message(9) { int(1, value) } }
            }
            message.has(21) -> message.message(21)?.let { edit ->
                imeCounter = edit.long(1) ?: imeCounter
                fieldCounter = edit.long(2) ?: fieldCounter
            }
            message.has(3) -> throw IOException("The TV reported an error")
        }
    }

    suspend fun press(keyCode: Int) = withContext(Dispatchers.IO) {
        ensureConnected()
        try {
            sendRemote { message(10) { int(1, keyCode); int(2, 3) } } // SHORT press
        } catch (e: IOException) {
            ready = false
            ensureConnected()
            sendRemote { message(10) { int(1, keyCode); int(2, 3) } }
        }
    }

    /** Types into the TV's open text box (a search field must have the keyboard showing). */
    suspend fun typeText(text: String) = withContext(Dispatchers.IO) {
        ensureConnected()
        sendRemote {
            message(21) {
                int(1, imeCounter); int(2, fieldCounter)
                message(3) {
                    int(1, 1)
                    message(2) { int(1, text.length - 1L); int(2, text.length - 1L); string(3, text) }
                }
            }
        }
    }

    fun disconnect() {
        ready = false
        readerJob?.cancel()
        readerJob = null
        runCatching { remoteSocket?.close() }
        remoteSocket = null
    }

    private fun unsigned(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private fun hexBytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        fun keyCode(key: TvKey): Int = when (key) {
            TvKey.Up -> 19; TvKey.Down -> 20; TvKey.Left -> 21; TvKey.Right -> 22; TvKey.Ok -> 23
            TvKey.Back -> 4; TvKey.Home -> 3; TvKey.Menu -> 82
            TvKey.PlayPause -> 85; TvKey.Rewind -> 89; TvKey.FastForward -> 90
            TvKey.VolumeUp -> 24; TvKey.VolumeDown -> 25; TvKey.Mute -> 164
            TvKey.Power -> 26; TvKey.Delete -> 67
        }
    }
}
