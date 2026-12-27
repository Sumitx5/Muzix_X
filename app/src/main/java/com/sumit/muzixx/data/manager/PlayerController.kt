package com.sumit.muzixx.data.manager

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.core.net.toUri
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.sumit.muzixx.data.model.RepeatMode
import com.sumit.muzixx.data.model.Song
import com.sumit.muzixx.data.network.saavn.JioSaavnApiService
import com.sumit.muzixx.services.PlaybackService
import com.sumit.muzixx.utils.NetworkUtils.isWifiConnected
import kotlinx.coroutines.*

class PlayerController(
    private val scope: CoroutineScope,
    private val onPlaybackStarted: (Boolean, MediaController?) -> Unit,
    private val onPlaybackStopped: () -> Unit,
    private val onTrackSwitched: (Song) -> Unit,
    private val onQueueUpdated: (List<Song>) -> Unit,
    private val resolveYouTubeStream: suspend (Song) -> String?,
    private val invalidateYouTubeStream: (String) -> Unit = {},
    private val clearPreloadCacheIfFull: () -> Unit = {},
    private val jioSaavnApiService: JioSaavnApiService,
    private val getAudioQualityPreference: () -> String,
    private val getStreamWifiOnlyPreference: () -> Boolean
) {
    companion object {
        private const val TAG = "PlayerController"
        private const val MAX_TRACK_RETRIES = 2
    }

    var mediaController: MediaController? = null
    var isPlaying by mutableStateOf(false)
    var selectedSong by mutableStateOf<Song?>(null)
    var currentPosition by mutableLongStateOf(0L)
    var totalDuration by mutableLongStateOf(0L)

    var activePlaybackQueue = mutableStateListOf<Song>()
        private set

    var activePlaylistIndex by mutableIntStateOf(0)
        private set

    var currentRepeatMode by mutableStateOf(RepeatMode.OFF)
        private set

    var currentVolume by mutableFloatStateOf(0.7f)
        private set

    private var contextRef: Context? = null
    private val audioManager by lazy {
        contextRef?.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private var volumeObserver: ContentObserver? = null
    private var songResolutionJob: Job? = null
    private var currentTrackRetryCount = 0

    fun initMediaController(context: Context, onControllerReady: () -> Unit = {}) {
        this.contextRef = context.applicationContext

        if (mediaController?.isConnected == true) {
            Log.d(TAG, "MediaController already connected; skipping re-init.")
            onControllerReady()
            return
        }

        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val controllerFuture = MediaController.Builder(context, token).buildAsync()
        controllerFuture.addListener({
            val controller = controllerFuture.get()
            mediaController = controller
            controller.addListener(playerListener)
            setupSystemVolumeBridge(context)
            Log.d(TAG, "MediaController successfully attached to PlaybackService.")
            onControllerReady()
        }, MoreExecutors.directExecutor())
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            super.onMediaItemTransition(mediaItem, reason)
            currentTrackRetryCount = 0
            clearPreloadCacheIfFull()

            val controller = mediaController ?: return
            val exoIndex = controller.currentMediaItemIndex

            if (exoIndex in activePlaybackQueue.indices) {
                activePlaylistIndex = exoIndex

                val currentMediaId = mediaItem?.mediaId
                val matchedSong = activePlaybackQueue.find { it.id == currentMediaId }
                    ?: activePlaybackQueue[exoIndex]

                selectedSong = matchedSong
                onTrackSwitched(matchedSong)

                if (matchedSong.uri.isBlank()) {
                    resolveAndPlayTrackOnDemand(matchedSong, exoIndex)
                }

                prefetchNextTrack(exoIndex, controller)
            }

            totalDuration = controller.duration.coerceAtLeast(0L)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            super.onPlaybackStateChanged(playbackState)
            if (playbackState == Player.STATE_READY) {
                mediaController?.let { totalDuration = it.duration.coerceAtLeast(0L) }
            }
            if (playbackState == Player.STATE_ENDED) {
                onPlaybackStopped()
            }
        }

        override fun onIsPlayingChanged(isPlayingNow: Boolean) {
            isPlaying = isPlayingNow
            if (isPlayingNow) {
                mediaController?.let { totalDuration = it.duration.coerceAtLeast(0L) }
                onPlaybackStarted(true, mediaController)
            } else {
                onPlaybackStopped()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            super.onPlayerError(error)
            Log.e(TAG, "ExoPlayer error (${error.errorCodeName}): ${error.message}")

            val controller = mediaController ?: return
            val exoIndex = controller.currentMediaItemIndex
            val failedSong = activePlaybackQueue.getOrNull(exoIndex) ?: return

            if (currentTrackRetryCount < MAX_TRACK_RETRIES) {
                currentTrackRetryCount++
                val lastPosition = controller.currentPosition.coerceAtLeast(0L)
                Log.w(TAG, "Auto-retrying '${failedSong.title}' ($currentTrackRetryCount/$MAX_TRACK_RETRIES)")

                // Evict stale/403 YouTube stream URL before re-extracting
                if (isYouTubeSong(failedSong)) {
                    invalidateYouTubeStream(failedSong.id.replace("yt_", "").trim())
                }

                scope.launch {
                    val freshUri = withContext(Dispatchers.IO) {
                        resolveSongUri(failedSong.copy(uri = ""))
                    }
                    withContext(Dispatchers.Main) {
                        if (freshUri.isNotBlank() &&
                            exoIndex in activePlaybackQueue.indices &&
                            activePlaybackQueue[exoIndex].id == failedSong.id
                        ) {
                            val updated = failedSong.copy(uri = freshUri)
                            activePlaybackQueue[exoIndex] = updated
                            controller.replaceMediaItem(exoIndex, buildMediaItem(updated, freshUri))
                            controller.seekTo(exoIndex, lastPosition)
                            controller.prepare()
                            controller.play()
                        } else if (controller.hasNextMediaItem()) {
                            controller.seekToNextMediaItem()
                        }
                    }
                }
            } else {
                Log.e(TAG, "Max retries reached for '${failedSong.title}'. Skipping to next.")
                currentTrackRetryCount = 0
                if (controller.hasNextMediaItem()) {
                    controller.seekToNextMediaItem()
                }
            }
        }
    }

    private fun isYouTubeSong(song: Song): Boolean {
        val explicitType = song.type.lowercase().trim()
        return explicitType == "yt" || (explicitType.isBlank() && song.id.trim().startsWith("yt_"))
    }

    private fun prefetchNextTrack(currentIndex: Int, controller: MediaController) {
        val lookAheadIndex = currentIndex + 1
        if (lookAheadIndex !in activePlaybackQueue.indices) return

        val nextSong = activePlaybackQueue[lookAheadIndex]
        if (nextSong.uri.isNotBlank()) return

        scope.launch {
            val nextUri = withContext(Dispatchers.IO) { resolveSongUri(nextSong) }
            if (nextUri.isNotBlank()) {
                withContext(Dispatchers.Main) {
                    if (lookAheadIndex in activePlaybackQueue.indices &&
                        activePlaybackQueue[lookAheadIndex].id == nextSong.id
                    ) {
                        activePlaybackQueue[lookAheadIndex] = nextSong.copy(uri = nextUri)
                        controller.replaceMediaItem(
                            lookAheadIndex,
                            buildMediaItem(activePlaybackQueue[lookAheadIndex], nextUri)
                        )
                        Log.d(TAG, "Prefetched index $lookAheadIndex ahead of time.")
                    }
                }
            }
        }
    }

    private suspend fun resolveSongUri(song: Song): String {
        if (song.uri.isNotBlank() && song.uri.startsWith("content://")) {
            return song.uri
        }

        val explicitType = song.type.lowercase().trim()
        val rawId = song.id.trim()
        val cleanId = rawId.replace("yt_", "").replace("saavn_", "").trim()

        val isSaavn = explicitType == "saavn" || (explicitType.isBlank() && cleanId.all { it.isDigit() })
        val isYoutube = explicitType == "yt" || (explicitType.isBlank() && rawId.startsWith("yt_"))

        if (isYoutube || isSaavn || song.uri.startsWith("http")) {
            val streamWifiOnly = getStreamWifiOnlyPreference()
            contextRef?.let { ctx ->
                if (streamWifiOnly && !isWifiConnected(ctx)) {
                    Log.w(TAG, "Streaming blocked: 'Stream over Wi-Fi only' condition unmet.")
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            ctx,
                            "Streaming restricted to Wi-Fi connection only.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return ""
                }
            }
        }

        return when {
            isYoutube -> {
                Log.d(TAG, "Resolving YouTube stream for ID: $cleanId")
                val url = resolveYouTubeStream(song.copy(id = cleanId)).orEmpty()
                if (url.isNotBlank()) clearPreloadCacheIfFull()
                url
            }
            isSaavn -> resolveSaavnUrl(cleanId)
            else -> {
                Log.d(TAG, "Playing local asset path: ${song.uri}")
                song.uri
            }
        }
    }

    private suspend fun resolveSaavnUrl(cleanId: String): String {
        return try {
            Log.d(TAG, "Resolving JioSaavn stream for ID: $cleanId")
            val response = jioSaavnApiService.getSongDetailsById(cleanId)
            val downloadUrls = response.data?.firstOrNull()?.downloadUrl.orEmpty()
            if (downloadUrls.isEmpty()) return ""

            val preferredQuality = getAudioQualityPreference()
            when {
                preferredQuality.contains("96") -> {
                    downloadUrls.find { it.quality?.contains("96kbps") == true }?.url
                        ?: downloadUrls.firstOrNull()?.url.orEmpty()
                }
                preferredQuality.contains("160") -> {
                    downloadUrls.find { it.quality?.contains("160kbps") == true }?.url
                        ?: downloadUrls.getOrNull(downloadUrls.size / 2)?.url
                        ?: downloadUrls.firstOrNull()?.url.orEmpty()
                }
                preferredQuality.contains("320") -> {
                    downloadUrls.find { it.quality?.contains("320kbps") == true }?.url
                        ?: downloadUrls.lastOrNull()?.url.orEmpty()
                }
                else -> downloadUrls.lastOrNull()?.url.orEmpty()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed retrieving JioSaavn media endpoint", e)
            ""
        }
    }

    private fun resolveAndPlayTrackOnDemand(song: Song, engineIndex: Int) {
        val controller = mediaController ?: return
        songResolutionJob?.cancel()

        songResolutionJob = scope.launch {
            try {
                val resolvedUri = resolveSongUri(song)
                ensureActive()

                if (resolvedUri.isBlank()) {
                    Log.e(TAG, "Failed to resolve stream link for: ${song.title}")
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    if (engineIndex in activePlaybackQueue.indices && activePlaybackQueue[engineIndex].id == song.id) {
                        val updatedSong = activePlaybackQueue[engineIndex].copy(uri = resolvedUri)
                        activePlaybackQueue[engineIndex] = updatedSong

                        val updatedMediaItem = buildMediaItem(updatedSong, resolvedUri)
                        val isCurrentTrack = controller.currentMediaItemIndex == engineIndex
                        val currentPos = if (isCurrentTrack) controller.currentPosition else 0L

                        controller.replaceMediaItem(engineIndex, updatedMediaItem)

                        if (isCurrentTrack) {
                            controller.seekTo(engineIndex, currentPos)
                            controller.prepare()
                            controller.play()
                            Log.d(TAG, "Started Media3 pipeline for: ${song.title}")
                        }
                    }
                }
            } catch (_: CancellationException) {
                Log.d(TAG, "On-demand resolution cancelled for: ${song.title}")
            }
        }
    }

    private fun buildMediaItem(song: Song, streamUrl: String): MediaItem {
        val safeUri = if (streamUrl.isBlank() || streamUrl == song.id) {
            "https://localhost/placeholder.mp3"
        } else {
            streamUrl
        }

        return MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(safeUri.toUri())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setSubtitle(song.folderName)
                    .setArtworkUri(song.artUri?.toUri())
                    .build()
            )
            .build()
    }

    fun submitQueueToPlayer(
        songList: List<Song>,
        startIndex: Int,
        playWhenReady: Boolean = true,
        startPositionMs: Long = 0L
    ) {
        if (songList.isEmpty() || startIndex !in songList.indices) return
        val controller = mediaController ?: run {
            Log.e(TAG, "MediaController not initialized yet.")
            return
        }

        songResolutionJob?.cancel()
        currentTrackRetryCount = 0

        activePlaybackQueue.clear()
        activePlaybackQueue.addAll(songList)
        activePlaylistIndex = startIndex
        onQueueUpdated(activePlaybackQueue.toList())

        val targetedSong = activePlaybackQueue[activePlaylistIndex]

        songResolutionJob = scope.launch {
            try {
                val resolvedUri = withContext(Dispatchers.IO) { resolveSongUri(targetedSong) }
                ensureActive()

                withContext(Dispatchers.Main) {
                    val finalUri = resolvedUri.ifBlank { targetedSong.uri }
                    if (activePlaylistIndex in activePlaybackQueue.indices) {
                        activePlaybackQueue[activePlaylistIndex] = targetedSong.copy(uri = finalUri)
                    }

                    val mediaItems = activePlaybackQueue.mapIndexed { index, song ->
                        buildMediaItem(song, if (index == activePlaylistIndex) finalUri else song.uri)
                    }

                    controller.stop()
                    controller.setMediaItems(mediaItems, activePlaylistIndex, startPositionMs.coerceAtLeast(0L))
                    controller.prepare()

                    if (playWhenReady) {
                        controller.play()
                    } else {
                        controller.pause()
                    }

                    prefetchNextTrack(activePlaylistIndex, controller)
                }
            } catch (_: CancellationException) {
                Log.d(TAG, "Queue worker aborted.")
            }
        }
    }

    fun injectTracksToQueue(suggestedSongs: List<Song>) {
        val controller = mediaController ?: return
        if (suggestedSongs.isEmpty()) return

        val oldSize = activePlaybackQueue.size
        activePlaybackQueue.addAll(suggestedSongs)
        onQueueUpdated(activePlaybackQueue.toList())
        controller.addMediaItems(oldSize, suggestedSongs.map { buildMediaItem(it, it.uri) })
    }

    fun addTrackImmediatelyNext(song: Song) {
        val controller = mediaController ?: return
        val targetIndex = if (activePlaybackQueue.isNotEmpty()) activePlaylistIndex + 1 else 0

        activePlaybackQueue.add(targetIndex, song)
        onQueueUpdated(activePlaybackQueue.toList())
        controller.addMediaItem(targetIndex, buildMediaItem(song, song.uri))
        Log.d(TAG, "Injected track next at index: $targetIndex")
    }

    // ---- Audio Effects Custom Commands ----
    private fun sendEffectCommand(action: String, args: Bundle) {
        scope.launch(Dispatchers.Main) {
            try {
                mediaController?.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending custom command: $action", e)
            }
        }
    }

    fun setSkipSilenceOnPlayer(enabled: Boolean) =
        sendEffectCommand("ACTION_SET_SKIP_SILENCE", Bundle().apply { putBoolean("enabled", enabled) })

    fun setAudioNormalizationOnPlayer(enabled: Boolean) =
        sendEffectCommand("ACTION_SET_NORMALIZATION", Bundle().apply { putBoolean("enabled", enabled) })

    fun setEqualizerEnabled(enabled: Boolean) =
        sendEffectCommand("ACTION_SET_EQ_ENABLED", Bundle().apply { putBoolean("enabled", enabled) })

    fun setBandLevel(bandIndex: Int, dbValue: Float) =
        sendEffectCommand("ACTION_SET_EQ_BAND", Bundle().apply {
            putInt("band_index", bandIndex)
            putFloat("db_value", dbValue)
        })

    fun setBassBoostEnabled(enabled: Boolean) =
        sendEffectCommand("ACTION_SET_BASS_ENABLED", Bundle().apply { putBoolean("enabled", enabled) })

    fun setBassBoostStrength(strengthPercent: Float) =
        sendEffectCommand("ACTION_SET_BASS_STRENGTH", Bundle().apply { putFloat("strength_percent", strengthPercent) })

    fun setEqualizerPreset(presetIndex: Short) =
        sendEffectCommand("ACTION_SET_EQUALIZER_PRESET", Bundle().apply { putShort("preset_index", presetIndex) })

    // ---- System Volume Bridge ----
    fun setupSystemVolumeBridge(context: Context) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        currentVolume = (current / max).coerceIn(0f, 1f)

        volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                val newCurrent = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                currentVolume = (newCurrent / max).coerceIn(0f, 1f)
            }
        }

        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeObserver!!
        )
    }

    fun setMasterVolume(volumePercent: Float) {
        currentVolume = volumePercent.coerceIn(0f, 1f)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volumePercent * maxVolume).toInt(), 0)
    }

    fun releaseVolumeBridge(context: Context) {
        volumeObserver?.let {
            context.contentResolver.unregisterContentObserver(it)
            volumeObserver = null
        }
    }

    // ---- Playback Controls ----
    fun seekTo(position: Long) {
        mediaController?.seekTo(position)
        currentPosition = position
    }

    fun togglePlayPause() {
        mediaController?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    fun playNext() {
        mediaController?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    }

    fun playPrevious() {
        mediaController?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
    }

    fun cycleRepeatMode() {
        val nextMode = when (currentRepeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        currentRepeatMode = nextMode

        mediaController?.repeatMode = when (nextMode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        Log.d(TAG, "Repeat Mode updated to: $nextMode")
    }

    fun preparePlayerEngine() {
        mediaController?.prepare()
    }

    fun release() {
        songResolutionJob?.cancel()
        mediaController?.removeListener(playerListener)
        contextRef?.let { releaseVolumeBridge(it) }
        mediaController = null
    }
}