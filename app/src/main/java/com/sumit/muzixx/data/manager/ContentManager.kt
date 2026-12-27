package com.sumit.muzixx.data.manager

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sumit.muzixx.data.model.Playlist
import com.sumit.muzixx.data.model.SaavnCloudPlaylistObject
import com.sumit.muzixx.data.model.Song
import com.sumit.muzixx.data.model.toSong
import com.sumit.muzixx.data.network.saavn.JioSaavnApiService
import com.sumit.muzixx.data.network.spotify.SpotifyImporter
import com.sumit.muzixx.data.network.youtube.YouTubeAudioExtractor
import com.sumit.muzixx.data.network.youtube.YouTubeMusicScraper
import com.sumit.muzixx.data.network.youtube.YouTubePlaylistImporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ContentManager(
    private val scope: CoroutineScope,
    private val jioSaavnApiService: JioSaavnApiService,
    private val ytScraper: YouTubeMusicScraper,
    private val ytExtractor: YouTubeAudioExtractor,
    private val autoplayManager: AutoplayManager,
    private val spotifyImporter: SpotifyImporter,
    private val youtubeImporter: YouTubePlaylistImporter,
    private val createPlaylistCallback: (String, List<Song>) -> Playlist?
) {
    // YouTube Home Sections --------------------
    val recommendedForYou = mutableStateListOf<Song>()
    val recommendedForToday = mutableStateListOf<Song>()
    val topMixes = mutableStateOf<List<Pair<String, List<Song>>>>(emptyList())
    val newReleasesForYou = mutableStateListOf<Song>()
    val basedOnRecentListening = mutableStateListOf<Song>()
    val partySongs = mutableStateListOf<Song>()

    // Cloud Playlists
    val currentCloudPlaylistSongs = mutableStateListOf<Song>()
    var currentCloudPlaylistName by mutableStateOf<String?>(null)

    // Loading States --------------------
    var isRecommendedForYouLoading by mutableStateOf(false)
        private set
    var isRecommendedForTodayLoading by mutableStateOf(false)
        private set
    var isTopMixesLoading by mutableStateOf(false)
        private set
    var isNewReleasesLoading by mutableStateOf(false)
        private set
    var isBasedOnRecentLoading by mutableStateOf(false)
        private set
    var isPartyLoading by mutableStateOf(false)
        private set
    var isCloudPlaylistLoading by mutableStateOf(false)
        private set

    private var hasLoadedStaticFeeds = false
    private var hasLoadedPersonalizedFeeds = false

    // General YouTube Feeds --------------------
    fun loadYouTubeGeneralFeeds() {
        if (hasLoadedStaticFeeds && recommendedForToday.isNotEmpty()) return

        scope.launch {
            isRecommendedForTodayLoading = true
            isNewReleasesLoading = true
            isPartyLoading = true

            try {
                val (today, newRel, party) = withContext(Dispatchers.IO) {
                    val todayDef = async {
                        runCatching { ytScraper.searchSongs("Trending Today Official Music") }.getOrDefault(emptyList())
                    }
                    val newRelDef = async {
                        runCatching { ytScraper.searchSongs("New Music Releases Official Audio") }.getOrDefault(emptyList())
                    }
                    val partyDef = async {
                        runCatching { ytScraper.searchSongs("Party Dance Hits Playlist Songs") }.getOrDefault(emptyList())
                    }
                    Triple(
                        todayDef.await().take(10),
                        newRelDef.await().take(10),
                        partyDef.await().take(10)
                    )
                }

                if (today.isNotEmpty()) {
                    recommendedForToday.clear()
                    recommendedForToday.addAll(today)
                }
                if (newRel.isNotEmpty()) {
                    newReleasesForYou.clear()
                    newReleasesForYou.addAll(newRel)
                }
                if (party.isNotEmpty()) {
                    partySongs.clear()
                    partySongs.addAll(party)
                }

                hasLoadedStaticFeeds = true
                today.firstOrNull()?.let { preloadYouTube(it) }
            } catch (e: Exception) {
                Log.e("ContentManager", "Failed loading YouTube general feeds", e)
            } finally {
                isRecommendedForTodayLoading = false
                isNewReleasesLoading = false
                isPartyLoading = false
            }
        }
    }

    // Personalized YouTube Feeds --------------------
    fun loadYouTubePersonalizedFeeds(
        history: List<Song>,
        topArtists: List<String> = emptyList()
    ) {
        if (hasLoadedPersonalizedFeeds && recommendedForYou.isNotEmpty()) return
        val seedTrack = history.firstOrNull { it.id.isNotBlank() } ?: return
        val historyIds = history.map { it.id }.toSet()

        val artistsToQuery = topArtists
            .ifEmpty {
                history.map { it.artist.trim() }
                    .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
                    .distinct()
            }
            .take(3)

        scope.launch {
            isRecommendedForYouLoading = true
            isBasedOnRecentLoading = true
            isTopMixesLoading = true

            try {
                val (forYou, recentRecs, mixes) = withContext(Dispatchers.IO) {
                    val forYouDef = async {
                        runCatching {
                            autoplayManager.fetchYouTubeAutoplayQueue(seedTrack)
                                .filter { it.id !in historyIds && it.id.isNotBlank() }
                                .take(8)
                        }.getOrDefault(emptyList())
                    }

                    val recentDef = async {
                        val query = "${seedTrack.title} ${seedTrack.artist} similar songs"
                        runCatching {
                            ytScraper.searchSongs(query)
                                .filter { it.id !in historyIds && it.id.isNotBlank() }
                                .take(10)
                        }.getOrDefault(emptyList())
                    }

                    val mixesDef = async {
                        artistsToQuery.map { artist ->
                            async {
                                val tracks = runCatching {
                                    ytScraper.searchSongs("Best of $artist songs")
                                }.getOrDefault(emptyList()).take(10)
                                if (tracks.isNotEmpty()) "$artist Mix" to tracks else null
                            }
                        }.awaitAll().filterNotNull()
                    }

                    Triple(forYouDef.await(), recentDef.await(), mixesDef.await())
                }

                if (forYou.isNotEmpty()) {
                    recommendedForYou.clear()
                    recommendedForYou.addAll(forYou)
                    forYou.firstOrNull()?.let { preloadYouTube(it) }
                }

                if (recentRecs.isNotEmpty()) {
                    basedOnRecentListening.clear()
                    basedOnRecentListening.addAll(recentRecs)
                }

                if (mixes.isNotEmpty()) {
                    topMixes.value = mixes
                }

                hasLoadedPersonalizedFeeds = true
            } catch (e: Exception) {
                Log.e("ContentManager", "Failed loading personalized YouTube feeds", e)
            } finally {
                isRecommendedForYouLoading = false
                isBasedOnRecentLoading = false
                isTopMixesLoading = false
            }
        }
    }

    private fun preloadYouTube(song: Song) {
        val cleanYtId = song.id.removePrefix("yt_")
        if (cleanYtId.isNotBlank()) {
            ytExtractor.preloadStream(cleanYtId)
        }
    }

    // Cloud Playlists--------------------
    suspend fun searchJioSaavnPlaylists(query: String): List<SaavnCloudPlaylistObject> {
        if (query.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val response = jioSaavnApiService.searchPlaylists(query)
                if (response.success) response.data?.results ?: emptyList() else emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun loadCloudPlaylistDetails(playlistId: String, playlistName: String) {
        if (playlistId.isBlank()) return
        scope.launch {
            isCloudPlaylistLoading = true
            currentCloudPlaylistSongs.clear()
            currentCloudPlaylistName = playlistName
            try {
                val response = withContext(Dispatchers.IO) { jioSaavnApiService.getPlaylistDetails(playlistId) }
                if (response.success) {
                    val tracks = response.data?.songs?.map { it.toSong("Cloud Playlist: $playlistName") } ?: emptyList()
                    currentCloudPlaylistSongs.addAll(tracks)
                }
            } finally {
                isCloudPlaylistLoading = false
            }
        }
    }

    fun closeCloudPlaylistDetails() {
        currentCloudPlaylistName = null
        currentCloudPlaylistSongs.clear()
    }

    // Playlist Importers--------------------
    fun importSpotifyPlaylist(
        url: String,
        onSuccess: (playlistName: String, count: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (url.isBlank()) {
            onError("Please enter a valid Spotify playlist URL")
            return
        }

        scope.launch {
            try {
                val importResult = spotifyImporter.fetchPlaylistTracks(url)
                val spotifyTracks = importResult.tracks

                if (spotifyTracks.isEmpty()) {
                    onError("Failed to parse Spotify playlist. Ensure the link is public.")
                    return@launch
                }

                val resolvedSongs = withContext(Dispatchers.IO) {
                    spotifyTracks.map { spotifyTrack ->
                        async {
                            try {
                                val query = "${spotifyTrack.title} ${spotifyTrack.artist}"
                                val results = ytScraper.searchSongs(query)
                                results.firstOrNull()
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }.awaitAll().filterNotNull()
                }

                if (resolvedSongs.isNotEmpty()) {
                    val playlistName = importResult.playlistName
                    createPlaylistCallback(playlistName, resolvedSongs)
                    onSuccess(playlistName, resolvedSongs.size)
                } else {
                    onError("Could not resolve playable audio streams for tracks in this playlist.")
                }
            } catch (e: Exception) {
                onError("Import failed: ${e.localizedMessage ?: "Unknown error"}")
            }
        }
    }

    fun importYouTubePlaylist(
        url: String,
        onSuccess: (playlistName: String, count: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (url.isBlank()) {
            onError("Please enter a valid YouTube or YouTube Music playlist URL")
            return
        }

        scope.launch {
            try {
                val result = youtubeImporter.fetchPlaylistTracks(url)
                val songs = result.songs

                if (songs.isEmpty()) {
                    onError("Failed to parse YouTube playlist. Ensure the playlist is public and contains videos.")
                    return@launch
                }

                val playlistName = result.playlistName
                createPlaylistCallback(playlistName, songs)
                onSuccess(playlistName, songs.size)
            } catch (e: Exception) {
                onError("Import failed: ${e.localizedMessage ?: "Unknown error"}")
            }
        }
    }
}