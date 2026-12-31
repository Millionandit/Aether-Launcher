package com.neoapps.neolauncher.allapps.search

import android.content.Context
import android.util.Log
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem
import com.android.launcher3.allapps.search.DefaultAppSearchAlgorithm
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.search.SearchCallback
import com.android.launcher3.search.StringMatcherUtility
import com.neoapps.neolauncher.allapps.DrawerIconPrewarmer
import com.neoapps.neolauncher.launcher
import com.neoapps.neolauncher.preferences.NeoPrefs
import com.neoapps.neolauncher.search.SearchProviderController
import com.neoapps.neolauncher.util.prefs
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.xdrop.fuzzywuzzy.FuzzySearch
import me.xdrop.fuzzywuzzy.algorithms.WeightedRatio

/**
 * Fast, non-blocking App Drawer search.
 *
 * - Debounces keystrokes (~50 ms) on [Dispatchers.Default] and cancels superseded queries so only
 *   the latest query ever filters or updates the UI.
 * - Never mutates `AllAppsList.data` or `NeoLauncher.allApps` (the previous implementation cleared
 *   and refilled the live model list in-place on the model thread).
 * - Posts a single result callback per query to `mResultHandler`, guarded by a monotonic query id.
 * - Pre-warms result icon bitmaps off the main thread with a short budget so search rows render with
 *   crisp icons immediately without stalling the UI.
 */
class NeoAppSearchAlgorithm(val context: Context, addNoResultsMessage: Boolean) :
    DefaultAppSearchAlgorithm(context, addNoResultsMessage) {

    private val prefs = context.prefs
    private val searchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val latestQueryId = AtomicLong(0L)

    @Volatile
    private var activeSearchJob: Job? = null

    override fun cancel(interruptActiveRequests: Boolean) {
        super.cancel(interruptActiveRequests)
        activeSearchJob?.cancel()
        activeSearchJob = null
        if (interruptActiveRequests) {
            latestQueryId.incrementAndGet()
            mResultHandler.removeCallbacksAndMessages(null)
        }
    }

    override fun destroy() {
        latestQueryId.incrementAndGet()
        activeSearchJob?.cancel()
        activeSearchJob = null
        searchScope.cancel()
        super.destroy()
    }

    override fun doSearch(query: String, callback: SearchCallback<AdapterItem>?) {
        if (callback == null) return
        val cleanQuery = query.trim()
        val queryId = latestQueryId.incrementAndGet()
        activeSearchJob?.cancel()

        if (cleanQuery.isEmpty()) {
            mResultHandler.post {
                if (queryId == latestQueryId.get()) {
                    callback.onSearchResult(query, arrayListOf())
                }
            }
            return
        }

        Log.d(TAG, "doSearch: $query")
        activeSearchJob = searchScope.launch {
            delay(DEBOUNCE_MS)
            if (queryId != latestQueryId.get()) return@launch

            val includeHidden = runCatching { prefs.searchHiddenApps.getValue() }
                .getOrDefault(false)
            val fuzzyEnabled = runCatching { prefs.searchFuzzy.getValue() }
                .getOrDefault(false)

            val sourceApps = snapshotApps(includeHidden)
            val result = runCatching {
                getSearchResult(sourceApps, cleanQuery, fuzzyEnabled)
            }.getOrElse {
                getTitleMatchResultSafe(sourceApps, cleanQuery)
            }

            if (queryId != latestQueryId.get()) return@launch

            if (mAddNoResultsMessage && result.isEmpty()) {
                result.add(DefaultAppSearchAlgorithm.getEmptyMessageAdapterItem(cleanQuery))
            }

            // Pre-warm high-res (non-themed: matches BubbleTextView search result flags) icons off
            // main thread, bounded by a tight timeout so results never wait on cold DB lookups.
            val resultApps = result.mapNotNull { item ->
                item.itemInfo?.takeIf { it.targetComponent != null }
            }
            if (resultApps.isNotEmpty()) {
                withTimeoutOrNull(ICON_WARM_BUDGET_MS) {
                    DrawerIconPrewarmer.warmItemsNow(context, resultApps, themed = false)
                }
            }

            if (queryId != latestQueryId.get()) return@launch
            val finalResult = ArrayList(result)
            mResultHandler.post {
                if (queryId == latestQueryId.get()) {
                    callback.onSearchResult(query, finalResult)
                }
            }

            // Optional web suggestions fetched on IO with a bounded timeout; never blocks apps.
            if (runCatching { callback.showWebResults() }.getOrDefault(false)) {
                val suggestions = withContext(Dispatchers.IO) {
                    runCatching {
                        withTimeout(SUGGESTIONS_TIMEOUT_MS) { getSuggestions(cleanQuery) }
                    }.getOrDefault(arrayListOf())
                }
                if (queryId == latestQueryId.get()) {
                    mResultHandler.post {
                        if (queryId == latestQueryId.get()) {
                            callback.onSearchResult(query, finalResult, suggestions)
                        }
                    }
                }
            }
        }
    }

    /**
     * Takes an immutable-style snapshot of app references without ever mutating the model's list.
     */
    private fun snapshotApps(includeHidden: Boolean): List<AppInfo> {
        if (includeHidden) {
            val extraApps = runCatching {
                synchronized(context.launcher.allApps) {
                    ArrayList(context.launcher.allApps)
                }
            }.getOrNull()
            if (!extraApps.isNullOrEmpty()) return extraApps
        }
        val storeApps = runCatching {
            context.launcher.appsView?.appsStore?.apps?.toList()
        }.getOrNull()
        if (storeApps != null) return storeApps

        return runCatching {
            synchronized(context.launcher.allApps) {
                ArrayList(context.launcher.allApps)
            }
        }.getOrDefault(emptyList())
    }

    private fun getSearchResult(
        apps: List<AppInfo>,
        query: String,
        fuzzyEnabled: Boolean,
    ): ArrayList<AdapterItem> {
        return if (fuzzyEnabled) {
            getFuzzySearchResult(apps, query)
        } else {
            getTitleMatchResultSafe(apps, query)
        }
    }

    private fun getFuzzySearchResult(
        apps: List<AppInfo>,
        query: String,
    ): ArrayList<AdapterItem> {
        val result = ArrayList<AdapterItem>()
        val queryLower = query.lowercase(Locale.getDefault())
        val matcher = FuzzySearch.extractSorted(
            queryLower,
            apps,
            { it.title?.toString() ?: "" },
            WeightedRatio(),
            65,
        )
        val total = minOf(matcher.size, MAX_RESULTS_COUNT)
        for (i in 0 until total) {
            val info = matcher[i].referent ?: continue
            result.add(AdapterItem.asApp(info))
        }
        return result
    }

    private fun getTitleMatchResultSafe(
        apps: List<AppInfo>,
        query: String,
    ): ArrayList<AdapterItem> {
        val queryTextLower = query.lowercase(Locale.getDefault())
        val result = ArrayList<AdapterItem>()
        val matcher = StringMatcherUtility.StringMatcher.getInstance()

        var i = 0
        val total = apps.size
        while (i < total && result.size < MAX_RESULTS_COUNT) {
            val info = apps[i]
            val title = info.title?.toString().orEmpty()
            if (title.isNotEmpty() && StringMatcherUtility.matches(queryTextLower, title, matcher)) {
                result.add(AdapterItem.asApp(info))
            }
            i++
        }
        return result
    }

    private fun getSuggestions(query: String): ArrayList<String> {
        if (!NeoPrefs.getInstance().searchGlobal.getValue()) {
            return arrayListOf()
        }
        val provider = SearchProviderController.getInstance(context).activeSearchProvider
        return if (!provider.suggestionUrl.isNullOrEmpty()) {
            provider.getSuggestions(query)
        } else {
            arrayListOf()
        }
    }

    companion object {
        private const val TAG = "NeoAppSearchAlgorithm"
        private const val DEBOUNCE_MS = 50L
        private const val ICON_WARM_BUDGET_MS = 120L
        private const val SUGGESTIONS_TIMEOUT_MS = 3500L
    }
}
