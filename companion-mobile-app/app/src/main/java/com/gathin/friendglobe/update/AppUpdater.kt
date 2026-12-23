package com.gathin.friendglobe.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.gathin.friendglobe.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String
)

/**
 * Self-update helper backed by Firebase Hosting (`/app/version.json` + HTTPS APK).
 * Uses Android's official package installer prompt (`FileProvider` + `REQUEST_INSTALL_PACKAGES`)
 * and verifies SHA-256 before opening the installer so phones update cleanly without USB.
 */
object AppUpdater {

    const val VERSION_URL = "https://saud-friend-globe-888.web.app/app/version.json"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val UPDATE_FILE_NAME = "friend-globe-update.apk"

    fun parseVersionJson(rawJson: String): UpdateInfo? {
        return runCatching {
            val code = Regex("\"versionCode\"\\s*:\\s*(\\d+)")
                .find(rawJson)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val name = extractJsonString(rawJson, "versionName")
            val url = extractJsonString(rawJson, "apkUrl")
            val sha = extractJsonString(rawJson, "sha256").lowercase()
            val notes = extractJsonString(rawJson, "notes")
            if (code <= 0 || name.isEmpty() || !url.startsWith("https://")) return null
            UpdateInfo(code, name, url, sha, notes)
        }.getOrNull()
    }

    private fun extractJsonString(json: String, key: String): String {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json)
            ?: return ""
        return m.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\\\", "\\")
            .trim()
    }

    fun isUpdateAvailable(localVersionCode: Int, remote: UpdateInfo): Boolean =
        remote.versionCode > localVersionCode

    /** Reads the live installed versionCode from PackageManager to avoid stale BuildConfig inlining. */
    fun installedVersionCode(context: Context): Int {
        return runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt()
            else @Suppress("DEPRECATION") info.versionCode
        }.getOrDefault(BuildConfig.VERSION_CODE)
    }

    /** Reads the live installed versionName from PackageManager to avoid stale BuildConfig inlining. */
    fun installedVersionName(context: Context): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
    }

    suspend fun fetchLatest(context: Context? = null): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val localCode = if (context != null) installedVersionCode(context) else BuildConfig.VERSION_CODE
            val conn = (URL("$VERSION_URL?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                useCaches = false
            }
            try {
                if (conn.responseCode !in 200..299) {
                    error("Update server returned HTTP ${conn.responseCode}")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val remote = parseVersionJson(body) ?: return@runCatching null
                if (isUpdateAvailable(localCode, remote)) remote else null
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(info.apkUrl.startsWith("https://")) { "Update URL must use HTTPS" }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, UPDATE_FILE_NAME)
            val temp = File(dir, "$UPDATE_FILE_NAME.part")
            if (temp.exists()) temp.delete()

            val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 60_000
                requestMethod = "GET"
                useCaches = false
            }
            try {
                if (conn.responseCode !in 200..299) {
                    error("Download failed (HTTP ${conn.responseCode})")
                }
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(temp).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }

                if (info.sha256.isNotEmpty()) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(info.sha256, ignoreCase = true)) {
                        temp.delete()
                        error("Downloaded APK failed integrity check")
                    }
                }

                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                onProgress(100)
                target
            } finally {
                conn.disconnect()
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
