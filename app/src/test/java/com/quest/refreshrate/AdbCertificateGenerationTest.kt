package com.quest.refreshrate

import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.PrivateKeyUsagePeriod
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

class AdbCertificateGenerationTest {

    @Test
    fun generatesAndReloadsSelfSignedX509Certificate() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        val notAfter = Date(System.currentTimeMillis() + 25L * 365L * 86_400_000L)
        val serial = BigInteger(64, SecureRandom()).abs()
        val subject = X500Name("CN=QuestRefreshRate")

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        val extUtils = JcaX509ExtensionUtils()
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extUtils.createSubjectKeyIdentifier(keyPair.public)
        )
        val period = ASN1EncodableVector().apply {
            add(DERTaggedObject(false, 0, ASN1GeneralizedTime(notBefore)))
            add(DERTaggedObject(false, 1, ASN1GeneralizedTime(notAfter)))
        }
        builder.addExtension(
            Extension.privateKeyUsagePeriod,
            false,
            PrivateKeyUsagePeriod.getInstance(DERSequence(period))
        )

        val signer = JcaContentSignerBuilder("SHA512withRSA").build(keyPair.private)
        val certHolder = builder.build(signer)
        val cert = JcaX509CertificateConverter().getCertificate(certHolder)

        assertNotNull(cert)
        cert.verify(keyPair.public)

        // Verify PKCS8 private key + X509 DER round-trip persistence
        val reloadedKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyPair.private.encoded))
        val reloadedCert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(cert.encoded))

        assertEquals(keyPair.private, reloadedKey)
        assertEquals(cert, reloadedCert)
    }
}
