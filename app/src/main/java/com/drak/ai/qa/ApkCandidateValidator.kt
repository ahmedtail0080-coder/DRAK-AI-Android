package com.drak.ai.qa

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

enum class ApkValidationState { VALID, INVALID, BLOCKED }

data class ApkCandidateReport(
    val state: ApkValidationState,
    val fileName: String,
    val bytes: Long,
    val sha256: String?,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int?,
    val debuggable: Boolean?,
    val certificateSha256: String?,
    val reasons: List<String>,
    val warnings: List<String> = emptyList(),
) {
    val canInstall: Boolean get() = state == ApkValidationState.VALID
    fun summary(): String = buildString {
        appendLine("APK: $fileName ($bytes bytes)")
        appendLine("SHA-256: $sha256")
        appendLine("Package: $packageName")
        appendLine("Version: $versionName ($versionCode)")
        appendLine("minSdk: $minSdk")
        appendLine("Debuggable: $debuggable")
        appendLine("Certificate SHA-256: $certificateSha256")
        append("State: $state")
        warnings.forEach { appendLine(); append("WARNING: $it") }
        reasons.forEach { appendLine(); append("ERROR: $it") }
    }.trim()
}

/**
 * Read-only validation of an APK candidate. It never installs, deletes, launches or executes the APK.
 * A successful result means only that the archive metadata, package, SDK floor, release flag and signer
 * matched the expected values; Android's Package Installer remains responsible for installation.
 */
class ApkCandidateValidator(
    private val packageManager: PackageManager,
    private val expectedPackage: String = EXPECTED_PACKAGE,
    expectedCertificateSha256: String = EXPECTED_CERT_SHA256,
    expectedSha256: String? = null,
    private val deviceSdk: Int = Build.VERSION.SDK_INT,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val expectedCert = normalizeFingerprint(expectedCertificateSha256)
    private val expectedFileHash = expectedSha256?.let(::normalizeFingerprint).orEmpty()

    fun validate(file: File): ApkCandidateReport {
        val reasons = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (!file.isFile || !file.canRead()) {
            return ApkCandidateReport(
                ApkValidationState.INVALID, file.name, 0, null, null, null, null, null, null, null,
                listOf("ملف APK غير موجود أو لا يمكن قراءته"),
            )
        }
        val size = file.length()
        if (size <= 0 || size > maxBytes) reasons += "حجم الملف غير صالح أو يتجاوز الحد " + (maxBytes / 1024 / 1024) + "MB"

        val digest = runCatching { sha256(file) }.getOrNull()
        if (digest == null) reasons += "تعذر حساب SHA-256 للملف"
        else if (expectedFileHash.isBlank()) warnings += "لا توجد بصمة SHA-256 موثوقة من مصدر الإصدار للمقارنة؛ تم الاعتماد أيضًا على شهادة التوقيع المعتمدة."
        else if (!constantTimeEquals(normalizeFingerprint(digest), expectedFileHash)) reasons += "بصمة SHA-256 للملف لا تطابق بصمة إصدار GitHub."

        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = runCatching { packageManager.getPackageArchiveInfo(file.absolutePath, flags) }.getOrNull()
        if (info == null) {
            reasons += "تعذر قراءة معلومات APK؛ قد يكون الملف تالفًا أو ليس APK"
            return ApkCandidateReport(ApkValidationState.INVALID, file.name, size, digest, null, null, null, null, null, null, reasons)
        }

        val appInfo = info.applicationInfo
        val packageName = info.packageName
        val minSdk = appInfo?.minSdkVersion
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val debuggable = appInfo != null && (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val certDigest = signerDigest(info)

        if (packageName != expectedPackage) reasons += "اسم الحزمة لا يطابق " + expectedPackage
        if (minSdk == null || minSdk > deviceSdk) reasons += "النسخة لا تدعم Android API " + deviceSdk + " (minSdk=" + (minSdk ?: -1) + ")"
        if (debuggable) reasons += "هذه نسخة Debug؛ لا تُقبل كمرشح Release"
        if (certDigest == null) reasons += "لم يتم العثور على شهادة توقيع صالحة"
        else if (expectedCert.isNotBlank() && !constantTimeEquals(normalizeFingerprint(certDigest), expectedCert)) {
            reasons += "بصمة شهادة التوقيع لا تطابق شهادة الإصدار المعتمدة"
        }

        return ApkCandidateReport(
            state = if (reasons.isEmpty()) ApkValidationState.VALID else ApkValidationState.INVALID,
            fileName = file.name,
            bytes = size,
            sha256 = digest,
            packageName = packageName,
            versionName = info.versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            debuggable = debuggable,
            certificateSha256 = certDigest,
            reasons = reasons,
        )
    }

    private fun signerDigest(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return null
        if (signatures.isEmpty() || signatures.size != 1) return null
        val bytes = signatures[0].toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) digest.update(buffer, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    private fun normalizeFingerprint(value: String): String =
        value.filter { it.isLetterOrDigit() }.lowercase()

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.US_ASCII), b.toByteArray(Charsets.US_ASCII))

    companion object {
        const val EXPECTED_PACKAGE = "com.drak.ai"
        // Owner-approved certificate fingerprint recorded in the repository's signing handoff.
        const val EXPECTED_CERT_SHA256 = "cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23"
        const val DEFAULT_MAX_BYTES = 250L * 1024L * 1024L
    }
}
