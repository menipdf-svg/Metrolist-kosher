package com.metrolist.shared.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.approved_audience_both
import com.metrolist.shared.generated.resources.approved_audience_desc
import com.metrolist.shared.generated.resources.approved_audience_haredi
import com.metrolist.shared.generated.resources.approved_audience_title
import com.metrolist.shared.settings.ApprovedAudience
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.stringResource

/** Asks once, on first launch, which artists to approve. The choice is final and cannot be dismissed. */
@Composable
fun ApprovedAudienceDialog() {
    var chosen by remember { mutableStateOf(Settings.shared.approvedAudience) }
    if (chosen.isNotEmpty()) return

    fun choose(audience: String) {
        if (Settings.shared.approvedAudience.isEmpty()) {
            Settings.shared.approvedAudience = audience
            BlockedContent.contentFiltersChanged()
        }
        chosen = audience
    }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(Res.string.approved_audience_title)) },
        text = { Text(stringResource(Res.string.approved_audience_desc)) },
        confirmButton = {
            TextButton(onClick = { choose(ApprovedAudience.BOTH) }) {
                Text(stringResource(Res.string.approved_audience_both))
            }
        },
        dismissButton = {
            TextButton(onClick = { choose(ApprovedAudience.HAREDI) }) {
                Text(stringResource(Res.string.approved_audience_haredi))
            }
        },
    )
}
