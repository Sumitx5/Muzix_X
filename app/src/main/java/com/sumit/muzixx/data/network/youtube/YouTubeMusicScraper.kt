package com.sumit.muzixx.data.network.youtube

import android.util.Log
import com.sumit.muzixx.data.model.Song
import com.sumit.muzixx.data.songdata.resolveSongArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class YouTubeMusicScraper {
    private val videoIdRegex = "(?:v=|/v/|embed/|youtu\\.be/|/shorts/)([^\"&?/\\s]{11})".toRegex()

    private val titleCleanerRegex = Regex(
        "(?i)\\(official video\\)|\\[official video]|\\(official audio\\)|\\[official audio]|\\(lyric video\\)|\\(audio\\)"
    )

    private val nonMusicKeywords = listOf(
        "podcast", "full episode", "gameplay", "walkthrough", "vlog",
        "tutorial", "news", "reaction", "standup", "interview",
        "talk show", "review", "unboxing", "compilation", "highlights"
    )

    suspend fun searchSongs(
        query: String,
        maxResults: Int = 40
    ): List<Song> = withContext(Dispatchers.IO) {
        try {
            val trimmedQuery = query.trim()
            if (trimmedQuery.isBlank()) return@withContext emptyList()

            val results = mutableListOf<Song>()
            val seenIds = mutableSetOf<String>()

            val extractor: SearchExtractor = ServiceList.YouTube.getSearchExtractor(trimmedQuery)
            extractor.fetchPage()

            var currentPage: ListExtractor.InfoItemsPage<*>? = extractor.initialPage
            var pagesFetched = 0
            val maxPages = 4 // Safety cap so it don't loop forever

            while (currentPage != null && results.size < maxResults && pagesFetched < maxPages) {
                for (item in currentPage.items) {
                    if (results.size >= maxResults) break
                    if (item !is StreamInfoItem) continue

                    val videoUrl = item.url ?: continue
                    if (videoUrl.contains("/shorts/", ignoreCase = true)) continue

                    val durationSeconds = item.duration
                    // Skip very short clips/shorts and unknown/live streams
                    if (durationSeconds in 1..29) continue

                    val matchResult = videoIdRegex.find(videoUrl)
                    val videoId = matchResult?.groupValues?.get(1) ?: continue
                    if (!seenIds.add(videoId)) continue

                    val title = item.name ?: ""
                    val artist = item.uploaderName ?: ""
                    val combinedText = "$title $artist".lowercase()

                    val isExplicitMusicChannel = artist.contains("- Topic", ignoreCase = true) ||
                            artist.contains("VEVO", ignoreCase = true) ||
                            artist.contains("Records", ignoreCase = true) ||
                            artist.contains("Music", ignoreCase = true)

                    val isClearlyNonMusic = !isExplicitMusicChannel &&
                            nonMusicKeywords.any { combinedText.contains(it) }

                    if (isClearlyNonMusic) continue

                    val rawThumb = item.thumbnails.firstOrNull()?.url
                    val artworkUrl = resolveSongArt(
                        rawArtUri = rawThumb,
                        songId = videoId,
                        type = "yt",
                        highRes = false
                    ) ?: "https://img.youtube.com/vi/$videoId/hqdefault.jpg"

                    val cleanedTitle = title.replace(titleCleanerRegex, "").trim()

                    results.add(
                        Song(
                            id = "yt_$videoId",
                            title = cleanedTitle.ifBlank { title },
                            artist = artist.removeSuffix(" - Topic").trim(),
                            uri = "",
                            artUri = artworkUrl,
                            duration = durationSeconds * 1000L,
                            isStreaming = true,
                            folderName = "YouTube Music",
                            type = "yt"
                        )
                    )
                }

                pagesFetched++
                currentPage = if (results.size < maxResults && currentPage.hasNextPage()) {
                    extractor.getPage(currentPage.nextPage)
                } else {
                    null
                }
            }

            return@withContext results
        } catch (e: Exception) {
            Log.e("YT_SCRAPER_ERROR", "Failed scraping YouTube matches", e)
            return@withContext emptyList()
        }
    }
}