package com.metrolist.shared.viewmodels

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.settings.ApprovedArtist
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** The newest releases of a random sample of approved artists, for the home shelf of new songs. */
internal object ApprovedNewSongs {
    private const val SAMPLE_SIZE = 24
    private const val CONCURRENT_REQUESTS = 4
    private const val PER_ARTIST = 2
    private const val MAX_ITEMS = 20

    suspend fun load(): List<AlbumItem> =
        coroutineScope {
            val gate = Semaphore(CONCURRENT_REQUESTS)
            val releases =
                BlockedContent
                    .approvedArtists()
                    .shuffled()
                    .take(SAMPLE_SIZE)
                    .map { artist -> async { gate.withPermit { latestOf(artist) } } }
                    .awaitAll()
                    .flatten()
                    .distinctBy { it.id }
            val newestYear = releases.maxOfOrNull { it.year?.toIntOrNull() ?: 0 } ?: return@coroutineScope emptyList()
            BlockedContent
                .filterHomeItems(releases.filter { (it.year?.toIntOrNull() ?: 0) >= newestYear - 1 })
                .filterIsInstance<AlbumItem>()
                .sortedByDescending { it.year?.toIntOrNull() ?: 0 }
                .take(MAX_ITEMS)
        }

    private suspend fun latestOf(artist: ApprovedArtist): List<AlbumItem> =
        try {
            // Releases on an artist page carry no linked artist credit, so they take the page's artist.
            val credit = listOf(ArtistTiny(artist.id, artist.name))
            GlobalYouTubeRepository.instance
                .getArtist(artist.id)
                .sections.values
                .flatten()
                .filterIsInstance<AlbumItem>()
                .filter { it.year?.toIntOrNull() != null }
                .sortedByDescending { it.year?.toIntOrNull() }
                .take(PER_ARTIST)
                .map { it.copy(artists = credit) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
}
