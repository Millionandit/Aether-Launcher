package com.neoapps.neolauncher.sandbox

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Minimal, dependency-free client for F-Droid's public catalog and repository APIs.
 *
 * Search: https://search.f-droid.org/api/search_apps?q=<query>
 *   -> {"apps":[{"name":..., "summary":..., "icon":..., "url":"https://f-droid.org/en/packages/<pkg>"}]}
 * Package metadata: https://f-droid.org/api/v1/packages/<packageName>
 *   -> {"packageName":..., "suggestedVersionCode":..., "packages":[{"versionName":..., "versionCode":...}]}
 * APK download: https://f-droid.org/repo/<packageName>_<versionCode>.apk
 *   (or explicit apkName when supplied by the API).
 *
 * All functions here are blocking and must be called from Dispatchers.IO.
 */
object FdroidSearch {
    data class FdroidApp(
        val name: String,
        val summary: String,
        val packageName: String,
        val iconUrl: String = "",
    )

    data class LatestApk(
        val packageName: String,
        val apkUrl: String,
        val fileName: String,
        val versionName: String,
        val versionCode: Long,
    )

    private val packageNameRegex = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
    private const val USER_AGENT = "AetherLauncher-FdroidClient/1.0"

    fun searchApps(query: String, maxResults: Int = 10): List<FdroidApp> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encodedQuery = URLEncoder.encode(trimmed, "UTF-8")
        val body = getText("https://search.f-droid.org/api/search_apps?q=$encodedQuery")
        return parseSearchResponse(body, maxResults)
    }

    internal fun parseSearchResponse(body: String, maxResults: Int): List<FdroidApp> {
        val clean = body.trim()
        if (clean.isEmpty()) return emptyList()
        val array: JSONArray = when {
            clean.startsWith("[") -> JSONArray(clean)
            else -> {
                val root = JSONObject(clean)
                root.optJSONArray("apps")
                    ?: root.optJSONArray("results")
                    ?: root.optJSONArray("data")
                    ?: JSONArray()
            }
        }

        val result = ArrayList<FdroidApp>()
        val seenPackages = HashSet<String>()
        for (i in 0 until array.length()) {
            if (result.size >= maxResults) break
            val obj = array.optJSONObject(i) ?: continue
            val packageName = extractPackageName(obj)
            if (packageName.isBlank() || !seenPackages.add(packageName)) continue

            val name = firstNonBlank(
                obj.optString("name"),
                obj.optString("localizedName"),
                obj.optString("title"),
                packageName,
            )
            val summary = firstNonBlank(
                obj.optString("summary"),
                obj.optString("description"),
            )
            val iconUrl = obj.optString("icon").orEmpty()
            result.add(
                FdroidApp(
                    name = name,
                    summary = summary,
                    packageName = packageName,
                    iconUrl = iconUrl,
                )
            )
        }
        return result
    }

    private fun firstNonBlank(vararg values: String?): String {
        for (value in values) {
            if (!value.isNullOrBlank()) return value.trim()
        }
        return ""
    }

    private fun extractPackageName(obj: JSONObject): String {
        val direct = firstNonBlank(obj.optString("packageName"), obj.optString("package_name"))
        if (direct.matches(packageNameRegex)) return direct

        val pageUrl = obj.optString("url").orEmpty()
        val fromPageUrl = Regex("/packages/([^/?#\\s]+)").find(pageUrl)
            ?.groupValues?.getOrNull(1).orEmpty()
        if (fromPageUrl.matches(packageNameRegex)) return fromPageUrl

        val iconUrl = obj.optString("icon").orEmpty()
        val fromIconFolder = Regex("/icons/([^/?#]+)\\.\\d+\\.png").find(iconUrl)
            ?.groupValues?.getOrNull(1).orEmpty()
        if (fromIconFolder.matches(packageNameRegex)) return fromIconFolder

        val fromRepoPath = Regex("/repo/([^/?#]+)/[^/?#]+/").find(iconUrl)
            ?.groupValues?.getOrNull(1).orEmpty()
        if (fromRepoPath.matches(packageNameRegex)) return fromRepoPath

        return ""
    }

    fun getLatestApk(packageName: String): LatestApk {
        val cleanPkg = packageName.trim()
        if (!cleanPkg.matches(packageNameRegex)) {
            throw IOException("Invalid package name")
        }
        val body = getText("https://f-droid.org/api/v1/packages/$cleanPkg")
        return parseLatestApk(cleanPkg, body)
    }

    internal fun parseLatestApk(packageName: String, body: String): LatestApk {
        val root = JSONObject(body)
        val packages = root.optJSONArray("packages")
            ?: throw IOException("No APK packages listed for $packageName")
        if (packages.length() == 0) {
            throw IOException("No APK packages listed for $packageName")
        }

        val suggestedVersionCode = if (root.has("suggestedVersionCode")) {
            root.optLong("suggestedVersionCode", -1L)
        } else {
            -1L
        }

        var chosen: JSONObject? = null
        if (suggestedVersionCode > 0L) {
            for (i in 0 until packages.length()) {
                val item = packages.optJSONObject(i) ?: continue
                if (item.optLong("versionCode", -1L) == suggestedVersionCode) {
                    chosen = item
                    break
                }
            }
        }

        if (chosen == null) {
            var bestVersion = -1L
            for (i in 0 until packages.length()) {
                val item = packages.optJSONObject(i) ?: continue
                val vc = item.optLong("versionCode", -1L)
                if (vc > bestVersion) {
                    bestVersion = vc
                    chosen = item
                }
            }
        }

        val selected = chosen ?: throw IOException("No downloadable APK version found for $packageName")
        val versionCode = selected.optLong("versionCode", -1L)
        if (versionCode <= 0L) {
            throw IOException("No APK version code found for $packageName")
        }
        val versionName = selected.optString("versionName", "").orEmpty()
        val rawApkName = selected.optString("apkName", "").orEmpty()
        val fileName = when {
            rawApkName.isBlank() -> "${packageName}_${versionCode}.apk"
            rawApkName.startsWith("http://") || rawApkName.startsWith("https://") ->
                rawApkName.substringAfterLast('/')
            else -> rawApkName.substringAfterLast('/')
        }
        val apkUrl = if (rawApkName.startsWith("http://") || rawApkName.startsWith("https://")) {
            rawApkName
        } else {
            "https://f-droid.org/repo/" + fileName
        }

        return LatestApk(
            packageName = packageName,
            apkUrl = apkUrl,
            fileName = fileName,
            versionName = versionName,
            versionCode = versionCode,
        )
    }

    /**
     * Streams the APK from [downloadUrl] into the SAF document [destUri] with live progress callbacks.
     * Deletes the partial document on failure so the user never keeps a half-written APK.
     */
    fun downloadApk(
        context: Context,
        downloadUrl: String,
        destUri: Uri,
        onProgress: (percent: Int?, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        val connection = openWithRedirects(downloadUrl)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code while downloading APK")
            }
            val totalBytes = connection.contentLengthLong
            onProgress(null, 0L, totalBytes)

            val rawOut = runCatching { context.contentResolver.openOutputStream(destUri, "wt") }
                .getOrNull()
                ?: context.contentResolver.openOutputStream(destUri, "w")
                ?: throw IOException("Could not open destination file for saving")
            var totalRead = 0L
            var lastCallbackMs = 0L

            try {
                val input = BufferedInputStream(connection.inputStream)
                val output = BufferedOutputStream(rawOut)
                output.use { out ->
                    input.use { inputStream ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = inputStream.read(buffer)
                            if (count == -1) break
                            out.write(buffer, 0, count)
                            totalRead += count
                            val now = System.currentTimeMillis()
                            val percent = if (totalBytes > 0L) {
                                ((totalRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                null
                            }
                            val dueByTime = now - lastCallbackMs >= 200L
                            val done = totalBytes in 1..totalRead
                            if (dueByTime || done) {
                                lastCallbackMs = now
                                onProgress(percent, totalRead, totalBytes)
                            }
                        }
                        out.flush()
                    }
                }
            } catch (t: Throwable) {
                runCatching { rawOut.close() }
                throw t
            }

            onProgress(if (totalBytes > 0L) 100 else null, totalRead, totalBytes)
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, destUri) }
            throw t
        } finally {
            connection.disconnect()
        }
    }

    private fun getText(urlString: String): String {
        val connection = openWithRedirects(urlString, acceptJson = true)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code from F-Droid")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun openWithRedirects(urlString: String, acceptJson: Boolean = false): HttpURLConnection {
        var currentUrl = urlString
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = if (acceptJson) 15_000 else 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                if (acceptJson) setRequestProperty("Accept", "application/json")
            }
            val code = try {
                conn.responseCode
            } catch (e: IOException) {
                conn.disconnect()
                throw e
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect without Location header")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects")
    }

    fun buildMirrorSearchUrls(query: String): Pair<String, String> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val apkmirror = "https://www.apkmirror.com/?s=" + encoded
        val apkpure = "https://apkpure.com/search?q=" + encoded
        return apkmirror to apkpure
    }
}
