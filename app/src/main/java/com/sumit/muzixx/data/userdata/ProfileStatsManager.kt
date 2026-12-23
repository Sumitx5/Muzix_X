package com.sumit.muzixx.data.userdata

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "profile_stats")

class ProfileStatsManager(private val context: Context) {

    // -------------------- Preference Keys --------------------
    private val totalSongsKey = intPreferencesKey("total_songs_heard")
    private val totalSecondsKey = longPreferencesKey("total_play_seconds")

    private val artistCountsKey = stringPreferencesKey("recap_artist_counts_json")
    private val artistSecondsKey = stringPreferencesKey("recap_artist_seconds_json")
    private val songCountsKey = stringPreferencesKey("recap_song_counts_json")
    private val songSecondsKey = stringPreferencesKey("recap_song_seconds_json")
    private val songMetaKey = stringPreferencesKey("recap_song_meta_json")
    private val hourlySecondsKey = stringPreferencesKey("recap_hourly_seconds_json")

    private val lastListenedDateKey = stringPreferencesKey("recap_last_listened_date")
    private val currentStreakKey = intPreferencesKey("recap_current_streak")
    private val longestStreakKey = intPreferencesKey("recap_longest_streak")

    private fun getCurrentMonthKey(): String = LocalDate.now().let { "${it.year}_${it.month}" }
    private fun getCurrentYearKey(): String = LocalDate.now().year.toString()

    // -------------------- Existing Flows --------------------
    val totalSongsHeardFlow: Flow<Int> = context.dataStore.data.map { pref ->
        pref[totalSongsKey] ?: 0
    }
    val totalPlaySecondsFlow: Flow<Long> = context.dataStore.data.map { pref ->
        pref[totalSecondsKey] ?: 0L
    }

    val monthlySongsHeardFlow: Flow<Int> = context.dataStore.data.map { pref ->
        pref[intPreferencesKey("songs_heard_${getCurrentMonthKey()}")] ?: 0
    }
    val monthlyPlaySecondsFlow: Flow<Long> = context.dataStore.data.map { pref ->
        pref[longPreferencesKey("play_seconds_${getCurrentMonthKey()}")] ?: 0L
    }

    val yearlySongsHeardFlow: Flow<Int> = context.dataStore.data.map { pref ->
        pref[intPreferencesKey("songs_heard_${getCurrentYearKey()}")] ?: 0
    }
    val yearlyPlaySecondsFlow: Flow<Long> = context.dataStore.data.map { pref ->
        pref[longPreferencesKey("play_seconds_${getCurrentYearKey()}")] ?: 0L
    }

    // -------------------- Offline Recap Flows --------------------
    val artistPlayCountsFlow = context.dataStore.data.map { pref ->
        jsonToIntMap(pref[artistCountsKey])
    }
    val artistPlaySecondsFlow = context.dataStore.data.map { pref ->
        jsonToLongMap(pref[artistSecondsKey])
    }
    val songPlayCountsFlow = context.dataStore.data.map { pref ->
        jsonToIntMap(pref[songCountsKey])
    }
    val songPlaySecondsFlow = context.dataStore.data.map { pref ->
        jsonToLongMap(pref[songSecondsKey])
    }
    val hourlyListeningFlow = context.dataStore.data.map { pref ->
        jsonToLongMap(pref[hourlySecondsKey])
    }
    val currentStreakFlow: Flow<Int> = context.dataStore.data.map { pref ->
        pref[currentStreakKey] ?: 0
    }
    val longestStreakFlow: Flow<Int> = context.dataStore.data.map { pref ->
        pref[longestStreakKey] ?: 0
    }

    // -------------------- Update Functions --------------------
    suspend fun incrementSongsHeard() {
        val monthKey = intPreferencesKey("songs_heard_${getCurrentMonthKey()}")
        val yearKey = intPreferencesKey("songs_heard_${getCurrentYearKey()}")

        context.dataStore.edit { pref ->
            pref[totalSongsKey] = (pref[totalSongsKey] ?: 0) + 1
            pref[monthKey] = (pref[monthKey] ?: 0) + 1
            pref[yearKey] = (pref[yearKey] ?: 0) + 1
            updateStreak(pref)
        }
    }

    suspend fun addPlayDuration(seconds: Long) {
        if (seconds <= 0L) return
        val monthKey = longPreferencesKey("play_seconds_${getCurrentMonthKey()}")
        val yearKey = longPreferencesKey("play_seconds_${getCurrentYearKey()}")

        context.dataStore.edit { pref ->
            pref[totalSecondsKey] = (pref[totalSecondsKey] ?: 0L) + seconds
            pref[monthKey] = (pref[monthKey] ?: 0L) + seconds
            pref[yearKey] = (pref[yearKey] ?: 0L) + seconds
        }
    }

    suspend fun recordSongRecap(
        songId: String,
        title: String,
        artist: String,
        listenedSeconds: Long,
        countAsPlay: Boolean = true
    ) {
        val cleanArtist = artist.trim().ifBlank { "Unknown Artist" }
        val currentHourKey = LocalTime.now().hour.toString()

        context.dataStore.edit { pref ->
            if (countAsPlay) {
                // Artist play count
                val artistCounts = jsonToIntMap(pref[artistCountsKey]).toMutableMap()
                artistCounts[cleanArtist] = (artistCounts[cleanArtist] ?: 0) + 1
                pref[artistCountsKey] = intMapToJson(artistCounts)

                // Song play count
                val songCounts = jsonToIntMap(pref[songCountsKey]).toMutableMap()
                songCounts[songId] = (songCounts[songId] ?: 0) + 1
                pref[songCountsKey] = intMapToJson(songCounts)

                // Save lightweight metadata so Recap can show title/artist offline
                val metaJson = try {
                    JSONObject(pref[songMetaKey] ?: "{}")
                } catch (_: Exception) {
                    JSONObject()
                }
                metaJson.put(songId, "$title|||$cleanArtist")
                pref[songMetaKey] = metaJson.toString()

                updateStreak(pref)
            }

            if (listenedSeconds > 0L) {
                // Artist seconds
                val artistSeconds = jsonToLongMap(pref[artistSecondsKey]).toMutableMap()
                artistSeconds[cleanArtist] = (artistSeconds[cleanArtist] ?: 0L) + listenedSeconds
                pref[artistSecondsKey] = longMapToJson(artistSeconds)

                // Song seconds
                val songSeconds = jsonToLongMap(pref[songSecondsKey]).toMutableMap()
                songSeconds[songId] = (songSeconds[songId] ?: 0L) + listenedSeconds
                pref[songSecondsKey] = longMapToJson(songSeconds)

                // Hourly listening seconds (0..23)
                val hourlySeconds = jsonToLongMap(pref[hourlySecondsKey]).toMutableMap()
                hourlySeconds[currentHourKey] = (hourlySeconds[currentHourKey] ?: 0L) + listenedSeconds
                pref[hourlySecondsKey] = longMapToJson(hourlySeconds)
            }
        }
    }

    suspend fun updateAbsoluteStats(
        totalHeard: Int,
        monthlyHeard: Int,
        yearlyHeard: Int,
        totalSec: Long,
        monthlySec: Long,
        yearlySec: Long
    ) {
        val monthSongsKey = intPreferencesKey("songs_heard_${getCurrentMonthKey()}")
        val yearSongsKey = intPreferencesKey("songs_heard_${getCurrentYearKey()}")
        val monthSecondsKey = longPreferencesKey("play_seconds_${getCurrentMonthKey()}")
        val yearSecondsKey = longPreferencesKey("play_seconds_${getCurrentYearKey()}")

        context.dataStore.edit { preferences ->
            preferences[totalSongsKey] = totalHeard
            preferences[monthSongsKey] = monthlyHeard
            preferences[yearSongsKey] = yearlyHeard

            preferences[totalSecondsKey] = totalSec
            preferences[monthSecondsKey] = monthlySec
            preferences[yearSecondsKey] = yearlySec
        }
    }

    // -------------------- Private Helpers --------------------
    private fun updateStreak(pref: MutablePreferences) {
        val today = LocalDate.now()
        val lastDateStr = pref[lastListenedDateKey]

        if (lastDateStr == null) {
            pref[currentStreakKey] = 1
            pref[longestStreakKey] = 1
            pref[lastListenedDateKey] = today.toString()
            return
        }

        val lastDate = try {
            LocalDate.parse(lastDateStr)
        } catch (_: Exception) {
            today
        }

        val daysBetween = ChronoUnit.DAYS.between(lastDate, today)
        when {
            daysBetween == 0L -> Unit // Already listened today
            daysBetween == 1L -> {
                val newStreak = (pref[currentStreakKey] ?: 0) + 1
                pref[currentStreakKey] = newStreak
                val longest = pref[longestStreakKey] ?: 0
                if (newStreak > longest) pref[longestStreakKey] = newStreak
                pref[lastListenedDateKey] = today.toString()
            }
            daysBetween > 1L -> {
                pref[currentStreakKey] = 1
                pref[lastListenedDateKey] = today.toString()
            }
        }
    }

    private fun jsonToIntMap(json: String?): Map<String, Int> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key -> put(key, obj.optInt(key, 0)) }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun jsonToLongMap(json: String?): Map<String, Long> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key -> put(key, obj.optLong(key, 0L)) }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun intMapToJson(map: Map<String, Int>): String {
        return JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }.toString()
    }

    private fun longMapToJson(map: Map<String, Long>): String {
        return JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }.toString()
    }
}