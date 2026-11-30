package com.metrolist.shared.settings

import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.utils.Logger
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * Loads the approved artists from a text file in a GitHub repository, using a read-only token so the
 * repository can stay private. The file holds one YouTube channel ID per line, optionally followed by a name.
 * When a source is configured it is the only source: the list cannot be edited inside the app.
 */
object ApprovedArtistsRemote {
    private const val TAG = "ApprovedArtistsRemote"
    private const val API_ROOT = "https://api.github.com/repos"
    private const val MAX_RESPONSE_CHARACTERS = 1024 * 1024
    private const val REFRESH_INTERVAL_MS = 10L * 60L * 1_000L

    private val repoPattern = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    private val pathPattern = Regex("[A-Za-z0-9_./-]+")
    private val channelIdPattern = Regex("(?<![A-Za-z0-9_-])UC[A-Za-z0-9_-]{22}(?![A-Za-z0-9_-])")
    private val json = Json { ignoreUnknownKeys = true }

    /** Public file URL supplied by the build. When set it replaces the in-app source and needs no token. */
    var builtInUrl: String = ""

    val isConfigured: Boolean
        get() =
            builtInUrl.isNotBlank() ||
                Settings.shared.run { approvedArtistsSourceRepo.isNotBlank() && approvedArtistsSourceToken.isNotBlank() }

    fun isValidSource(
        repo: String,
        path: String,
    ): Boolean = repo.matches(repoPattern) && path.matches(pathPattern) && ".." !in path && !path.startsWith("/")

    fun saveSource(
        repo: String,
        path: String,
        token: String,
    ) {
        require(isValidSource(repo, path) && token.isNotBlank())
        Settings.shared.approvedArtistsSourceRepo = repo
        Settings.shared.approvedArtistsSourcePath = path
        Settings.shared.approvedArtistsSourceToken = token
        Settings.shared.approvedArtistsSourceUpdatedAt = 0L
    }

    fun clearSource() {
        Settings.shared.approvedArtistsSourceRepo = ""
        Settings.shared.approvedArtistsSourcePath = ""
        Settings.shared.approvedArtistsSourceToken = ""
        Settings.shared.approvedArtistsSourceUpdatedAt = 0L
    }

    /** Returns the number of artists loaded, or null when nothing was due. On failure the previous list stays in force. */
    suspend fun refresh(force: Boolean = false): Result<Int?> {
        if (!isConfigured) return Result.success(null)
        val now = Clock.System.now().toEpochMilliseconds()
        if (!force && now - Settings.shared.approvedArtistsSourceUpdatedAt < REFRESH_INTERVAL_MS) return Result.success(null)
        return try {
            val response =
                if (builtInUrl.isNotBlank()) {
                    GlobalYouTube.client.get(builtInUrl)
                } else {
                    val repo = Settings.shared.approvedArtistsSourceRepo
                    val path = Settings.shared.approvedArtistsSourcePath
                    check(isValidSource(repo, path)) { "Invalid approved artists source" }
                    GlobalYouTube.client.get("$API_ROOT/$repo/contents/$path") {
                        header(HttpHeaders.Authorization, "Bearer ${Settings.shared.approvedArtistsSourceToken}")
                        header(HttpHeaders.Accept, "application/vnd.github.raw+json")
                        header("X-GitHub-Api-Version", "2022-11-28")
                    }
                }
            check(response.status.isSuccess()) { "Approved artists request failed (${response.status.value})" }
            val body = response.bodyAsText()
            check(body.length <= MAX_RESPONSE_CHARACTERS) { "Approved artists file is too large" }
            val artists = parse(body)
            check(artists.isNotEmpty()) { "Approved artists file contains no channel IDs" }
            Settings.shared.approvedArtistsJson = json.encodeToString(artists)
            Settings.shared.approvedArtistsSourceUpdatedAt = now
            BlockedContent.contentFiltersChanged()
            Result.success(artists.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Approved artists refresh failed; keeping the previous list", e)
            Result.failure(e)
        }
    }

    internal fun parse(text: String): List<ApprovedArtist> =
        text
            .lineSequence()
            .mapNotNull { line ->
                val match = channelIdPattern.find(line) ?: return@mapNotNull null
                val name = line.substring(match.range.last + 1).trim(' ', '\t', '#', ',', '"', '\'', ':', '-')
                ApprovedArtist(id = match.value, name = name.ifBlank { match.value }, thumbnail = null)
            }.distinctBy { it.id }
            .toList()
}
