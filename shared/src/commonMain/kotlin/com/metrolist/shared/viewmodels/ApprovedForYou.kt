package com.metrolist.shared.viewmodels

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.getCurrentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Songs similar to what the user plays most, taken from YouTube's radio and limited to approved artists. */
internal object ApprovedForYou {
    private const val HISTORY_DAYS = 90L
    private const val TOP_SONGS = 12
    private const val SEED_SONGS = 6
    private const val CONCURRENT_REQUESTS = 3
    private const val MAX_ITEMS = 20

    suspend fun load(database: MusicDatabase): List<SongItem> =
        coroutineScope {
            val top =
                try {
                    database
                        .dao()
                        .mostPlayedSongs(fromTimeStamp = getCurrentTimeMillis() - 86_400_000L * HISTORY_DAYS, limit = TOP_SONGS)
                        .first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            if (top.isEmpty()) return@coroutineScope emptyList()
            val known = top.mapTo(HashSet()) { it.id }
            val gate = Semaphore(CONCURRENT_REQUESTS)
            val suggestions =
                top
                    .shuffled()
                    .take(SEED_SONGS)
                    .map { seed -> async { gate.withPermit { similarTo(seed.id) } } }
                    .awaitAll()
                    .flatten()
                    .filter { it.id !in known }
                    .distinctBy { it.id }
            BlockedContent
                .filterHomeItems(suggestions)
                .filterIsInstance<SongItem>()
                .shuffled()
                .take(MAX_ITEMS)
        }

    private suspend fun similarTo(videoId: String): List<SongItem> =
        try {
            GlobalYouTubeRepository.instance.startRadio(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
}
