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
import com.metrolist.shared.generated.resources.video_choice_desc
import com.metrolist.shared.generated.resources.video_choice_music_only
import com.metrolist.shared.generated.resources.video_choice_title
import com.metrolist.shared.generated.resources.video_choice_with_clips
import com.metrolist.shared.settings.ApprovedAudience
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.VideoEdition
import org.jetbrains.compose.resources.stringResource

/**
 * Asks on first launch which artists to approve, then whether to show only music or also video clips. Both choices are final.
 * Neither dialog can be dismissed without choosing. The no-video edition never asks about video.
 */
@Composable
fun ApprovedAudienceDialog() {
    var chosen by remember { mutableStateOf(Settings.shared.approvedAudience) }
    var videoChoiceMade by remember { mutableStateOf(Settings.shared.videoClipsChoiceMade) }

    fun choose(audience: String) {
        if (Settings.shared.approvedAudience.isEmpty()) {
            Settings.shared.approvedAudience = audience
            BlockedContent.contentFiltersChanged()
        }
        chosen = audience
    }

    // Music only hides video versions of songs and turns off video playback; neither is exposed in settings afterwards.
    fun chooseVideo(withClips: Boolean) {
        Settings.shared.hideVideoSongs = !withClips
        Settings.shared.musicVideoPlaybackEnabled = withClips
        Settings.shared.videoClipsChoiceMade = true
        videoChoiceMade = true
    }

    if (chosen.isEmpty()) {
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
    } else if (!videoChoiceMade && !VideoEdition.noVideo) {
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(Res.string.video_choice_title)) },
            text = { Text(stringResource(Res.string.video_choice_desc)) },
            confirmButton = {
                TextButton(onClick = { chooseVideo(withClips = true) }) {
                    Text(stringResource(Res.string.video_choice_with_clips))
                }
            },
            dismissButton = {
                TextButton(onClick = { chooseVideo(withClips = false) }) {
                    Text(stringResource(Res.string.video_choice_music_only))
                }
            },
        )
    }
}
