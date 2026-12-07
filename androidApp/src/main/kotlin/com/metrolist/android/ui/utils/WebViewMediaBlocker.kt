/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.utils

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import java.io.ByteArrayInputStream

private val blockedExtensions =
    setOf(
        "jpg",
        "jpeg",
        "png",
        "gif",
        "webp",
        "avif",
        "bmp",
        "svg",
        "ico",
        "mp4",
        "webm",
        "mkv",
        "mov",
        "m4v",
        "m3u8",
        "mpd",
        "ts",
        "mp3",
        "m4a",
        "ogg",
        "wav",
        "aac",
    )

/** Disables image loading and media autoplay for in-app login pages. */
fun WebSettings.blockImagesAndMedia() {
    loadsImagesAutomatically = false
    blockNetworkImage = true
    mediaPlaybackRequiresUserGesture = true
}

/**
 * Returns an empty response for image, video and audio requests so they never load,
 * including CSS backgrounds and media fetched by scripts. Returns null for everything else.
 */
fun WebResourceRequest.blockedMediaResponseOrNull(): WebResourceResponse? {
    val accept = requestHeaders["Accept"].orEmpty()
    val extension =
        url.lastPathSegment
            ?.substringAfterLast('.', "")
            ?.lowercase()
            .orEmpty()
    // A direct navigation to a media file is blocked too, so a login page cannot open a video or image as the page.
    val isMedia =
        (!isForMainFrame && (accept.startsWith("image/") || accept.startsWith("video/") || accept.startsWith("audio/"))) ||
            extension in blockedExtensions
    if (!isMedia) return null
    return WebResourceResponse("text/plain", "utf-8", 404, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
