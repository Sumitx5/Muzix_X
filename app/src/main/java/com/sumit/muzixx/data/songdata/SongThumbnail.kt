package com.sumit.muzixx.data.songdata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sumit.muzixx.data.model.Song
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.min
import androidx.core.net.toUri
import androidx.core.graphics.scale

object SongThumbnail {

    enum class Target(val highRes: Boolean, val sizePx: Int) {
        LIST(highRes = false, sizePx = 150),
        MINI_PLAYER(highRes = false, sizePx = 256),
        FULL_PLAYER(highRes = true, sizePx = 1080),
        NOTIFICATION(highRes = true, sizePx = 512)
    }

    fun getUrl(song: Song?, target: Target = Target.FULL_PLAYER): String? {
        if (song == null) return null
        return resolveUrl(
            rawArtUri = song.artUri,
            songId = song.id,
            type = song.type,
            highRes = target.highRes
        )
    }

    fun getFallbackUrls(
        rawArtUri: String?,
        songId: String = "",
        type: String = "local",
        highRes: Boolean = true
    ): List<String> {
        val urls = mutableListOf<String>()

        if (isYouTube(rawArtUri, songId, type)) {
            val cleanId = extractYouTubeId(rawArtUri, songId)
            if (cleanId.isNotBlank()) {
                if (highRes) {
                    urls.add("https://img.youtube.com/vi/$cleanId/maxresdefault.jpg")
                    urls.add("https://img.youtube.com/vi/$cleanId/sddefault.jpg")
                    urls.add("https://img.youtube.com/vi/$cleanId/hqdefault.jpg")
                } else {
                    urls.add("https://img.youtube.com/vi/$cleanId/mqdefault.jpg")
                    urls.add("https://img.youtube.com/vi/$cleanId/hqdefault.jpg")
                }
            }
        } else if (!rawArtUri.isNullOrBlank() && (type == "saavn" || rawArtUri.contains("saavncdn.com"))) {
            val preferred = if (highRes) "500x500" else "150x150"
            urls.add(
                rawArtUri
                    .replace("50x50", preferred)
                    .replace("150x150", preferred)
            )
        }

        if (!rawArtUri.isNullOrBlank() && rawArtUri !in urls) {
            urls.add(rawArtUri)
        }

        return urls
    }

    fun resolveUrl(
        rawArtUri: String?,
        songId: String = "",
        type: String = "local",
        highRes: Boolean = true
    ): String? {
        return getFallbackUrls(rawArtUri, songId, type, highRes).firstOrNull()
    }

    fun loadBitmap(
        context: Context,
        rawArtUri: String?,
        songId: String = "",
        type: String = "local",
        target: Target = Target.NOTIFICATION
    ): Bitmap? {
        val candidates = getFallbackUrls(rawArtUri, songId, type, target.highRes)

        for (candidate in candidates) {
            val bitmap = try {
                if (candidate.startsWith("http")) {
                    val conn = (URL(candidate).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        doInput = true
                    }
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    } else {
                        null
                    }
                } else {
                    context.contentResolver.openInputStream(candidate.toUri())
                        ?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Exception) {
                null
            }

            if (bitmap != null) {
                return centerCropToSquare(bitmap, target.sizePx)
            }
        }
        return null
    }

    fun centerCropToSquare(source: Bitmap, targetSize: Int = Target.NOTIFICATION.sizePx): Bitmap {
        val size = min(source.width, source.height)
        val x = (source.width - size) / 2
        val y = (source.height - size) / 2
        val squared = Bitmap.createBitmap(source, x, y, size, size)
        return if (size != targetSize) {
            squared.scale(targetSize, targetSize)
        } else {
            squared
        }
    }

    private fun isYouTube(rawArtUri: String?, songId: String, type: String): Boolean {
        return type.equals("yt", ignoreCase = true) ||
                songId.startsWith("yt_") ||
                rawArtUri?.contains("img.youtube.com") == true
    }

    private fun extractYouTubeId(rawArtUri: String?, songId: String): String {
        return songId.removePrefix("yt_").trim()
            .ifBlank {
                rawArtUri
                    ?.substringAfter("/vi/")
                    ?.substringBefore("/")
                    ?.trim()
                    .orEmpty()
            }
    }
}

// getter or Song Art
fun getSongArt(song: Song?, highRes: Boolean = true): String? =
    SongThumbnail.getUrl(song, if (highRes) SongThumbnail.Target.FULL_PLAYER else SongThumbnail.Target.LIST)

fun resolveSongArt(
    rawArtUri: String?,
    songId: String = "",
    type: String = "local",
    highRes: Boolean = true
): String? = SongThumbnail.resolveUrl(rawArtUri, songId, type, highRes)