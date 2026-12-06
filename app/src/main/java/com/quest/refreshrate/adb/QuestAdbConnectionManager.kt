package com.quest.refreshrate.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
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
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Persistent ADB key & TLS certificate manager so Wireless Debugging pairing
 * and USB/TCP authorization survive app restarts and Meta Quest reboots.
 */
class QuestAdbConnectionManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val keyDir: File = File(context.createDeviceProtectedStorageContext().filesDir, "adb_identity")
    private val privateKeyFile = File(keyDir, "adb_private.pk8")
    private val certFile = File(keyDir, "adb_cert.der")

    private val privateKey: PrivateKey
    private val certificate: Certificate

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(8, TimeUnit.SECONDS)
        setThrowOnUnauthorised(false)
        val loaded = loadOrCreateIdentity()
        privateKey = loaded.first
        certificate = loaded.second
    }

    private fun loadOrCreateIdentity(): Pair<PrivateKey, Certificate> {
        if (privateKeyFile.exists() && certFile.exists()) {
            try {
                val keySpec = PKCS8EncodedKeySpec(privateKeyFile.readBytes())
                val privKey = KeyFactory.getInstance("RSA").generatePrivate(keySpec)
                val certFactory = CertificateFactory.getInstance("X.509")
                val cert = certFactory.generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                return privKey to cert
            } catch (_: Exception) {
                // Regenerate if corrupted
            }
        }

        if (!keyDir.exists()) {
            keyDir.mkdirs()
        }

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        // Valid for 25 years so the paired certificate never expires prematurely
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

        privateKeyFile.writeBytes(keyPair.private.encoded)
        certFile.writeBytes(cert.encoded)

        return keyPair.private to cert
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = certificate

    override fun getDeviceName(): String = "QuestRefreshRate"

    companion object {
        @Volatile
        private var instance: QuestAdbConnectionManager? = null

        fun getInstance(context: Context): QuestAdbConnectionManager {
            return instance ?: synchronized(this) {
                instance ?: QuestAdbConnectionManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
