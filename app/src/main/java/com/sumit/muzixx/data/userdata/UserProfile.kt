package com.sumit.muzixx.data.userdata

data class UserProfile(
    val uid: String = "",
    val name: String = "",
    val username: String = "",
    val email: String = "",
    val playlistsCount: Int = 0,
    val songsCount: Int = 0,
    val gender: String = "Prefer Not to Say",

    // Existing listening totals
    val totalSongsHeard: Int = 0,
    val monthlySongsHeard: Int = 0,
    val yearlySongsHeard: Int = 0,
    val totalPlaySeconds: Long = 0L,
    val monthlyPlaySeconds: Long = 0L,
    val yearlyPlaySeconds: Long = 0L,

    // -------------------- Offline Recap Fields --------------------
    // Summary highlights (quick to display on a Recap card)
    val topArtist: String = "",
    val topArtistPlaySeconds: Long = 0L,
    val topSongId: String = "",
    val topSongTitle: String = "",
    val topSongArtist: String = "",
    val topSongPlayCount: Int = 0,

    // Raw stats maps (power your Top 5 / Top 10 offline recap lists)
    val artistPlayCounts: Map<String, Int> = emptyMap(),       // artistName -> playCount
    val artistPlaySeconds: Map<String, Long> = emptyMap(),     // artistName -> totalSeconds
    val songPlayCounts: Map<String, Int> = emptyMap(),         // songId -> playCount
    val songPlaySeconds: Map<String, Long> = emptyMap(),       // songId -> totalSeconds
    val hourlyListening: Map<String, Long> = emptyMap(),       // "0".."23" -> seconds listened (for peak hour)
    val longestStreakDays: Int = 0,
    val currentStreakDays: Int = 0,
    val lastListenedDate: String = "",                         // "yyyy-MM-dd"
    val lastRecapMonth: String = "",                           // "yyyy-MM" (to reset monthly stats)
    val lastRecapYear: String = ""                             // "yyyy" (to reset yearly stats)
) {
    fun toMap(): Map<String, Any> {
        return mapOf(
            "uid" to uid,
            "name" to name,
            "username" to username,
            "email" to email,
            "playlistsCount" to playlistsCount,
            "songsCount" to songsCount,
            "gender" to gender,
            "totalSongsHeard" to totalSongsHeard,
            "monthlySongsHeard" to monthlySongsHeard,
            "yearlySongsHeard" to yearlySongsHeard,
            "totalPlaySeconds" to totalPlaySeconds,
            "monthlyPlaySeconds" to monthlyPlaySeconds,
            "yearlyPlaySeconds" to yearlyPlaySeconds,

            // Recap highlights
            "topArtist" to topArtist,
            "topArtistPlaySeconds" to topArtistPlaySeconds,
            "topSongId" to topSongId,
            "topSongTitle" to topSongTitle,
            "topSongArtist" to topSongArtist,
            "topSongPlayCount" to topSongPlayCount,

            // Recap breakdowns
            "artistPlayCounts" to artistPlayCounts,
            "artistPlaySeconds" to artistPlaySeconds,
            "songPlayCounts" to songPlayCounts,
            "songPlaySeconds" to songPlaySeconds,
            "hourlyListening" to hourlyListening,
            "longestStreakDays" to longestStreakDays,
            "currentStreakDays" to currentStreakDays,
            "lastListenedDate" to lastListenedDate,
            "lastRecapMonth" to lastRecapMonth,
            "lastRecapYear" to lastRecapYear
        )
    }

    fun getTopArtists(limit: Int = 5): List<Pair<String, Long>> =
        artistPlaySeconds.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key to it.value }

    fun getTopSongIds(limit: Int = 5): List<Pair<String, Int>> =
        songPlayCounts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key to it.value }

    fun getPeakListeningHour(): Int? =
        hourlyListening.maxByOrNull { it.value }?.key?.toIntOrNull()
}