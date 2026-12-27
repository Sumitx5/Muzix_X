package com.sumit.muzixx.data.network.youtube

import android.util.Log
import com.sumit.muzixx.data.model.Song
import com.sumit.muzixx.data.songdata.resolveSongArt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

@Suppress("DEPRECATION")
class YouTubeAudioExtractor {
    companion object {
        private const val TAG = "YTExtractor"
        private const val CACHE_TTL_MS = 4 * 60 * 60 * 1000L
    }

    private val searchBridge = YouTubeMusicScraper()
    private val preloadedStreamCache = ConcurrentHashMap<String, PreloadedData>()
    private val inFlightRequests = ConcurrentHashMap<String, Deferred<PreloadedData?>>()
    private val preloadScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    data class PreloadedData(
        val title: String,
        val artist: String,
        val streamUrl: String,
        val artworkUrl: String,
        val durationMs: Long,
        val quality: String,
        val cachedAtMs: Long = System.currentTimeMillis()
    ) {
        fun isExpired(): Boolean = (System.currentTimeMillis() - cachedAtMs) > CACHE_TTL_MS
    }

    private fun sanitizeId(id: String): String = id.replace("yt_", "").trim()

    private fun selectAudioStream(audioStreams: List<AudioStream>?, qualityPref: String): String? {
        if (audioStreams.isNullOrEmpty()) return null

        val validStreams = audioStreams.filter { !it.url.isNullOrBlank() }
        if (validStreams.isEmpty()) return null

        val m4aStreams = validStreams.filter { it.format?.suffix.equals("m4a", ignoreCase = true) }
        val pool = m4aStreams.ifEmpty { validStreams }

        val normalizedPref = qualityPref.lowercase()

        return when {
            normalizedPref.contains("320") || normalizedPref.contains("high") -> {
                pool.maxByOrNull { it.bitrate }?.url
            }
            normalizedPref.contains("96") || normalizedPref.contains("low") -> {
                pool.filter { it.bitrate >= 32000 }.minByOrNull { it.bitrate }?.url
                    ?: pool.minByOrNull { it.bitrate }?.url
            }
            else -> {
                val targetBitrate = 128000
                pool.minByOrNull { abs(it.bitrate - targetBitrate) }?.url
            }
        }
    }

    private suspend fun fetchOrAwaitExtraction(
        sanitizedId: String,
        qualityPref: String
    ): PreloadedData? {
        val cached = preloadedStreamCache[sanitizedId]
        if (cached != null && !cached.isExpired() && cached.quality == qualityPref) {
            Log.d(TAG, "[CACHE HIT] Using cached stream for: $sanitizedId ($qualityPref)")
            return cached
        }

        val existingJob = inFlightRequests[sanitizedId]
        if (existingJob != null) {
            Log.d(TAG, "[DEDUP] Waiting on in-flight extraction for: $sanitizedId")
            return existingJob.await()
        }

        val deferred = CompletableDeferred<PreloadedData?>()
        val raced = inFlightRequests.putIfAbsent(sanitizedId, deferred)
        if (raced != null) {
            return raced.await()
        }

        return try {
            Log.w(TAG, "[CACHE MISS] Fetching live extraction for ID: $sanitizedId")
            val url = "https://www.youtube.com/watch?v=$sanitizedId"
            val info = StreamInfo.getInfo(ServiceList.YouTube, url)

            var targetStreamUrl = selectAudioStream(info.audioStreams, qualityPref)
            if (targetStreamUrl.isNullOrBlank()) {
                targetStreamUrl = info.videoStreams
                    ?.filter { !it.url.isNullOrBlank() }
                    ?.minByOrNull { it.bitrate }
                    ?.url
            }

            if (targetStreamUrl.isNullOrBlank()) {
                Log.e(TAG, "[EXTRACT FAILED] No valid stream URL for: $sanitizedId")
                deferred.complete(null)
                return null
            }

            val artworkUrl = resolveSongArt(
                rawArtUri = null,
                songId = sanitizedId,
                type = "yt"
            ) ?: ""

            val data = PreloadedData(
                title = info.name ?: "Unknown Track",
                artist = info.uploaderName ?: "Unknown Artist",
                streamUrl = targetStreamUrl,
                artworkUrl = artworkUrl,
                durationMs = info.duration * 1000L,
                quality = qualityPref
            )

            preloadedStreamCache[sanitizedId] = data
            deferred.complete(data)
            data
        } catch (e: Exception) {
            Log.e(TAG, "[EXTRACT ERROR] Failed fetch for $sanitizedId: ${e.message}")
            deferred.complete(null)
            null
        } finally {
            inFlightRequests.remove(sanitizedId)
        }
    }

    fun preloadStream(videoId: String, qualityPref: String = "160kbps") {
        val sanitizedId = sanitizeId(videoId)
        if (sanitizedId.isBlank()) return

        val cached = preloadedStreamCache[sanitizedId]
        if (cached != null && !cached.isExpired()) {
            return
        }

        preloadScope.launch {
            fetchOrAwaitExtraction(sanitizedId, qualityPref)
        }
    }

    private fun isNonMusicContent(title: String, channel: String): Boolean {
        val lowerTitle = title.lowercase()
        val lowerChannel = channel.lowercase()

        val isExplicitTrack = lowerTitle.contains("official music video") ||
                lowerTitle.contains("official audio") ||
                lowerTitle.contains("lyric video") ||
                lowerChannel.contains("- topic") ||
                lowerChannel.contains("vevo")

        if (isExplicitTrack) return false

        val nonMusicKeywords = listOf(
            "podcast", "full episode", "gameplay", "walkthrough", "vlog",
            "tutorial", "news", "reaction", "latent", "samay", "standup",
            "comedy", "interview", "talk show", "roast", "review",
            "unboxing", "compilation", "jukebox", "full album",
            "ep.", "episode", "highlights", "stream highlights"
        )

        val nonMusicChannels = listOf(
            "gaming", "news", "podcast", "vlogs", "tech", "comedy", "talks"
        )

        return nonMusicKeywords.any { lowerTitle.contains(it) } ||
                nonMusicChannels.any { lowerChannel.contains(it) }
    }

    suspend fun getSongFromVideoId(
        videoIdOrQuery: String,
        qualityPref: String = "160kbps",
        originalTitle: String? = null,
        originalArtist: String? = null
    ): Song? = withContext(Dispatchers.IO) {
        try {
            val sanitizedInput = sanitizeId(videoIdOrQuery)
            Log.d(TAG, "[PLAYER REQUEST] Fetch incoming for ID/Query: $sanitizedInput (Quality: $qualityPref)")

            val finalVideoId = if (sanitizedInput.length == 11 && !sanitizedInput.contains(" ")) {
                sanitizedInput
            } else {
                val matches = searchBridge.searchSongs(videoIdOrQuery)
                val topMatch = matches.firstOrNull()?.id?.let { sanitizeId(it) } ?: ""
                if (topMatch.isBlank()) return@withContext null
                topMatch
            }

            val data = fetchOrAwaitExtraction(finalVideoId, qualityPref) ?: return@withContext null

            return@withContext Song(
                id = "yt_$finalVideoId",
                title = if (data.title != "Unknown Track") data.title else (originalTitle ?: "YouTube Song"),
                artist = if (data.artist != "Unknown Artist") data.artist else (originalArtist ?: "YouTube Artist"),
                uri = data.streamUrl,
                artUri = data.artworkUrl,
                duration = data.durationMs,
                isStreaming = true,
                folderName = "YouTube Stream",
                type = "yt"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Extractor pipeline crash", e)
            null
        }
    }

    fun invalidate(videoId: String) {
        val sanitizedId = sanitizeId(videoId)
        if (sanitizedId.isNotBlank()) {
            preloadedStreamCache.remove(sanitizedId)
            Log.d(TAG, "[CACHE EVICT] Removed stale stream for: $sanitizedId")
        }
    }

    fun clearPreloadCache() {
        Log.d(TAG, "Flashing cache clean due to quality setting change or threshold.")
        preloadedStreamCache.clear()
    }

    fun clearPreloadCacheIfFull() {
        if (preloadedStreamCache.size > 30) {
            clearPreloadCache()
        }
    }

    suspend fun getRelatedSongsFromVideoId(videoId: String): List<Song> =
        withContext(Dispatchers.IO) {
            try {
                val sanitizedId = sanitizeId(videoId)
                val url = "https://www.youtube.com/watch?v=$sanitizedId"
                val info = StreamInfo.getInfo(ServiceList.YouTube, url)
                val relatedItems = info.relatedItems ?: return@withContext emptyList()

                return@withContext relatedItems
                    .asSequence()
                    .filter { it.url != null && it is StreamInfoItem }
                    .map { it as StreamInfoItem }
                    .filter { it.duration in 60..600 }
                    .filter { !isNonMusicContent(it.name ?: "", it.uploaderName ?: "") }
                    .map { item ->
                        val extractedId = item.url?.substringAfter("v=")?.substringBefore("&") ?: ""
                        val finalId = if (extractedId.isNotBlank()) "yt_$extractedId" else item.name ?: ""
                        val artworkUrl = if (extractedId.isNotBlank()) {
                            resolveSongArt(rawArtUri = null, songId = extractedId, type = "yt") ?: ""
                        } else {
                            ""
                        }

                        Song(
                            id = finalId,
                            title = item.name ?: "Unknown Track",
                            artist = item.uploaderName ?: "Unknown Artist",
                            uri = "",
                            artUri = artworkUrl,
                            duration = item.duration * 1000L,
                            isStreaming = true,
                            folderName = "YouTube Recommendation",
                            type = "yt"
                        )
                    }
                    .toList()
            } catch (_: Exception) {
                emptyList()
            }
        }
}