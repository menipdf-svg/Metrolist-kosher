package com.metrolist.android.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.playlistimport.AmazonMusicPlaylistImporter
import io.ktor.http.Url

internal fun isTrustedLoginUrl(
    value: String,
    loginUrl: String,
): Boolean {
    val url = runCatching { Url(value) }.getOrNull() ?: return false
    if (url.protocol.name != "https" || url.port != 443 || url.user != null || url.password != null) return false
    val provider = runCatching { Url(loginUrl).host.lowercase() }.getOrNull() ?: return false
    val host = url.host.lowercase()
    val providerRoots = listOf("youtube.com", "spotify.com", "deezer.com", "tidal.com", "apple.com")
    val root =
        providerRoots.firstOrNull { provider == it || provider.endsWith(".$it") }
            ?: AmazonMusicPlaylistImporter.marketplaceHosts.firstOrNull { it == provider }?.removePrefix("music.")
            ?: return false
    // YouTube sign-in only needs the Google account pages and the final music.youtube.com page, so no other
    // Google or YouTube page can be opened from inside the login window.
    if (root == "youtube.com") return host in YOUTUBE_LOGIN_HOSTS || REGIONAL_GOOGLE_ACCOUNTS.matches(host)
    if (host == root || host.endsWith(".$root")) return true
    return when (root) {
        "spotify.com", "deezer.com", "tidal.com" -> {
            host in setOf("accounts.google.com", "appleid.apple.com", "account.apple.com", "www.facebook.com", "m.facebook.com")
        }

        else -> {
            false
        }
    }
}

internal fun openExternalLoginUrl(
    context: Context,
    url: String,
) {
    if (runCatching { Url(url).protocol.name }.getOrNull() != "https") return
    context.startActivitySafely(Intent(Intent.ACTION_VIEW, url.toUri()))
}

// Account pages, consent interstitials, the cookie hand-off host and the page the sign-in ends on.
private val YOUTUBE_LOGIN_HOSTS =
    setOf(
        "accounts.google.com",
        "gds.google.com",
        "consent.google.com",
        "accounts.youtube.com",
        "consent.youtube.com",
        "music.youtube.com",
    )

// Regional account hosts such as accounts.google.co.uk.
private val REGIONAL_GOOGLE_ACCOUNTS = Regex("""accounts\.google\.(com?\.)?[a-z]{2}""")
