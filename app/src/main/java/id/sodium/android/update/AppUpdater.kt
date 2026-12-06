package id.sodium.android.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import id.sodium.android.agent.HttpException
import id.sodium.android.agent.HttpGet
import id.sodium.android.agent.HttpTransport
import java.io.File
import java.io.IOException

/** Result of one update check against the GitHub Releases API. */
sealed interface CheckResult {
    data class UpToDate(val latest: AppUpdate.ReleaseInfo) : CheckResult
    data class Available(val latest: AppUpdate.ReleaseInfo) : CheckResult
    /** No release (or no release with an APK asset) was found. */
    data object NoReleases : CheckResult
    /** GitHub 403/429 — unauthenticated rate limit (60 req/jam/IP). */
    data object RateLimited : CheckResult
    data class Failed(val message: String) : CheckResult
}

data class DownloadProgress(
    val status: Int,
    val bytesSoFar: Long,
    val bytesTotal: Long,
) {
    /** 0..1, or null while the total size is still unknown. */
    val fraction: Float?
        get() = if (bytesTotal > 0) (bytesSoFar.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * Android side of in-app auto-update: check, download, verify,
 * install. The pure logic (semver, release parsing, URL allowlist)
 * lives in [AppUpdate] and is unit-tested on the JVM.
 *
 * The install is NEVER silent: Android requires the user to confirm
 * on the system installer screen, and this code only launches that
 * screen. The update is an install over the existing app — no
 * uninstall, no data wipe — so logins and services survive.
 */
object AppUpdater {

    private val HEADERS = mapOf(
        "Accept" to "application/vnd.github+json",
        "User-Agent" to "Sodium-Android",
    )

    fun check(
        httpGet: HttpGet = HttpTransport::get,
        currentVersion: String,
    ): CheckResult {
        val body = try {
            httpGet(AppUpdate.RELEASES_API_URL, HEADERS)
        } catch (e: HttpException) {
            return if (e.status == 403 || e.status == 429) {
                CheckResult.RateLimited
            } else {
                CheckResult.Failed("GitHub menjawab HTTP ${e.status} — coba lagi nanti.")
            }
        } catch (_: IOException) {
            return CheckResult.Failed("Tidak ada koneksi internet — coba lagi nanti.")
        } catch (e: Exception) {
            return CheckResult.Failed("Gagal memeriksa update: ${e.message ?: e.javaClass.simpleName}")
        }
        val latest = try {
            AppUpdate.latestRelease(body)
        } catch (_: Exception) {
            return CheckResult.Failed("Respons GitHub tidak valid — coba lagi nanti.")
        } ?: return CheckResult.NoReleases
        return if (AppUpdate.isNewer(latest.tag, currentVersion)) {
            CheckResult.Available(latest)
        } else {
            CheckResult.UpToDate(latest)
        }
    }

    /** File name inside the app-private Downloads folder. */
    fun downloadFileName(release: AppUpdate.ReleaseInfo): String {
        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "sodium-update-$safeTag.apk"
    }

    fun downloadFile(context: Context, release: AppUpdate.ReleaseInfo): File =
        File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            downloadFileName(release),
        )

    /** Enqueue the APK download; returns the DownloadManager id, or -1 on failure. */
    fun enqueueDownload(context: Context, release: AppUpdate.ReleaseInfo): Long {
        if (!AppUpdate.isAllowedDownloadUrl(release.apkUrl)) return -1
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("Update Sodium-Android ${release.displayVersion}")
            .setDescription("Mengunduh update — data dan login Anda tetap aman.")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(
                context,
                Environment.DIRECTORY_DOWNLOADS,
                downloadFileName(release),
            )
        return try {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
        } catch (_: Exception) {
            -1L
        }
    }

    fun queryDownload(context: Context, downloadId: Long): DownloadProgress? {
        return try {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
            cursor.use {
                if (!it.moveToFirst()) return null
                val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val soFar = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                DownloadProgress(status, soFar, total)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Verify a downloaded APK before prompting install: the file must
     * exist, its size must match the asset size from the API, and its
     * package name must be `id.sodium.android` (a wrong or tampered
     * file is rejected here, never installed).
     */
    fun verifyDownload(context: Context, release: AppUpdate.ReleaseInfo): Boolean {
        val file = downloadFile(context, release)
        if (!file.exists() || !file.isFile) return false
        if (release.apkSize > 0 && file.length() != release.apkSize) return false
        val info = try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
        } catch (_: Exception) {
            null
        } ?: return false
        return info.packageName == AppUpdate.APP_PACKAGE_NAME
    }

    /** True when the app may ask the system to install unknown apps. */
    fun canRequestInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    /** System settings page where the user grants "install unknown apps". */
    fun installSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** Intent that opens the system installer for the verified APK. */
    fun installIntent(context: Context, release: AppUpdate.ReleaseInfo): Intent? {
        val file = downloadFile(context, release)
        if (!file.exists()) return null
        val uri = try {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        } catch (_: Exception) {
            return null
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
