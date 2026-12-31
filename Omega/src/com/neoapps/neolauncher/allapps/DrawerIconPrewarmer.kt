package com.neoapps.neolauncher.allapps

import android.content.Context
import android.util.LruCache
import com.android.launcher3.LauncherAppState
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.IconCache
import com.android.launcher3.icons.cache.CacheLookupFlag
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.neoapps.neolauncher.util.prefs
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Keeps App Drawer icon bitmaps warm in memory and pre-uploads them off the main thread.
 *
 * Why:
 *  - [IconCache.getTitleAndIcon] writes into the model/IconCache memory cache and populates
 *    `info.bitmap`, so `BubbleTextView.verifyHighRes()` finds a high-res icon immediately when a
 *    recycled view binds and skips an extra async icon load.
 *  - `Bitmap.prepareToDraw()` pre-uploads the bitmap for RenderThread before first draw, avoiding
 *    upload jank while flinging the drawer at 60/90+ FPS.
 *
 * Thread-safety:
 *  - `BaseIconCache.cacheLocked` asserts `Looper.myLooper() == bgLooper`, which for `IconCache` is
 *    `MODEL_EXECUTOR.getLooper()`. All `IconCache.getTitleAndIcon` calls below therefore run on
 *    `MODEL_EXECUTOR` in small interleavable batches so model work is never starved.
 *  - Fast lookups for already-warm entries go through our bounded [LruCache] and never touch
 *    PackageManager or disk.
 */
object DrawerIconPrewarmer {
    private const val MAX_LRU_ENTRIES = 320
    private const val BATCH_SIZE = 12

    private val bitmapLruCache = object : LruCache<String, BitmapInfo>(MAX_LRU_ENTRIES) {}

    private val warmGeneration = AtomicLong(0L)

    private fun cacheKey(info: ItemInfoWithIcon, lookupFlag: CacheLookupFlag): String {
        val component = info.targetComponent?.flattenToString() ?: ""
        val pkg = info.targetPackage ?: ""
        val themeFlag = if (lookupFlag.hasThemeIcon()) "t" else "n"
        return "$themeFlag|${info.user}|$component|$pkg"
    }

    private fun isIconReady(info: ItemInfoWithIcon, lookupFlag: CacheLookupFlag): Boolean {
        val bitmap = info.bitmap ?: return false
        return !bitmap.isLowRes && !bitmap.matchingLookupFlag.isVisuallyLessThan(lookupFlag)
    }

    private fun warmOne(iconCache: IconCache, info: ItemInfoWithIcon, lookupFlag: CacheLookupFlag) {
        try {
            val key = cacheKey(info, lookupFlag)
            if (!isIconReady(info, lookupFlag)) {
                val cached = bitmapLruCache.get(key)
                if (cached != null && !cached.isLowRes &&
                    !cached.matchingLookupFlag.isVisuallyLessThan(lookupFlag)
                ) {
                    info.bitmap = cached
                } else {
                    iconCache.getTitleAndIcon(info, lookupFlag)
                }
            }
            val bitmap = info.bitmap
            if (bitmap != null) {
                if (!bitmap.isLowRes) {
                    bitmapLruCache.put(key, bitmap)
                }
                bitmap.icon.prepareToDraw()
            }
        } catch (_: Throwable) {
            // Never let a single unresolvable/uninstalled package interrupt pre-warming.
        }
    }

    private class WarmTask(
        private val iconCache: IconCache,
        private val items: List<ItemInfoWithIcon>,
        private val lookupFlag: CacheLookupFlag,
        private val generation: Long,
        private val followGeneration: Boolean,
        private val onComplete: (() -> Unit)?,
    ) {
        @Volatile
        var cancelled: Boolean = false

        private var index = 0
        private var completed = false

        fun start() {
            MODEL_EXECUTOR.execute(Runnable { runBatch() })
        }

        private fun runBatch() {
            if (cancelled || (followGeneration && generation != warmGeneration.get())) {
                finishOnce()
                return
            }
            val end = minOf(index + BATCH_SIZE, items.size)
            while (index < end) {
                if (cancelled || (followGeneration && generation != warmGeneration.get())) {
                    finishOnce()
                    return
                }
                warmOne(iconCache, items[index], lookupFlag)
                index++
            }
            if (index < items.size && !cancelled &&
                (!followGeneration || generation == warmGeneration.get())
            ) {
                // Yield between batches so model load tasks and searches can interleave.
                MODEL_EXECUTOR.execute(Runnable { runBatch() })
            } else {
                finishOnce()
            }
        }

        private fun finishOnce() {
            if (!completed) {
                completed = true
                onComplete?.invoke()
            }
        }
    }

    /**
     * Fire-and-forget pre-warm for the App Drawer. Newer calls supersede older pending batches.
     * Safe to call from the main thread (all heavy work is dispatched to MODEL_EXECUTOR).
     */
    @JvmStatic
    @JvmOverloads
    fun warmAppDrawerIcons(
        context: Context,
        apps: Array<out ItemInfoWithIcon>?,
        themed: Boolean? = null,
    ) {
        if (apps.isNullOrEmpty()) return
        val iconCache = LauncherAppState.getInstance(context).iconCache
        val useTheme = themed ?: runCatching {
            context.applicationContext.prefs.profileThemedIcons.getValue()
        }.getOrDefault(false)
        val lookupFlag = CacheLookupFlag.DEFAULT_LOOKUP_FLAG.withThemeIcon(useTheme)
        val generation = warmGeneration.incrementAndGet()
        WarmTask(
            iconCache = iconCache,
            items = apps.toList(),
            lookupFlag = lookupFlag,
            generation = generation,
            followGeneration = true,
            onComplete = null,
        ).start()
    }

    /**
     * Suspends until icons for [items] are cached and GPU-prepped. Used to warm the handful of
     * search result icons right before posting results to the UI. Not cancelled by drawer updates.
     */
    suspend fun warmItemsNow(
        context: Context,
        items: List<ItemInfoWithIcon>,
        themed: Boolean = false,
    ) {
        if (items.isEmpty()) return
        val iconCache = LauncherAppState.getInstance(context).iconCache
        val lookupFlag = CacheLookupFlag.DEFAULT_LOOKUP_FLAG.withThemeIcon(themed)
        suspendCancellableCoroutine { continuation ->
            val task = WarmTask(
                iconCache = iconCache,
                items = items,
                lookupFlag = lookupFlag,
                generation = 0L,
                followGeneration = false,
                onComplete = {
                    if (continuation.isActive) continuation.resume(Unit)
                },
            )
            continuation.invokeOnCancellation { task.cancelled = true }
            task.start()
        }
    }
}
