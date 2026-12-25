package com.isa.framextv.adb

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey

/**
 * Builds the certificate this app shows when Android's debug bridge asks for a secure (TLS)
 * connection. The bridge only reads the public key out of it and looks that key up in its list of
 * allowed keys, so the certificate is signed with its own key and copies the shape of the ones the
 * adb program on a computer makes.
 */
internal object AdbCertificate {

    private const val OID_COUNTRY = "2.5.4.6"
    private const val OID_ORGANIZATION = "2.5.4.10"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_RSA = "1.2.840.113549.1.1.1"
    private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val OID_SUBJECT_KEY_ID = "2.5.29.14"
    private const val OID_KEY_USAGE = "2.5.29.15"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"

    /**
     * Nothing ever checks the dates, and a projector's clock can be far off just after it starts.
     * So the certificate is valid from the earliest date a clock can show, and carries the value
     * the X.509 standard sets aside for "no end date".
     */
    private const val NOT_BEFORE = "700101000000Z"
    private const val NOT_AFTER = "99991231235959Z"

    /** Bits of the key usage extension: digital signature, certificate signing, CRL signing. */
    private const val KEY_USAGE_BITS = 0x86
    private const val KEY_USAGE_UNUSED_BITS = 1

    /** The name adb gives itself in its own certificates: C=US, O=Android, CN=Adb. */
    val ADB_NAME: ByteArray = name(country = "US", organization = "Android", commonName = "Adb")

    /** An X.509 name with the given parts, in DER. */
    fun name(country: String? = null, organization: String, commonName: String): ByteArray {
        val parts = ArrayList<ByteArray>()
        if (country != null) parts.add(namePart(OID_COUNTRY, Der.printable(country)))
        parts.add(namePart(OID_ORGANIZATION, Der.utf8(organization)))
        parts.add(namePart(OID_COMMON_NAME, Der.utf8(commonName)))
        return Der.sequence(*parts.toTypedArray())
    }

    /**
     * The public key in the standard "SubjectPublicKeyInfo" form, in DER. This is what goes into
     * the certificate, and what Android's debug bridge hashes to tell allowed keys apart.
     */
    fun publicKeyInfo(key: RSAPublicKey): ByteArray =
        Der.sequence(Der.sequence(Der.oid(OID_RSA), Der.nothing()), Der.bits(rsaPublicKey(key)))

    /** A certificate for [publicKey], signed with [privateKey], with [subject] as both owner and issuer. */
    fun selfSigned(privateKey: PrivateKey, publicKey: RSAPublicKey, subject: ByteArray = ADB_NAME): X509Certificate {
        val der = encode(privateKey, publicKey, subject)
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    /** The DER bytes of the certificate that [selfSigned] returns. */
    fun encode(privateKey: PrivateKey, publicKey: RSAPublicKey, subject: ByteArray = ADB_NAME): ByteArray {
        val algorithm = Der.sequence(Der.oid(OID_SHA256_WITH_RSA), Der.nothing())
        val keyId = MessageDigest.getInstance("SHA-1").digest(rsaPublicKey(publicKey))
        val body = Der.sequence(
            Der.tagged(0, Der.integer(BigInteger.valueOf(2))), // version 3
            Der.integer(BigInteger.ONE), // serial number
            algorithm,
            subject, // issuer: the certificate vouches for itself
            Der.sequence(Der.utcTime(NOT_BEFORE), Der.generalizedTime(NOT_AFTER)),
            subject,
            publicKeyInfo(publicKey),
            Der.tagged(
                3,
                Der.sequence(
                    extension(OID_BASIC_CONSTRAINTS, critical = true, value = Der.sequence(Der.boolean(true))),
                    // Android's TLS code refuses a certificate whose stated uses leave out "digital signature".
                    extension(
                        OID_KEY_USAGE,
                        critical = true,
                        value = Der.bits(byteArrayOf(KEY_USAGE_BITS.toByte()), KEY_USAGE_UNUSED_BITS),
                    ),
                    extension(OID_SUBJECT_KEY_ID, critical = false, value = Der.octets(keyId)),
                ),
            ),
        )
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(body)
        return Der.sequence(body, algorithm, Der.bits(signer.sign()))
    }

    /** The bare RSA key (modulus and exponent) as PKCS#1 writes it. */
    private fun rsaPublicKey(key: RSAPublicKey): ByteArray =
        Der.sequence(Der.integer(key.modulus), Der.integer(key.publicExponent))

    private fun namePart(oid: String, value: ByteArray): ByteArray = Der.setOf(Der.sequence(Der.oid(oid), value))

    private fun extension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        if (critical) {
            Der.sequence(Der.oid(oid), Der.boolean(true), Der.octets(value))
        } else {
            Der.sequence(Der.oid(oid), Der.octets(value))
        }
}
