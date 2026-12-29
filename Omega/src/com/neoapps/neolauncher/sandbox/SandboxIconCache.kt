package com.neoapps.neolauncher.sandbox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.aether.virtualcore.VirtualCore
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.File
import java.io.FileOutputStream

/**
 * Permanent, host-independent icon cache for sandboxed apps.
 *
 * Icons are decoded from the APK installed inside the virtual environment
 * (BEnvironment data/app/<pkg>/base.apk) instead of the host PackageManager,
 * then persisted as a PNG under filesDir/sandbox_icons so they survive a host
 * uninstall of the original app and a launcher restart.
 */
object SandboxIconCache {
    private const val DIR = "sandbox_icons"

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR).apply { if (!exists()) mkdirs() }

    private fun cacheFile(context: Context, pkg: String): File =
        File(cacheDir(context), "${pkg.replace(Regex("[^A-Za-z0-9._-]"), "_")}.png")

    /** Load the persisted icon, decoding + caching it from the virtual APK on a miss. */
    @JvmStatic
    fun cachedIcon(context: Context, pkg: String): Drawable? {
        if (pkg.isBlank()) return null
        val file = cacheFile(context, pkg)
        if (file.exists() && file.length() > 0) {
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            if (bmp != null) return BitmapDrawable(context.resources, bmp)
        }
        return ensureCached(context, pkg)
    }

    /** Decode from the virtual APK and write the PNG. Returns the decoded drawable. */
    @JvmStatic
    fun ensureCached(context: Context, pkg: String): Drawable? {
        if (pkg.isBlank()) return null
        val apk = resolveBaseApk(context, pkg) ?: return null
        val pm = context.applicationContext.packageManager
        val info = runCatching { pm.getPackageArchiveInfo(apk.absolutePath, 0) }.getOrNull() ?: return null
        val ai = info.applicationInfo ?: return null
        // Point the archive ApplicationInfo at the virtual APK so resources/icons
        // are loaded from the sandboxed copy rather than the host installation.
        ai.sourceDir = apk.absolutePath
        ai.publicSourceDir = apk.absolutePath
        val drawable = runCatching { ai.loadIcon(pm) }.getOrNull() ?: return null
        runCatching { persist(context, pkg, drawable) }
        return drawable
    }

    /** Remove the persisted icon (used when a sandbox app is removed). */
    @JvmStatic
    fun deleteCached(context: Context, pkg: String) {
        if (pkg.isBlank()) return
        runCatching { cacheFile(context, pkg).delete() }
    }

    private fun resolveBaseApk(context: Context, pkg: String): File? {
        val candidates = ArrayList<File>()
        runCatching { File(BEnvironment.getAppDir(pkg), "base.apk") }.getOrNull()?.let { candidates.add(it) }
        runCatching { BEnvironment.getBaseApkDir(pkg) }.getOrNull()?.let { candidates.add(it) }
        runCatching {
            VirtualCore.getRecord(context, pkg)?.apkPath?.takeIf { it.isNotBlank() }?.let(::File)
        }.getOrNull()?.let { candidates.add(it) }
        return candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0 }
    }

    private fun persist(context: Context, pkg: String, drawable: Drawable) {
        val bmp: Bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.coerceIn(1, 256)
            val h = drawable.intrinsicHeight.coerceIn(1, 256)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                val canvas = Canvas(b)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
            }
        }
        FileOutputStream(cacheFile(context, pkg)).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
        }
    }
}
