package com.metrolist.shared.settings

/**
 * Set once at startup by the app build. The no-video edition blocks video playback and video versions of songs
 * for good, whatever the stored settings say.
 */
object VideoEdition {
    @Volatile
    var noVideo: Boolean = false
}
