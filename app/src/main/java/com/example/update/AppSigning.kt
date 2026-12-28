package com.example.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * The key StreamShield's published builds are signed with, and checks against it.
 *
 * GitHub's "Build APK" workflow signs every build with the shared debug.keystore
 * ("CN=Android Debug"); [OFFICIAL_CERT_SHA256] is the SHA-256 of its certificate. It is public
 * (every APK carries the certificate), not a secret. The app offers updates only when this copy
 * is signed with it (a copy signed with another key gets its updates from wherever it came
 * from), and installs a downloaded update only when the APK is signed with it too, on top of
 * the published size and SHA-256 (Android itself also refuses an update with another key).
 */
object AppSigning {
    /** SHA-256 of the official signing certificate, lowercase hex without colons. */
    const val OFFICIAL_CERT_SHA256 = "ca5bd1dc4cf805f11fa4c16ae1f98a07e84b9cefaeb79414f14f33c683b6c086"

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** "CA:5B:D1:..." or "ca5bd1..." to the plain lowercase form. */
    fun normalize(fingerprint: String): String = fingerprint.replace(":", "").trim().lowercase()

    /**
     * True when the signers are exactly the expected certificate: at least one, and every one of
     * them matching (a second, unknown signer is not ours).
     */
    fun isOfficial(certificates: List<ByteArray>, expected: String = OFFICIAL_CERT_SHA256): Boolean {
        val want = normalize(expected)
        return certificates.isNotEmpty() && certificates.all { sha256Hex(it) == want }
    }

    /**
     * Whether this installed copy is signed with the official key; null when Android would not
     * say. A few milliseconds (a package manager call): call it off the main thread.
     */
    fun installedIsOfficial(context: Context, expected: String = OFFICIAL_CERT_SHA256): Boolean? = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        signers(info)?.let { isOfficial(it, expected) }
    } catch (_: Exception) {
        null
    }

    /**
     * Whether a downloaded APK is StreamShield (this package) signed with the official key.
     * Anything Android cannot read as an APK is not.
     */
    fun apkIsOfficial(context: Context, apk: File, expected: String = OFFICIAL_CERT_SHA256): Boolean = try {
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, archiveFlags())
        info != null && info.packageName == context.packageName &&
            signers(info)?.let { isOfficial(it, expected) } == true
    } catch (_: Exception) {
        false
    }

    /**
     * What to ask [PackageManager.getPackageArchiveInfo] for. GET_SIGNATURES always, also on
     * Android 9+: Android 9, 10 and the first Android 13 release read an archive's certificates
     * only when that flag is set (AOSP's getPackageArchiveInfo), so GET_SIGNING_CERTIFICATES alone
     * left `signingInfo` null there and every genuine update was refused. Android 11, 12, 13 QPR3
     * and later honour either flag; asking for both is what works everywhere.
     */
    @Suppress("DEPRECATION")
    internal fun archiveFlags(sdk: Int = Build.VERSION.SDK_INT): Int =
        if (sdk >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    /**
     * The certificates the package is signed with now (not past ones of a key rotation). Falls
     * back to the old `signatures` when Android gave no `signingInfo` (see [archiveFlags]); the
     * two agree here, StreamShield's key has never been rotated.
     */
    internal fun signers(info: PackageInfo?): List<ByteArray>? {
        info ?: return null
        @Suppress("DEPRECATION")
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: info.signatures
        } else {
            info.signatures
        }
        return signatures?.map { it.toByteArray() }
    }
}
