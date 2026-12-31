package com.neoapps.neolauncher.compose.pages.preferences

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.neoapps.neolauncher.compose.components.ViewWithActionBar

/**
 * Dedicated settings page for reporting bugs and suggesting features.
 * Hosts the same Discord webhook card previously embedded in Sandbox Manager.
 */
@Composable
fun ReportSuggestionsPage() {
    ViewWithActionBar(
        title = stringResource(R.string.report_suggestions_title)
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            contentPadding = paddingValues,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ReportBugCard(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
