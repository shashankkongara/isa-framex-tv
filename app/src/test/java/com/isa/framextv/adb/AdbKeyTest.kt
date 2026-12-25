package com.isa.framextv.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.InvalidKeySpecException
import java.util.Base64

class AdbKeyTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = TestKeys.app
    private val encoded = AdbKey.androidPublicKey(key.publicKey)
    private val words = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN)

    /** A number stored least significant byte first, as Android's key format stores them. */
    private fun number(from: Int, length: Int): BigInteger =
        BigInteger(1, encoded.copyOfRange(from, from + length).reversedArray())

    @Test
    fun androidFormatHasFiveFieldsAnd524Bytes() {
        assertEquals(AdbKey.ANDROID_KEY_SIZE, encoded.size)
        assertEquals(4 + 4 + 256 + 256 + 4, encoded.size)
        assertEquals("modulus length in 32-bit words", 64, words.getInt(0))
        assertEquals(key.publicKey.modulus, number(8, 256))
        assertEquals(key.publicKey.publicExponent, number(520, 4))
        assertEquals(BigInteger.valueOf(65537), key.publicKey.publicExponent)
        assertEquals(2048, key.publicKey.modulus.bitLength())
    }

    @Test
    fun n0invIsMinusOneOverTheModulus() {
        val word = BigInteger.ONE.shiftLeft(32)
        val n0inv = number(4, 4)
        // n * n0inv = -1 (mod 2^32), which is the same as n * n0inv + 1 = 0.
        assertEquals(BigInteger.ZERO, key.publicKey.modulus.multiply(n0inv).add(BigInteger.ONE).mod(word))
        assertTrue(n0inv.signum() > 0 && n0inv < word)
    }

    @Test
    fun rrIsRSquaredModuloTheModulus() {
        val n = key.publicKey.modulus
        val r = BigInteger.ONE.shiftLeft(2048)
        val rr = number(264, 256)
        assertTrue(rr < n)
        assertEquals(r.multiply(r).mod(n), rr)
        // The property it is used for: multiplying by RR and taking R out again leaves R.
        assertEquals(r.mod(n), rr.multiply(r.modInverse(n)).mod(n))
    }

    @Test
    fun matchesWhatAdbItselfWritesForTheSameKey() {
        // The public half of a key made with "adb keygen" (platform-tools 37), as found in its .pub file.
        val fromAdb = Base64.getDecoder().decode(ADB_KEYGEN_PUB)
        assertEquals(AdbKey.ANDROID_KEY_SIZE, fromAdb.size)
        val modulus = BigInteger(1, fromAdb.copyOfRange(8, 264).reversedArray())
        val exponent = BigInteger(1, fromAdb.copyOfRange(520, 524).reversedArray())
        val publicKey = FakeAdbd.decode(ADB_KEYGEN_PUB)
        assertEquals(modulus, publicKey.modulus)
        assertEquals(exponent, publicKey.publicExponent)
        assertArrayEquals(fromAdb, AdbKey.androidPublicKey(publicKey))
    }

    @Test
    fun publicKeyLineIsBase64ThenAName() {
        val line = key.adbPublicKey()
        val parts = line.split(' ')
        assertEquals(2, parts.size)
        assertEquals(700, parts[0].length)
        assertTrue(parts[0].startsWith("QAAAA"))
        assertArrayEquals(encoded, Base64.getDecoder().decode(parts[0]))
        assertEquals("framex@projector", parts[1])
        assertFalse(line.contains('\n'))
    }

    @Test
    fun signsTheChallengeAsIfItWereASha1Hash() {
        // A real hash stands in for the bridge's random bytes, so a standard check can confirm the signature.
        val text = "any twenty bytes will do".toByteArray()
        val token = MessageDigest.getInstance("SHA-1").digest(text)
        val signature = key.signToken(token)
        assertEquals(256, signature.size)
        val check = Signature.getInstance("SHA1withRSA")
        check.initVerify(key.publicKey)
        check.update(text)
        assertTrue(check.verify(signature))
        check.initVerify(TestKeys.stranger.publicKey)
        check.update(text)
        assertFalse(check.verify(signature))
    }

    @Test
    fun onlyChallengesOfTwentyBytesAreSigned() {
        for (size in intArrayOf(0, 19, 21, 32)) {
            try {
                key.signToken(ByteArray(size))
                fail("signed $size bytes")
            } catch (e: IllegalArgumentException) {
                // As it should be.
            }
        }
    }

    @Test
    fun fingerprintIsTheSha256OfThePublicKeyInUpperCaseHex() {
        val expected = MessageDigest.getInstance("SHA-256").digest(key.publicKey.encoded)
            .joinToString("") { "%02X".format(it.toInt() and 0xff) }
        assertEquals(expected, key.fingerprint)
        assertEquals(64, key.fingerprint.length)
        assertNotEquals(key.fingerprint, TestKeys.stranger.fingerprint)
    }

    @Test
    fun survivesBeingStoredAsPkcs8() {
        val copy = AdbKey.decode(key.pkcs8())
        assertEquals(key.publicKey, copy.publicKey)
        assertEquals(key.adbPublicKey(), copy.adbPublicKey())
        val token = ByteArray(AdbKey.TOKEN_SIZE) { it.toByte() }
        // This kind of signature has no random part, so the same key gives the same bytes.
        assertArrayEquals(key.signToken(token), copy.signToken(token))
    }

    @Test
    fun refusesBytesThatAreNotItsKindOfKey() {
        val small = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        for (bytes in listOf(ByteArray(0), "not a key".toByteArray(), small.private.encoded)) {
            try {
                AdbKey.decode(bytes)
                fail("accepted ${bytes.size} bytes")
            } catch (e: InvalidKeySpecException) {
                // As it should be.
            }
        }
    }

    @Test
    fun storeMakesAKeyOnceAndThenKeepsIt() {
        val file = File(folder.root, "keys/adbkey")
        val first = AdbKeyStore(file).loadOrCreate()
        assertTrue(first.fresh)
        assertTrue(file.isFile)
        assertEquals(listOf("adbkey"), file.parentFile!!.list()!!.toList())
        val second = AdbKeyStore(file).loadOrCreate()
        assertFalse(second.fresh)
        assertEquals(first.key.publicKey, second.key.publicKey)
        assertArrayEquals(first.key.pkcs8(), file.readBytes())
    }

    @Test
    fun storeReplacesAKeyItCannotRead() {
        val file = folder.newFile("adbkey")
        file.writeBytes(key.pkcs8().copyOf(100))
        val loaded = AdbKeyStore(file).loadOrCreate()
        assertTrue(loaded.fresh)
        assertNotEquals(key.publicKey, loaded.key.publicKey)
        assertFalse(AdbKeyStore(file).loadOrCreate().fresh)
    }

    private companion object {
        const val ADB_KEYGEN_PUB =
            "QAAAAME/bDu/L4jsLoGWHqTJtYj8eNV/qV7LgT2v8Uy15Mvo/lv+vEh1xGD/FvrO/+eRPP43bqhOMdZwrWSAnVc6aaGW1VK/Y+FG" +
                "CTr4STT7i70AG0FUSaDmVg1mt8fpSFHk5t83w/0uCQzLouCmro11eK78PCRn9EO83Zyd4Veds93YiJF515rQF1gjWVNEOLSVMmsV" +
                "T4YLjL8sqBTgFLQ1hMhWTG59tSFyZkFxDjDzqiTK7X3Gi8ij9jZvdmnSyxF/DK6pOF6v9vg2LfnjGL/h+DlFPmSQ1c8nzCyD5F8B" +
                "SCaCmvrFbIziKfr17HFiUdzdKrKr50U7UrCxF33j5vqCz421JfzhuKAoEqZkYKIqU+8bOiRJ/fUj58oJCQhDb2NkVDC24tTJHTiP" +
                "yfKMouMpoceWJgzsSi1lPFhfO+4THHk5G9V0tWfJ4C52RrzJRYgMQhjWGrowiy2aBwQtndg3MdW+ZVeaxcoO8Q6dFGlEfkS4+rhO" +
                "aR3caEQhT4aSP9MFUHTSm0JYP+fGkYEwTsFdPoZL99D2iMqMp1DhQ9f7z6gzc1rV90ShHvgcE6UtwJV7T45wPMpYsplooXGZfh8r" +
                "DtbCCxbdzaniPty17o7WE4x6hEXOYGAEOGHbpovlj/LN4jLGLrrz/+rAlJcwT2soEbWAy5b0+5Q09E0ON809FD323zkrEwEAAQA="
    }
}
