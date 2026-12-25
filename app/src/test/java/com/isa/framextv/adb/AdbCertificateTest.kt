package com.isa.framextv.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SignatureException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal

class AdbCertificateTest {

    private val key = TestKeys.app
    private val der = AdbCertificate.encode(key.privateKey, key.publicKey)
    private val certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    @Test
    fun parsesAndIsSignedWithItsOwnKey() {
        assertArrayEquals(der, certificate.encoded)
        assertEquals("SHA256withRSA", certificate.sigAlgName)
        certificate.verify(key.publicKey)
        try {
            certificate.verify(TestKeys.stranger.publicKey)
            throw AssertionError("another key must not verify it")
        } catch (e: SignatureException) {
            // As it should be.
        }
    }

    @Test
    fun carriesTheAppsPublicKey() {
        assertEquals(key.publicKey, certificate.publicKey)
        assertArrayEquals(key.publicKey.encoded, AdbCertificate.publicKeyInfo(key.publicKey))
    }

    @Test
    fun looksLikeTheCertificatesAdbMakes() {
        val name = X500Principal("CN=Adb, O=Android, C=US")
        assertEquals(3, certificate.version)
        assertEquals(BigInteger.ONE, certificate.serialNumber)
        assertEquals(name, certificate.subjectX500Principal)
        assertEquals(name, certificate.issuerX500Principal)
        // A certificate authority, with no limit on the chain below it.
        assertEquals(Int.MAX_VALUE, certificate.basicConstraints)
        val usage = certificate.keyUsage
        val expected = BooleanArray(9).also {
            it[0] = true // digital signature: Android's TLS code insists on it
            it[5] = true // certificate signing
            it[6] = true // CRL signing
        }
        assertArrayEquals(expected, usage)
        assertEquals(setOf("2.5.29.19", "2.5.29.15"), certificate.criticalExtensionOIDs)
        assertEquals(setOf("2.5.29.14"), certificate.nonCriticalExtensionOIDs)
    }

    @Test
    fun namesItsKeyTheStandardWay() {
        // The key identifier is the SHA-1 of the key bits, which sit at the end of the public key info.
        val info = key.publicKey.encoded
        val keyBits = info.copyOfRange(info.size - 270, info.size)
        val expected = MessageDigest.getInstance("SHA-1").digest(keyBits)
        val extension = certificate.getExtensionValue("2.5.29.14")
        // Two wrappers of two bytes each around the 20 bytes.
        assertEquals(24, extension.size)
        assertArrayEquals(expected, extension.copyOfRange(4, 24))
    }

    @Test
    fun isValidWhateverTheClockSays() {
        assertEquals(0L, certificate.notBefore.time)
        // 9999-12-31 23:59:59 UTC, the standard's way of saying "no end date".
        assertEquals(253_402_300_799_000L, certificate.notAfter.time)
        certificate.checkValidity()
        certificate.checkValidity(java.util.Date(1_000L))
        certificate.checkValidity(java.util.Date(4_102_444_800_000L)) // the year 2100
    }

    @Test
    fun isTheSameEveryTime() {
        assertArrayEquals(der, AdbCertificate.encode(key.privateKey, key.publicKey))
        assertArrayEquals(der, key.certificate.encoded)
    }

    @Test
    fun anotherNameCanBeGiven() {
        val name = AdbCertificate.name(organization = "AdbKey-0", commonName = "0123ABCD")
        val named = AdbCertificate.selfSigned(key.privateKey, key.publicKey, name)
        assertEquals(X500Principal("CN=0123ABCD, O=AdbKey-0"), named.subjectX500Principal)
        assertTrue(named.subjectX500Principal.name.contains("0123ABCD"))
        assertFalse(named.subjectX500Principal == certificate.subjectX500Principal)
        named.verify(key.publicKey)
    }
}
