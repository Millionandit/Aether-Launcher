/*
 * This file is part of Aether Launcher
 * Copyright (c) 2026   Aether Launcher Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */

package com.neoapps.neolauncher.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.android.launcher3.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object AetherUpdater {
    const val LATEST_RELEASE_API =
        "https://api.github.com/repos/Millionandit/Aether-Launcher/releases/latest"
    const val RELEASES_PAGE = "https://github.com/Millionandit/Aether-Launcher/releases"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val USER_AGENT = "Aether-Launcher-Updater"
    private const val MAX_REDIRECTS = 6

    data class ReleaseInfo(
        val tagName: String,
        val name: String,
        val notes: String,
        val apkUrl: String?,
        val assetSize: Long,
        val htmlUrl: String,
    )

    sealed class UpdateState {
        data object Idle : UpdateState()
        data object Checking : UpdateState()
        data class UpToDate(val currentVersion: String, val release: ReleaseInfo) : UpdateState()
        data class UpdateAvailable(val release: ReleaseInfo) : UpdateState()
        data class Downloading(
            val release: ReleaseInfo,
            val progress: Float,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : UpdateState()

        data class ReadyToInstall(val release: ReleaseInfo, val file: File) : UpdateState()
        data class Error(val message: String) : UpdateState()
    }

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingInstallFile: File? = null
    private var downloadJobActive = false

    val currentVersion: String
        get() = BuildConfig.VERSION_NAME ?: "1.0.0"

    fun check(context: Context, force: Boolean = false) {
        val current = state
        if (downloadJobActive || current is UpdateState.Downloading) return
        if (!force && current is UpdateState.ReadyToInstall && current.file.exists()) return

        val appContext = context.applicationContext
        scope.launch {
            state = UpdateState.Checking
            val result = withContext(Dispatchers.IO) { fetchLatestRelease(appContext) }
            result.fold(
                onSuccess = { release ->
                    state = if (isNewerVersion(release.tagName, currentVersion)) {
                        UpdateState.UpdateAvailable(release)
                    } else {
                        UpdateState.UpToDate(currentVersion, release)
                    }
                },
                onFailure = { error ->
                    state = UpdateState.Error(
                        error.message ?: "Could not check for updates. Please check your internet connection."
                    )
                }
            )
        }
    }

    private fun fetchLatestRelease(context: Context): Result<ReleaseInfo> {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(LATEST_RELEASE_API)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            val code = connection.responseCode
            if (code == 404) {
                return Result.failure(IOException("No public release was found on GitHub yet."))
            }
            if (code !in 200..299) {
                return Result.failure(IOException("GitHub returned HTTP $code. Please try again later."))
            }
            val bodyText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(bodyText)
            if (json.optBoolean("draft", false)) {
                return Result.failure(IOException("The latest release is still in draft."))
            }
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) {
                return Result.failure(IOException("Release information from GitHub was incomplete."))
            }
            val name = json.optString("name", "").let { if (it.isBlank() || it == "null") tagName else it }
            val rawNotes = json.optString("body", "")
            val notes = if (rawNotes == "null") "" else rawNotes.trim()
            val htmlUrl = json.optString("html_url", "").let {
                if (it.isBlank() || it == "null") RELEASES_PAGE else it
            }
            var apkUrl: String? = null
            var assetSize = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val assetName = asset.optString("name", "")
                    if (assetName.endsWith(".apk", ignoreCase = true)) {
                        val downloadUrl = asset.optString("browser_download_url", "")
                        if (downloadUrl.isNotBlank() && downloadUrl != "null") {
                            apkUrl = downloadUrl
                            assetSize = asset.optLong("size", 0L)
                            if (assetName.contains("Aether", ignoreCase = true)) break
                        }
                    }
                }
            }
            Result.success(ReleaseInfo(tagName, name, notes, apkUrl, assetSize, htmlUrl))
        } catch (e: java.net.UnknownHostException) {
            Result.failure(IOException("No internet connection. Check your network and try again."))
        } catch (e: java.net.SocketTimeoutException) {
            Result.failure(IOException("Connection timed out while contacting GitHub. Please try again."))
        } catch (t: Throwable) {
            Result.failure(IOException(t.message ?: "Failed to check for updates."))
        } finally {
            connection?.disconnect()
        }
    }

    fun download(context: Context, release: ReleaseInfo) {
        val downloadUrl = release.apkUrl
        if (downloadUrl.isNullOrBlank()) {
            openReleasePage(context, release.htmlUrl)
            return
        }
        if (downloadJobActive) return
        downloadJobActive = true
        val appContext = context.applicationContext
        scope.launch {
            state = UpdateState.Downloading(release, 0f, 0L, release.assetSize)
            val result = withContext(Dispatchers.IO) {
                downloadToCache(appContext, downloadUrl, release) { progress, done, total ->
                    scope.launch { state = UpdateState.Downloading(release, progress, done, total) }
                }
            }
            downloadJobActive = false
            result.fold(
                onSuccess = { file ->
                    state = UpdateState.ReadyToInstall(release, file)
                    install(appContext, file)
                },
                onFailure = { error ->
                    state = UpdateState.Error(error.message ?: "Download failed. Please try again.")
                }
            )
        }
    }

    private fun downloadToCache(
        context: Context,
        startUrl: String,
        release: ReleaseInfo,
        onProgress: (Float, Long, Long) -> Unit,
    ): Result<File> {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists()) updatesDir.mkdirs()
        val safeTag = release.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(updatesDir, "Aether-Launcher-$safeTag.apk")
        val temp = File(updatesDir, "$safeTag.apk.downloading")
        if (temp.exists()) temp.delete()

        var connection: HttpURLConnection? = null
        return try {
            var currentUrl = startUrl
            var hops = 0
            while (true) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                connection = conn
                val code = conn.responseCode
                if (code in intArrayOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank() || ++hops > MAX_REDIRECTS) {
                        throw IOException("Too many redirects while downloading the update.")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IOException("Download failed (HTTP $code).")
                }
                val headerSize = conn.contentLengthLong
                val totalBytes = when {
                    headerSize > 0 -> headerSize
                    release.assetSize > 0 -> release.assetSize
                    else -> -1L
                }
                conn.inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport > 200L) {
                                lastReport = now
                                val p = if (totalBytes > 0) (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
                                onProgress(p, downloaded, totalBytes.coerceAtLeast(0L))
                            }
                        }
                        output.fd.sync()
                        onProgress(1f, downloaded, if (totalBytes > 0) totalBytes else downloaded)
                    }
                }
                conn.disconnect()
                break
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            // Remove stale APKs from previous update attempts.
            updatesDir.listFiles()?.forEach { f ->
                if (f != target && (f.name.endsWith(".apk") || f.name.endsWith(".downloading"))) {
                    runCatching { f.delete() }
                }
            }
            Result.success(target)
        } catch (t: Throwable) {
            runCatching { temp.delete() }
            Result.failure(IOException(t.message ?: "Could not save the downloaded APK."))
        } finally {
            connection?.disconnect()
        }
    }

    fun install(context: Context, file: File) {
        if (!file.exists()) {
            state = UpdateState.Error("The downloaded APK file was not found. Please download it again.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallFile = file
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                Toast.makeText(
                    context,
                    "Allow Aether Launcher to install unknown apps, then return to finish updating.",
                    Toast.LENGTH_LONG
                ).show()
            } catch (t: Throwable) {
                Toast.makeText(
                    context,
                    "Please enable 'Install unknown apps' for Aether Launcher in system settings, then tap Install.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        pendingInstallFile = null
        launchPackageInstaller(context, file)
    }

    fun resumePendingInstall(context: Context) {
        val pending = pendingInstallFile ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallFile = null
            launchPackageInstaller(context, pending)
        }
    }

    private fun launchPackageInstaller(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.pairipfileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.pairipfileprovider",
                    file
                )
                val fallback = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (t: Throwable) {
                Toast.makeText(context, "No package installer found on this device.", Toast.LENGTH_LONG).show()
            }
        } catch (t: Throwable) {
            Toast.makeText(
                context,
                "Could not open the installer: ${t.message ?: t.javaClass.simpleName}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun openReleasePage(context: Context, url: String = RELEASES_PAGE) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
        }
    }

    /**
     * Compares numeric dot-separated version segments (ignoring a leading 'v').
     * If numeric parts tie, a non-suffixed release is newer than a "-beta"/"-rc" build.
     */
    fun isNewerVersion(remoteTag: String, localVersion: String): Boolean {
        fun parts(v: String): Pair<List<Int>, Boolean> {
            val cleaned = v.trim().removePrefix("v").removePrefix("V")
            val core = cleaned.substringBefore('-').substringBefore('+')
            val nums = core.split('.').map { seg -> seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
            val isPrerelease = cleaned.contains('-') || cleaned.any { it.isLetter() && it != 'v' && it != 'V' }
            return nums to isPrerelease
        }
        val (remoteNums, remotePre) = parts(remoteTag)
        val (localNums, localPre) = parts(localVersion)
        val count = maxOf(remoteNums.size, localNums.size)
        for (i in 0 until count) {
            val r = remoteNums.getOrElse(i) { 0 }
            val l = localNums.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        if (localPre && !remotePre) return true
        return false
    }
}
