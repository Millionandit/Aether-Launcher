package com.neoapps.neolauncher.compose.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.neoapps.neolauncher.preferences.NeoPrefs

@Composable
fun BoostedGamesPage() {
    val prefs = NeoPrefs.getInstance()
    val boosted by remember { mutableStateOf(prefs.boostedGamesSet.getValue()) }
    val title = if (boosted.isEmpty()) stringResource(id = R.string.aether_boosted_games)
    else stringResource(id = R.string.aether_boosted_games_selected, boosted.size)

    AppSelectionPage(
        pageTitle = title,
        selectedApps = boosted,
        pluralTitleId = R.string.aether_boosted_games_selected
    ) { selectedApps ->
        prefs.boostedGamesSet.setValue(selectedApps)
    }
}
