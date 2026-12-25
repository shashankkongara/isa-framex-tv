package com.isa.framextv.adb

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * The RSA key this app shows to Android's debug bridge, the way a computer shows the key that
 * adb keeps in its ".android" folder. Android remembers the public half once the viewer has
 * allowed it.
 */
internal class AdbKey private constructor(
    /** The secret half. */
    val privateKey: RSAPrivateKey,
    /** The half Android gets to see. */
    val publicKey: RSAPublicKey,
) {

    /** The certificate shown on the secure (TLS) way in. Made once, because it takes a signature. */
    val certificate: X509Certificate by lazy { AdbCertificate.selfSigned(privateKey, publicKey) }

    /**
     * How Android's debug bridge names this key in the list it sends before a secure connection:
     * the SHA-256 of the public key, as upper-case hex.
     */
    val fingerprint: String by lazy {
        val hash = MessageDigest.getInstance("SHA-256").digest(AdbCertificate.publicKeyInfo(publicKey))
        val text = StringBuilder(hash.size * 2)
        for (byte in hash) {
            val value = byte.toInt() and 0xff
            text.append(HEX[value ushr 4]).append(HEX[value and 0x0f])
        }
        text.toString()
    }

    /** The secret half in PKCS#8 form, for keeping in a file. */
    fun pkcs8(): ByteArray = privateKey.encoded

    /**
     * The public half as one line of text, the way adb writes its "adbkey.pub" file: the key in
     * Android's own format as base64, a space, and a name for whoever owns the key.
     */
    fun adbPublicKey(): String = Base64.getEncoder().encodeToString(androidPublicKey(publicKey)) + " " + OWNER

    /**
     * Signs the 20 random bytes the debug bridge sends as its challenge. The bridge checks the
     * answer as an RSA signature (PKCS#1 v1.5) of a SHA-1 hash, with the challenge standing in for
     * the hash. So the challenge is not hashed again here: it only gets the fixed bytes that say
     * "a SHA-1 hash follows" put in front of it.
     */
    fun signToken(token: ByteArray): ByteArray {
        require(token.size == TOKEN_SIZE) { "a challenge is $TOKEN_SIZE bytes, not ${token.size}" }
        val signer = Signature.getInstance("NONEwithRSA")
        signer.initSign(privateKey)
        signer.update(SHA1_DIGEST_INFO)
        signer.update(token)
        return signer.sign()
    }

    companion object {
        /** Length in bytes of the challenge the debug bridge sends. */
        const val TOKEN_SIZE = 20

        /** Length in bytes of a public key in Android's own format. */
        const val ANDROID_KEY_SIZE = 524

        private const val KEY_BITS = 2048
        private const val KEY_BYTES = KEY_BITS / 8

        /** Shown where Android lists the computers it trusts, in place of "user@computer". */
        private const val OWNER = "framex@projector"

        private const val HEX = "0123456789ABCDEF"

        /** The ASN.1 bytes that go in front of a SHA-1 hash inside a PKCS#1 signature. */
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        /** Makes a new key. Takes a moment; not for the main thread. */
        fun generate(): AdbKey {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(RSAKeyGenParameterSpec(KEY_BITS, RSAKeyGenParameterSpec.F4))
            val pair = generator.generateKeyPair()
            return AdbKey(pair.private as RSAPrivateKey, pair.public as RSAPublicKey)
        }

        /**
         * Reads back a key written by [pkcs8]. Throws [InvalidKeySpecException] if the bytes are not one.
         *
         * Android hands a key that is read back as a plain RSA key, not as the kind that also tells
         * its public exponent, which is what a desktop Java gives and what [generate] gives on both.
         * So the exponent is not asked for: every key made here has the same one.
         */
        fun decode(pkcs8: ByteArray): AdbKey {
            val factory = KeyFactory.getInstance("RSA")
            val private = factory.generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as? RSAPrivateKey
                ?: throw InvalidKeySpecException("not an RSA key")
            if (private.modulus.bitLength() != KEY_BITS) throw InvalidKeySpecException("not a $KEY_BITS-bit key")
            val public = factory.generatePublic(RSAPublicKeySpec(private.modulus, RSAKeyGenParameterSpec.F4))
            return AdbKey(private, public as RSAPublicKey)
        }

        /**
         * A public key in the format Android's debug bridge stores and receives (its
         * "RSAPublicKey" structure), all numbers little-endian:
         *
         *   4 bytes    length of the modulus in 32-bit words (64)
         *   4 bytes    n0inv = -1 / modulus, modulo 2^32
         *   256 bytes  the modulus
         *   256 bytes  R squared modulo the modulus, where R = 2^2048
         *   4 bytes    the public exponent
         *
         * The two extra numbers let small devices check signatures faster (Montgomery arithmetic).
         */
        fun androidPublicKey(key: RSAPublicKey): ByteArray {
            val modulus = key.modulus
            require(modulus.bitLength() == KEY_BITS) { "only $KEY_BITS-bit keys have this form" }
            val word = BigInteger.ONE.shiftLeft(32)
            val n0inv = word.subtract(modulus.mod(word).modInverse(word))
            val rSquared = BigInteger.ONE.shiftLeft(2 * KEY_BITS).mod(modulus)
            val out = ByteBuffer.allocate(ANDROID_KEY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(KEY_BITS / 32)
            out.putInt(n0inv.toInt())
            out.put(littleEndian(modulus))
            out.put(littleEndian(rSquared))
            out.putInt(key.publicExponent.toInt())
            return out.array()
        }

        /** [value] as exactly [KEY_BYTES] bytes, least significant first. */
        private fun littleEndian(value: BigInteger): ByteArray {
            // BigInteger gives the most significant byte first, sometimes with a zero byte in front.
            val bigEndian = value.toByteArray()
            val out = ByteArray(KEY_BYTES)
            for (i in 0 until minOf(bigEndian.size, KEY_BYTES)) out[i] = bigEndian[bigEndian.size - 1 - i]
            return out
        }
    }
}

/**
 * Keeps the app's [AdbKey] in one file. The file belongs in the app's private storage: whoever
 * can read it can act as this app towards the debug bridge.
 */
internal class AdbKeyStore(private val file: File) {

    private companion object {
        const val TAG = "FrameX"
    }

    /** A key, and whether it had to be made just now (so Android cannot know it yet). */
    class Loaded(val key: AdbKey, val fresh: Boolean)

    /** Reads the stored key, or makes and stores a new one when there is none that can be read. */
    fun loadOrCreate(): Loaded {
        read()?.let { return Loaded(it, fresh = false) }
        val key = AdbKey.generate()
        write(key.pkcs8())
        return Loaded(key, fresh = true)
    }

    private fun read(): AdbKey? {
        if (!file.isFile) return null
        return try {
            AdbKey.decode(file.readBytes())
        } catch (e: Exception) {
            // A damaged file is as good as none: the only way forward is a new key. Android then
            // asks the viewer its question again, so this must not go unnoticed.
            Log.w(TAG, "The stored key for the debug bridge could not be read, so a new one is made", e)
            null
        }
    }

    /** Writes to a second file first, so a power cut cannot leave half a key behind. */
    private fun write(bytes: ByteArray) {
        val folder = file.absoluteFile.parentFile
        if (folder != null && !folder.isDirectory && !folder.mkdirs()) throw IOException("cannot create $folder")
        val draft = File(folder, file.name + ".new")
        FileOutputStream(draft).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!draft.renameTo(file)) {
            draft.delete()
            throw IOException("cannot store the key in $file")
        }
    }
}
