package com.metrolist.shared.settings

import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Rebuilds the approved artists file with the artist IDs that YouTube Music itself uses. The filter compares those IDs,
 * and a channel ID copied from the regular YouTube site can differ from them.
 */
object ApprovedArtistIdResolver {
    private const val REQUEST_GAP_MS = 250L

    class Result(
        val text: String,
        val resolved: Int,
        val total: Int,
    )

    suspend fun resolve(
        artists: List<ApprovedArtist>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Result {
        val lines = mutableListOf<String>()
        var resolved = 0
        artists.forEachIndexed { index, artist ->
            val found = findArtistId(artist.name)
            if (found != null) {
                resolved++
                lines += "$found ${artist.name}"
            } else {
                lines += "# unverified"
                lines += "${artist.id} ${artist.name}"
            }
            onProgress(index + 1, artists.size)
            delay(REQUEST_GAP_MS)
        }
        return Result(lines.joinToString("\n"), resolved, artists.size)
    }

    private suspend fun findArtistId(name: String): String? {
        if (name.isBlank()) return null
        return try {
            GlobalYouTubeRepository.instance
                .searchFiltered(name, SearchFilter.ARTIST)
                .items
                .filterIsInstance<ArtistItem>()
                .firstOrNull { it.title.trim().equals(name.trim(), ignoreCase = true) }
                ?.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
