package com.isa.framextv.adb

import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * The secure (TLS 1.3) way into Android's debug bridge, which "wireless debugging" uses on
 * Android 11 and later. This app proves who it is by showing a certificate for its [AdbKey]; the
 * bridge lets it in when that key is in its list of allowed keys.
 *
 * One instance per connection.
 */
internal class AdbTls(private val key: AdbKey) {

    /**
     * Whether the bridge's list of allowed keys, which it sends while the connection is being set
     * up, names this app's key. Null when no list has come (yet): some Android versions send none.
     */
    @Volatile
    var keyListed: Boolean? = null
        private set

    /**
     * True once the bridge has asked for this app's certificate. Whatever goes wrong from then on,
     * until the bridge says hello, may be the bridge turning the certificate down: it gives no reason.
     */
    @Volatile
    var certificateShown = false
        private set

    /**
     * Turns the open connection [plain] into a secure one and returns it. Closing the result also
     * closes [plain]. Each wait for the other end is limited to [timeoutMs].
     */
    fun secure(plain: Socket, timeoutMs: Int): SSLSocket {
        val context = SSLContext.getInstance(PROTOCOL)
        context.init(arrayOf<KeyManager>(OwnKey()), arrayOf<TrustManager>(AnyBridge), null)
        // The plain number as the name: with a real name the first message would carry it along,
        // and the bridge has no use for that.
        val address = plain.inetAddress.hostAddress
        val socket = context.socketFactory.createSocket(plain, address, plain.port, true) as SSLSocket
        socket.useClientMode = true
        socket.enabledProtocols = arrayOf(PROTOCOL)
        socket.soTimeout = timeoutMs
        socket.startHandshake()
        return socket
    }

    private fun note(issuers: Array<out Principal>?) {
        certificateShown = true
        // The bridge sends one made-up "issuer" per allowed key, with the key's fingerprint as its name.
        if (issuers.isNullOrEmpty()) return
        keyListed = issuers.any { it.name.contains(key.fingerprint, ignoreCase = true) }
    }

    /**
     * Hands over this app's one certificate whenever the bridge asks for one. The usual key
     * managers pick a certificate by the issuers the server names, which would never match here:
     * the names the bridge sends stand for keys, not for anybody who signed a certificate.
     */
    private inner class OwnKey : X509ExtendedKeyManager() {
        override fun chooseClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String {
            note(issuers)
            return ALIAS
        }

        override fun chooseEngineClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out Principal>?,
            engine: SSLEngine?,
        ): String {
            note(issuers)
            return ALIAS
        }

        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == ALIAS) arrayOf(key.certificate) else null

        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == ALIAS) key.privateKey else null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = null

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    }

    /**
     * Accepts whatever certificate the bridge shows. That is sound here, and only here:
     *  - the other end is this device's own debug bridge, reached on the loopback address, so
     *    there is no network in between where somebody could listen in or step in;
     *  - the bridge makes up a new key and certificate every time it starts, so there is nothing
     *    lasting to compare against (the adb program on a computer accepts any certificate too);
     *  - the proof that matters runs the other way: the bridge checks this app's key;
     *  - nothing secret is sent, only the fixed commands that start the helper.
     */
    @Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object AnyBridge : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("this end never accepts connections")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private companion object {
        /** The bridge accepts this version and no other. */
        const val PROTOCOL = "TLSv1.3"
        const val ALIAS = "framex"
    }
}
