package com.metrolist.shared.viewmodels

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.historyArtistStatistics
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.settings.ApprovedArtist
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Clock

/**
 * The newest releases of approved artists, for the home shelf of new songs. Followed and most-played
 * artists come first; any remaining slots are filled with a random sample of the approved list.
 */
internal object ApprovedNewSongs {
    private const val SAMPLE_SIZE = 24
    private const val CONCURRENT_REQUESTS = 4
    private const val PER_ARTIST = 2
    private const val MAX_ITEMS = 20

    suspend fun load(database: MusicDatabase): List<AlbumItem> =
        coroutineScope {
            val gate = Semaphore(CONCURRENT_REQUESTS)
            val releases =
                sampleArtists(database)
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

    private suspend fun sampleArtists(database: MusicDatabase): List<ApprovedArtist> {
        val approved = BlockedContent.approvedArtists()
        val approvedById = approved.associateBy { it.id }
        val followed =
            try {
                database
                    .dao()
                    .artistsByNameAsc(includeBookmarked = true)
                    .first()
                    .filter { it.artist.bookmarkedAt != null }
                    .mapNotNull { approvedById[it.artist.id] }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val listenedTo =
            try {
                database
                    .historyArtistStatistics(0L, Clock.System.now().toEpochMilliseconds(), catalogArtistIds = true)
                    .sortedByDescending { it.playCount }
                    .mapNotNull { stat -> stat.id?.let(approvedById::get) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val personal = (followed.shuffled() + listenedTo).distinctBy { it.id }.take(SAMPLE_SIZE)
        val personalIds = personal.mapTo(HashSet()) { it.id }
        return personal + approved.filterNot { it.id in personalIds }.shuffled().take(SAMPLE_SIZE - personal.size)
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
