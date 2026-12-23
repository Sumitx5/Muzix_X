package com.sumit.muzixx.data.repository

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import com.sumit.muzixx.data.userdata.ProfileStatsManager
import com.sumit.muzixx.data.userdata.UserProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.milliseconds

class PlaybackStatsRepository(
    context: Context,
    private val repositoryScope: CoroutineScope
) {
    private val statsManager = ProfileStatsManager(context.applicationContext)

    // Total herds States
    val totalSongsHeardState = mutableIntStateOf(0)
    val totalPlaySecondsState = mutableLongStateOf(0L)
    val monthlySongsHeardState = mutableIntStateOf(0)
    val monthlyPlaySecondsState = mutableLongStateOf(0L)
    val yearlySongsHeardState = mutableIntStateOf(0)
    val yearlyPlaySecondsState = mutableLongStateOf(0L)

    // Offline Recap States
    val artistPlayCountsState = mutableStateOf(mapOf<String, Int>())
    val artistPlaySecondsState = mutableStateOf(mapOf<String, Long>())
    val songPlayCountsState = mutableStateOf(mapOf<String, Int>())
    val songPlaySecondsState = mutableStateOf(mapOf<String, Long>())
    val hourlyListeningState = mutableStateOf(mapOf<String, Long>())
    val currentStreakState = mutableIntStateOf(0)
    val longestStreakState = mutableIntStateOf(0)

    private var playbackTrackerJob: Job? = null

    init {
        repositoryScope.launch(Dispatchers.IO) {
            // Total Herd Flow
            launch { statsManager.totalSongsHeardFlow.collectLatest { totalSongsHeardState.intValue = it } }
            launch { statsManager.totalPlaySecondsFlow.collectLatest { totalPlaySecondsState.longValue = it } }
            launch { statsManager.monthlySongsHeardFlow.collectLatest { monthlySongsHeardState.intValue = it } }
            launch { statsManager.monthlyPlaySecondsFlow.collectLatest { monthlyPlaySecondsState.longValue = it } }
            launch { statsManager.yearlySongsHeardFlow.collectLatest { yearlySongsHeardState.intValue = it } }
            launch { statsManager.yearlyPlaySecondsFlow.collectLatest { yearlyPlaySecondsState.longValue = it } }

            // Offline Recap Flows
            launch { statsManager.artistPlayCountsFlow.collectLatest { artistPlayCountsState.value = it } }
            launch { statsManager.artistPlaySecondsFlow.collectLatest { artistPlaySecondsState.value = it } }
            launch { statsManager.songPlayCountsFlow.collectLatest { songPlayCountsState.value = it } }
            launch { statsManager.songPlaySecondsFlow.collectLatest { songPlaySecondsState.value = it } }
            launch { statsManager.hourlyListeningFlow.collectLatest { hourlyListeningState.value = it } }
            launch { statsManager.currentStreakFlow.collectLatest { currentStreakState.intValue = it } }
            launch { statsManager.longestStreakFlow.collectLatest { longestStreakState.intValue = it } }
        }
    }

    // Real-Time Engine Interactions --------------------
    fun startPlaybackTimer(isPlayingProvider: () -> Boolean) {
        playbackTrackerJob?.cancel()
        playbackTrackerJob = repositoryScope.launch(Dispatchers.IO) {
            var bufferedSeconds = 0L
            while (isActive) {
                delay(1000L.milliseconds)
                if (isPlayingProvider()) {
                    bufferedSeconds++
                    // Batch disk writes every 5 seconds
                    if (bufferedSeconds >= 5L) {
                        statsManager.addPlayDuration(bufferedSeconds)
                        bufferedSeconds = 0L
                    }
                } else if (bufferedSeconds > 0L) {
                    statsManager.addPlayDuration(bufferedSeconds)
                    bufferedSeconds = 0L
                }
            }
        }
    }

    fun stopPlaybackTimer() {
        playbackTrackerJob?.cancel()
    }

    fun incrementSongsHeardCount() {
        repositoryScope.launch(Dispatchers.IO) {
            statsManager.incrementSongsHeard()
        }
    }

    fun recordSongRecap(
        songId: String,
        title: String,
        artist: String,
        listenedSeconds: Long,
        countAsPlay: Boolean = true
    ) {
        repositoryScope.launch(Dispatchers.IO) {
            statsManager.recordSongRecap(
                songId = songId,
                title = title,
                artist = artist,
                listenedSeconds = listenedSeconds,
                countAsPlay = countAsPlay
            )
        }
    }

    fun overwriteLocalStatsWithCloud(
        totalHeard: Int,
        monthlyHeard: Int,
        yearlyHeard: Int,
        totalSec: Long,
        monthlySec: Long,
        yearlySec: Long
    ) {
        repositoryScope.launch(Dispatchers.IO) {
            statsManager.updateAbsoluteStats(
                totalHeard = totalHeard,
                monthlyHeard = monthlyHeard,
                yearlyHeard = yearlyHeard,
                totalSec = totalSec,
                monthlySec = monthlySec,
                yearlySec = yearlySec
            )
        }
    }

    fun attachRecapToProfile(profile: UserProfile): UserProfile {
        val topArtistEntry = artistPlaySecondsState.value.maxByOrNull { it.value }
        val topSongEntry = songPlayCountsState.value.maxByOrNull { it.value }

        return profile.copy(
            totalSongsHeard = totalSongsHeardState.intValue,
            monthlySongsHeard = monthlySongsHeardState.intValue,
            yearlySongsHeard = yearlySongsHeardState.intValue,
            totalPlaySeconds = totalPlaySecondsState.longValue,
            monthlyPlaySeconds = monthlyPlaySecondsState.longValue,
            yearlyPlaySeconds = yearlyPlaySecondsState.longValue,
            topArtist = topArtistEntry?.key ?: "",
            topArtistPlaySeconds = topArtistEntry?.value ?: 0L,
            topSongId = topSongEntry?.key ?: "",
            topSongPlayCount = topSongEntry?.value ?: 0,
            artistPlayCounts = artistPlayCountsState.value,
            artistPlaySeconds = artistPlaySecondsState.value,
            songPlayCounts = songPlayCountsState.value,
            songPlaySeconds = songPlaySecondsState.value,
            hourlyListening = hourlyListeningState.value,
            currentStreakDays = currentStreakState.intValue,
            longestStreakDays = longestStreakState.intValue
        )
    }
}