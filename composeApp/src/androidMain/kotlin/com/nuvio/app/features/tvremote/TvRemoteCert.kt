package com.nuvio.app.features.tvremote

import android.content.Context
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * The phone's own certificate for the Android TV Remote protocol. Google TV pairs with this
 * certificate (like Google's remote app does), so it's made once and kept for this install.
 */
internal object TvRemoteCert {
    private const val PREFS = "kk_tv_remote"
    private const val KEY_PRIVATE = "client_key_pkcs8"
    private const val KEY_CERT = "client_cert_der"

    data class Identity(val privateKey: PrivateKey, val certificate: X509Certificate)

    @Volatile private var cached: Identity? = null

    @Synchronized
    fun identity(context: Context): Identity {
        cached?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedKey = prefs.getString(KEY_PRIVATE, null)
        val storedCert = prefs.getString(KEY_CERT, null)
        val identity = if (storedKey != null && storedCert != null) {
            runCatching {
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(storedKey, Base64.NO_WRAP)))
                Identity(key, parseCert(Base64.decode(storedCert, Base64.NO_WRAP)))
            }.getOrNull()
        } else null
        val result = identity ?: create().also {
            prefs.edit()
                .putString(KEY_PRIVATE, Base64.encodeToString(it.privateKey.encoded, Base64.NO_WRAP))
                .putString(KEY_CERT, Base64.encodeToString(it.certificate.encoded, Base64.NO_WRAP))
                .apply()
        }
        cached = result
        return result
    }

    /** TLS that presents our certificate and accepts the TV's own self-signed one. */
    fun sslContext(context: Context): SSLContext {
        val id = identity(context)
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", id.privateKey, CharArray(0), arrayOf(id.certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, CharArray(0)) }
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, arrayOf<TrustManager>(TrustAllManager), SecureRandom()) }
    }

    /** The TV and Fire TV use self-signed certificates on the local network. */
    object TrustAllManager : X509TrustManager {
        @android.annotation.SuppressLint("TrustAllX509TrustManager")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        @android.annotation.SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private fun parseCert(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    private fun create(): Identity {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
        val sha256WithRsa = seq(oid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)), byteArrayOf(0x05, 0x00))
        val name = seq(set(seq(oid(byteArrayOf(0x55, 0x04, 0x03)), tlv(0x0C, "Kable Killers Remote".encodeToByteArray()))))
        val now = System.currentTimeMillis()
        val validity = seq(utcTime(Date(now - 86_400_000L)), utcTime(Date(now + 20L * 365 * 86_400_000L)))
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val tbs = seq(
            tlv(0xA0, tlv(0x02, byteArrayOf(2))),
            tlv(0x02, serial.toByteArray()),
            sha256WithRsa,
            name,
            validity,
            name,
            keyPair.public.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").apply { initSign(keyPair.private); update(tbs) }.sign()
        val certDer = seq(tbs, sha256WithRsa, tlv(0x03, byteArrayOf(0) + signature))
        return Identity(keyPair.private, parseCert(certDer))
    }

    private fun utcTime(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, format.format(date).encodeToByteArray())
    }

    private fun oid(body: ByteArray) = tlv(0x06, body)
    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> { out.write(0x81); out.write(len) }
            len < 0x10000 -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len shr 16); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }
}
