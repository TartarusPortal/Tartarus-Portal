package com.v2ray.ang.handler

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Tartarus Portal in-app update (2026-12-18, Matin's call): the panel
 * decides the mode — off, optional (sheet with Later) or forced (sheet
 * that cannot be dismissed) — plus the latest version, the changelog
 * text and the direct APK link. The APK downloads inside the app with
 * progress and installs over the current version (same signing key),
 * so the license and settings survive.
 */
object TartarusInAppUpdate {

    /** Update prompt state for the sheet. */
    sealed interface State {
        data object Available : State
        data class Downloading(val percent: Int) : State
        data object ReadyToInstall : State
        data object Failed : State
    }

    private val cancelled = AtomicBoolean(false)

    /**
     * Whether the update sheet should show at all: mode is not off and
     * the panel's latest version is newer than the running build.
     * Pure; internal for unit tests.
     */
    internal fun shouldShow(
        config: TartarusPanelSync.TartarusAppConfig,
        currentVersion: String,
    ): Boolean {
        if (config.updateMode == "off") return false
        return TartarusPanelSync.isNewerVersion(
            config.latest_version ?: "",
            currentVersion,
        )
    }

    /** Forced mode blocks the app until the update is installed. */
    internal fun isForced(
        config: TartarusPanelSync.TartarusAppConfig,
    ): Boolean = config.updateMode == "forced"

    fun cancelDownload() {
        cancelled.set(true)
    }

    /**
     * Downloads [apkUrl] into the app cache, reporting 0..100 percent
     * (or -1 while the total size is unknown). Returns the APK file,
     * or null on failure/cancel. Follows the GitHub release redirect
     * to the signed asset URL (OkHttp default).
     */
    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        cancelled.set(false)
        val target = File(context.cacheDir, "tartarus-update.apk")
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", "TartarusPortal")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    LogUtil.e(
                        AppConfig.TAG,
                        "TartarusInAppUpdate: HTTP ${response.code}",
                    )
                    return@withContext null
                }
                val body = response.body ?: return@withContext null
                val total = body.contentLength()
                var downloaded = 0L
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    while (true) {
                        if (cancelled.get()) {
                            target.delete()
                            return@withContext null
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        onProgress(
                            if (total > 0) {
                                (downloaded * 100 / total).toInt()
                                    .coerceIn(0, 100)
                            } else {
                                -1
                            },
                        )
                    }
                }
            }
            // A truncated download must never reach the installer.
            if (target.length() < 1_000_000L) {
                LogUtil.e(
                    AppConfig.TAG,
                    "TartarusInAppUpdate: file too small ${target.length()}",
                )
                target.delete()
                return@withContext null
            }
            target
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusInAppUpdate: download failed", e)
            target.delete()
            null
        }
    }

    /** True when Android lets this app ask to install packages. */
    fun canInstall(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /** Opens the system screen where the user allows installs. */
    fun openInstallPermissionSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Hands the downloaded APK to the Android installer. */
    fun installApk(context: Context, apk: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.cache",
                apk,
            )
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(
                        uri,
                        "application/vnd.android.package-archive",
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
            true
        }.getOrElse {
            LogUtil.e(AppConfig.TAG, "TartarusInAppUpdate: install failed", it)
            false
        }
    }
}
