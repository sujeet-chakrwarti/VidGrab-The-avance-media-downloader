package com.videodownloader.app.data.vpn

import android.app.Activity
import android.content.Context
import android.security.KeyChain
import android.util.Log
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.Date

/**
 * §3.1.3: on first enabling Background Fetching, generate a local root CA and walk the
 * user through installing it (Settings -> Encryption & Credentials -> Install a certificate).
 *
 * Uses BouncyCastle to build self-signed X.509 v3 CA certificates and dynamically
 * generate per-host leaf certificates for local TLS termination.
 *
 * IMPORTANT: Android ships a crippled BouncyCastle provider that shadows the full one.
 * We must remove Android's built-in BC provider first, then register the full one, and
 * pass the provider *object* (not the string name) to builders.
 */
class CertificateManager(private val context: Context) {

    companion object {
        private const val TAG = "CertificateManager"
        private const val KEYSTORE_ALIAS = "vd_local_root_ca"
        private const val CA_FILE_NAME = "vd_ca.p12"
        private const val CA_PASSWORD = "videodownloader"

        /**
         * The full BouncyCastle provider instance.
         * Android's platform ships its own trimmed "BC" provider that lacks many algorithms.
         * We remove it and install the full one so JcaContentSignerBuilder can find
         * SHA256WithRSA.
         */
        val bcProvider: BouncyCastleProvider = BouncyCastleProvider()

        init {
            // Remove Android's crippled BC provider, then add the full one.
            try {
                Security.removeProvider("BC")
            } catch (_: Exception) { /* not present — fine */ }
            Security.insertProviderAt(bcProvider, 1)
            Log.d(TAG, "BouncyCastle provider installed: ${bcProvider.name} v${bcProvider.version}")
        }
    }

    private var cachedCaKeyPair: KeyPair? = null
    private var cachedCaCert: X509Certificate? = null

    val rootCaCert: X509Certificate?
        get() {
            ensureCaGenerated()
            return cachedCaCert
        }

    private val leafCertCache = java.util.concurrent.ConcurrentHashMap<String, Pair<X509Certificate, PrivateKey>>()

    fun getOrCreateLeafCertificate(hostname: String): Pair<X509Certificate, PrivateKey> =
        leafCertCache.computeIfAbsent(hostname) { generateLeafCertificate(it) }

    fun hasGeneratedCa(): Boolean {
        val file = File(context.filesDir, CA_FILE_NAME)
        if (file.exists()) return true
        val backupFile = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            ".vidgrab_ca.p12"
        )
        if (backupFile.exists()) {
            runCatching {
                file.writeBytes(backupFile.readBytes())
                Log.i(TAG, "Restored CA certificate from persistent backup")
                return true
            }
        }
        return false
    }

    /** Generates the CA keypair/cert if absent. Call before prompting install. */
    fun ensureCaGenerated() {
        if (hasGeneratedCa()) {
            loadCaFromFile()
            return
        }

        // Generate RSA 2048-bit keypair
        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val caKeyPair = keyGen.generateKeyPair()

        // Build self-signed CA certificate valid for 10 years
        val now = Date()
        val cal = Calendar.getInstance().apply {
            time = now
            add(Calendar.YEAR, 10)
        }
        val notAfter = cal.time

        val issuer = X500Name("CN=VidGrab Local CA, O=VidGrab, L=Local")
        val serial = BigInteger.valueOf(System.currentTimeMillis())

        val certBuilder = JcaX509v3CertificateBuilder(
            issuer,
            serial,
            now,
            notAfter,
            issuer,
            caKeyPair.public,
        )

        // CA extensions
        certBuilder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        certBuilder.addExtension(
            Extension.keyUsage, true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign)
        )

        // Pass the provider *object* — NOT the string "BC" — to avoid Android's
        // stripped provider being selected.
        val signer = JcaContentSignerBuilder("SHA256WithRSA")
            .setProvider(bcProvider)
            .build(caKeyPair.private)

        val caCert = JcaX509CertificateConverter()
            .setProvider(bcProvider)
            .getCertificate(certBuilder.build(signer))

        // Store to PKCS12 file in app private storage
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(KEYSTORE_ALIAS, caKeyPair.private, CA_PASSWORD.toCharArray(), arrayOf(caCert))

        val caFile = File(context.filesDir, CA_FILE_NAME)
        caFile.outputStream().use { out ->
            ks.store(out, CA_PASSWORD.toCharArray())
        }

        // Write persistent backup so clearing app data does not invalidate the installed system CA
        runCatching {
            val backupFile = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                ".vidgrab_ca.p12"
            )
            backupFile.writeBytes(caFile.readBytes())
        }

        cachedCaKeyPair = caKeyPair
        cachedCaCert = caCert
        Log.i(TAG, "CA certificate generated and stored")
    }

    private fun loadCaFromFile() {
        if (cachedCaCert != null) return
        val file = File(context.filesDir, CA_FILE_NAME)
        if (!file.exists()) return

        val ks = KeyStore.getInstance("PKCS12")
        file.inputStream().use { ks.load(it, CA_PASSWORD.toCharArray()) }

        val privateKey = ks.getKey(KEYSTORE_ALIAS, CA_PASSWORD.toCharArray()) as? PrivateKey ?: return
        val cert = ks.getCertificate(KEYSTORE_ALIAS) as? X509Certificate ?: return

        cachedCaCert = cert
        cachedCaKeyPair = KeyPair(cert.publicKey, privateKey)

        runCatching {
            val backupFile = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                ".vidgrab_ca.p12"
            )
            if (!backupFile.exists() && file.exists()) {
                backupFile.writeBytes(file.readBytes())
            }
        }
        Log.d(TAG, "CA certificate loaded from file")
    }

    /** Returns the DER-encoded CA certificate for system installation. */
    fun getCaCertificateDer(): ByteArray {
        ensureCaGenerated()
        return cachedCaCert?.encoded ?: ByteArray(0)
    }

    /**
     * Dynamically generates a per-host TLS leaf certificate signed by the CA.
     * Used by LocalProxyServer to terminate TLS for intercepted connections.
     */
    fun generateLeafCertificate(hostname: String): Pair<X509Certificate, PrivateKey> {
        ensureCaGenerated()
        val caKeyPair = cachedCaKeyPair ?: error("CA not generated")
        val caCert = cachedCaCert ?: error("CA cert not available")

        // Generate a leaf keypair
        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val leafKeyPair = keyGen.generateKeyPair()

        val notBefore = Date(System.currentTimeMillis() - 24 * 60 * 60 * 1000L) // Yesterday to prevent clock skew
        val notAfter = Date(System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000L) // 1 year validity

        val issuer = JcaX509CertificateHolder(caCert).subject
        val subject = X500Name("CN=$hostname")
        val serial = BigInteger.valueOf(System.nanoTime())

        val certBuilder = JcaX509v3CertificateBuilder(
            issuer,
            serial,
            notBefore,
            notAfter,
            subject,
            leafKeyPair.public,
        )

        // 1. Not a CA
        certBuilder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))

        // 2. Key usage: digital signature & key encipherment
        certBuilder.addExtension(
            Extension.keyUsage, true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment)
        )

        // 3. Extended key usage: serverAuth (MANDATORY for TLS server verification in modern browsers like Chrome)
        certBuilder.addExtension(
            Extension.extendedKeyUsage, false,
            ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)
        )

        // 4. SAN (Subject Alternative Name) for hostname matching
        val san = if (hostname.matches(Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}$"""))) {
            GeneralNames(GeneralName(GeneralName.iPAddress, hostname))
        } else {
            GeneralNames(GeneralName(GeneralName.dNSName, hostname))
        }
        certBuilder.addExtension(Extension.subjectAlternativeName, false, san)

        val signer = JcaContentSignerBuilder("SHA256WithRSA")
            .setProvider(bcProvider)
            .build(caKeyPair.private)

        val leafCert = JcaX509CertificateConverter()
            .setProvider(bcProvider)
            .getCertificate(certBuilder.build(signer))

        return leafCert to leafKeyPair.private
    }

    /** Launches the system "install a certificate" flow (§3.1.3). */
    fun requestCaInstall(activity: Activity, caCertDer: ByteArray) {
        val intent = KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_CERTIFICATE, caCertDer)
            putExtra(KeyChain.EXTRA_NAME, "VidGrab Local CA")
        }
        activity.startActivity(intent)
    }

    /**
     * Exports the CA certificate as a .cer file to the user's Downloads folder
     * using MediaStore (no WRITE_EXTERNAL_STORAGE needed on Android 10+).
     * Returns the display name on success, null on failure.
     */
    fun exportCertToDownloads(): String? {
        ensureCaGenerated()
        val der = getCaCertificateDer()
        if (der.isEmpty()) return null

        val fileName = "VidGrab_CA.crt"

        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                // API 29+: use MediaStore
                val resolver = context.contentResolver
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/x-x509-ca-cert")
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }

                // Delete existing files with same name first
                resolver.delete(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${android.provider.MediaStore.Downloads.DISPLAY_NAME}=?",
                    arrayOf(fileName)
                )
                // Also delete old .cer variants
                resolver.delete(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${android.provider.MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
                    arrayOf("VidGrab_CA.cer%")
                )

                val uri = resolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return null

                resolver.openOutputStream(uri)?.use { it.write(der) }

                values.clear()
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                // Older devices: write to external Downloads directly
                val dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS
                )
                dir.mkdirs()
                val file = File(dir, fileName)
                file.writeBytes(der)
            }
            Log.i(TAG, "CA certificate exported to Downloads/$fileName")
            fileName
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export CA certificate: ${e.message}", e)
            null
        }
    }

    /** Returns true if the .crt file exists in Downloads. */
    fun isCertExportedToDownloads(): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val cursor = resolver.query(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(android.provider.MediaStore.Downloads._ID),
                    "${android.provider.MediaStore.Downloads.DISPLAY_NAME}=?",
                    arrayOf("VidGrab_CA.crt"),
                    null
                )
                val exists = (cursor?.count ?: 0) > 0
                cursor?.close()
                exists
            } else {
                val dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS
                )
                File(dir, "VidGrab_CA.crt").exists()
            }
        } catch (_: Exception) {
            false
        }
    }
}
