package com.sumit.muzixx.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.sumit.muzixx.R
import com.sumit.muzixx.data.model.Song
import com.sumit.muzixx.data.network.common.UpdateChecker
import com.sumit.muzixx.data.songdata.SongThumbnail
import com.sumit.muzixx.ui.components.MonthlyRecapBanner
import com.sumit.muzixx.ui.components.MonthlyRecapDialog
import com.sumit.muzixx.ui.components.RecapMaker
import com.sumit.muzixx.utils.glassEffect
import com.sumit.muzixx.viewmodel.AuthViewModel
import com.sumit.muzixx.viewmodel.MusicViewModel

@SuppressLint("ConfigurationScreenWidthHeight")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: MusicViewModel,
    authViewModel: AuthViewModel,
    context: Context,
    modifier: Modifier = Modifier
) {
    val accentColor = MaterialTheme.colorScheme.primary

    val isUpdateAvailable = UpdateChecker.isUpdateAvailable
    val recapMaker = remember(context) { RecapMaker() }
    val recapState = remember { recapMaker.checkRecapAvailability() }

    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val itemHorizontalSpacing = 12.dp
    val horizontalScreenPadding = 16.dp
    val dynamicCardWidth = (screenWidth - (horizontalScreenPadding * 2) - (itemHorizontalSpacing * 2)) / 3f

    val currentUserName = remember(authViewModel.currentUser, viewModel.isSettingsInitialized()) {
        when {
            authViewModel.currentUser?.displayName?.isNotBlank() == true ->
                authViewModel.currentUser?.displayName ?: "User"
            viewModel.isSettingsInitialized() -> viewModel.settings.userName
            else -> "User"
        }
    }

    val greetingMessage = remember(currentUserName) {
        listOf(
            "Ready for some music?",
            "Let's change the vibe!",
            "Back for more beats?",
            "Step into your soundscape."
        ).random()
    }

    val selectedSong = viewModel.selectedSong
    var showRecapDialog by remember { mutableStateOf(false) }
    var activeRecapMonth by remember { mutableStateOf("This Month") }

    // Content Manager & History States
    val content = viewModel.contentManager
    val recentlyPlayed = viewModel.recentlyPlayedSongs
    val topArtists = remember(viewModel.stats.artistPlayCountsState.value) {
        viewModel.stats.artistPlayCountsState.value.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }
    }

    // Load YouTube General Feeds on launch
    LaunchedEffect(Unit) {
        content.loadYouTubeGeneralFeeds()
    }

    // Load YouTube Personalized Feeds when history is available
    LaunchedEffect(recentlyPlayed.size, topArtists) {
        if (recentlyPlayed.isNotEmpty()) {
            content.loadYouTubePersonalizedFeeds(
                history = recentlyPlayed,
                topArtists = topArtists
            )
        }
    }

    val playSmart: (List<Song>, Int) -> Unit = { list, index ->
        val targetTrack = list.getOrNull(index)
        if (targetTrack != null) {
            when {
                targetTrack.id.startsWith("yt_") ->
                    viewModel.playYouTubeSong(list, index)
                targetTrack.id.all { it.isDigit() } || targetTrack.isStreaming ->
                    viewModel.playSaavnSong(list, index)
                else ->
                    viewModel.playLocalSong(list, index)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = if (selectedSong != null) 128.dp else 88.dp
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Header
            item(key = "home_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Welcome back, $currentUserName",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = greetingMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Recap Banner
            if (recapState.isReady) {
                item(key = "monthly_recap_section") {
                    MonthlyRecapBanner(
                        context = context,
                        accentColor = accentColor,
                        onRecapClick = { monthLabel ->
                            activeRecapMonth = monthLabel
                            showRecapDialog = true
                        }
                    )
                }
            }

            // Update Banner
            if (isUpdateAvailable) {
                item(key = "update_notification") {
                    NotificationCard(
                        title = "Update Available",
                        description = "A new version of MuzixX is ready to download.",
                        icon = Icons.Rounded.Notifications,
                        onClick = { viewModel.triggerUpdateCheck() },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }

            // 1. Recommended for You (Compact 2-Column Grid)
            if (content.recommendedForYou.isNotEmpty() || content.isRecommendedForYouLoading) {
                item(key = "recommended_for_you") {
                    SongSection(
                        title = "Recommended for You",
                        songs = content.recommendedForYou.take(6),
                        isLoading = content.isRecommendedForYouLoading,
                        cardWidth = dynamicCardWidth,
                        isGrid = true,
                        onClick = { index ->
                            viewModel.playYouTubeSearchResultWithAutoplay(content.recommendedForYou, index)
                        }
                    )
                }
            }

            // 2. Recently Played
            if (recentlyPlayed.isNotEmpty()) {
                item(key = "recently_played") {
                    SongSection(
                        title = "Recently Played",
                        songs = recentlyPlayed,
                        isLoading = false,
                        cardWidth = dynamicCardWidth,
                        onClick = { index -> playSmart(recentlyPlayed, index) }
                    )
                }
            }

            // 3. Recommended for Today
            item(key = "recommended_for_today") {
                SongSection(
                    title = "Recommended for Today",
                    songs = content.recommendedForToday,
                    isLoading = content.isRecommendedForTodayLoading,
                    cardWidth = dynamicCardWidth,
                    onClick = { index ->
                        viewModel.playYouTubeSearchResultWithAutoplay(content.recommendedForToday, index)
                    }
                )
            }

            // 4. Your Top Mixes
            val mixes = content.topMixes.value
            if (mixes.isNotEmpty() || content.isTopMixesLoading) {
                item(key = "top_mixes") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Your Top Mixes",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        Spacer(Modifier.height(12.dp))

                        if (content.isTopMixesLoading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = accentColor)
                            }
                        } else {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                itemsIndexed(
                                    items = mixes,
                                    key = { index, pair -> "mix_${index}_${pair.first}" }
                                ) { _, (mixTitle, tracks) ->
                                    SongCard(
                                        song = tracks.first().copy(
                                            title = mixTitle,
                                            artist = "${tracks.size} tracks"
                                        ),
                                        cardWidth = dynamicCardWidth,
                                        onClick = {
                                            viewModel.playYouTubeSong(tracks, 0)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. New Releases for you
            item(key = "new_releases_for_you") {
                SongSection(
                    title = "New Releases for you",
                    songs = content.newReleasesForYou,
                    isLoading = content.isNewReleasesLoading,
                    cardWidth = dynamicCardWidth,
                    onClick = { index ->
                        viewModel.playYouTubeSearchResultWithAutoplay(content.newReleasesForYou, index)
                    }
                )
            }

            // 6. Based on Your Recent Listening
            if (content.basedOnRecentListening.isNotEmpty() || content.isBasedOnRecentLoading) {
                item(key = "based_on_recent_listening") {
                    SongSection(
                        title = "Based on Your Recent Listening",
                        songs = content.basedOnRecentListening,
                        isLoading = content.isBasedOnRecentLoading,
                        cardWidth = dynamicCardWidth,
                        onClick = { index ->
                            viewModel.playYouTubeSearchResultWithAutoplay(content.basedOnRecentListening, index)
                        }
                    )
                }
            }

            // 7. Party
            item(key = "party_songs") {
                SongSection(
                    title = "Party",
                    songs = content.partySongs,
                    isLoading = content.isPartyLoading,
                    cardWidth = dynamicCardWidth,
                    onClick = { index ->
                        viewModel.playYouTubeSearchResultWithAutoplay(content.partySongs, index)
                    }
                )
            }
        }

        if (showRecapDialog) {
            MonthlyRecapDialog(
                viewModel = viewModel,
                monthName = activeRecapMonth,
                onDismiss = { showRecapDialog = false }
            )
        }
    }
}

@Composable
private fun NotificationCard(
    title: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(20.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassEffect(cardShape)
            .clip(cardShape)
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .glassEffect(CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SongSection(
    title: String,
    songs: List<Song>,
    isLoading: Boolean,
    cardWidth: Dp,
    isGrid: Boolean = false,
    onClick: (Int) -> Unit
) {
    val chunkedSongs = remember(songs) { songs.chunked(2) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(12.dp))

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            songs.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "No tracks found here.\nMust Be Server Error.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            isGrid -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chunkedSongs.forEachIndexed { rowIndex, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val leftIndex = rowIndex * 2

                            Box(modifier = Modifier.weight(1f)) {
                                SongCompactChip(
                                    song = pair[0],
                                    onClick = { onClick(leftIndex) }
                                )
                            }

                            if (pair.size > 1) {
                                val rightIndex = leftIndex + 1
                                Box(modifier = Modifier.weight(1f)) {
                                    SongCompactChip(
                                        song = pair[1],
                                        onClick = { onClick(rightIndex) }
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { index, song -> song.id.ifEmpty { "song_$index" } }
                    ) { index, song ->
                        SongCard(
                            song = song,
                            cardWidth = cardWidth,
                            onClick = { onClick(index) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SongCompactChip(
    song: Song,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassEffect(shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(SongThumbnail.getUrl(song, SongThumbnail.Target.LIST))
                    .size(SongThumbnail.Target.LIST.sizePx)
                    .crossfade(true)
                    .build(),
                contentDescription = song.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp)),
                placeholder = painterResource(R.drawable.default_music),
                error = painterResource(R.drawable.default_music)
            )

            Spacer(modifier = Modifier.width(10.dp))

            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SongCard(
    song: Song,
    cardWidth: Dp,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(SongThumbnail.getUrl(song, SongThumbnail.Target.LIST))
                .size(SongThumbnail.Target.LIST.sizePx)
                .crossfade(true)
                .build(),
            contentDescription = song.title,
            modifier = Modifier
                .size(cardWidth)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.drawable.default_music),
            error = painterResource(R.drawable.default_music)
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = song.title,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        Text(
            text = song.artist,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
fun CloudPlaylistCard(
    title: String,
    imageUrl: String?,
    trackCount: Int?,
    cardWidth: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(SongThumbnail.resolveUrl(rawArtUri = imageUrl, type = "saavn", highRes = false))
                .size(SongThumbnail.Target.LIST.sizePx)
                .crossfade(true)
                .build(),
            contentDescription = title,
            modifier = Modifier
                .size(cardWidth)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            error = painterResource(R.drawable.default_music),
            placeholder = painterResource(R.drawable.default_music),
            contentScale = ContentScale.Crop
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium
        )

        Text(
            text = "${trackCount ?: 0} Tracks",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun <T> CloudPlaylistSection(
    title: String,
    playlists: List<T>,
    isLoading: Boolean,
    cardWidth: Dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    playlistId: (T) -> String,
    playlistTitle: (T) -> String,
    imageUrl: (T) -> String?,
    trackCount: (T) -> Int?,
    onPlaylistClick: (playlistId: String, playlistName: String) -> Unit
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(12.dp))

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cardWidth),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = accentColor)
            }
        } else if (playlists.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "No playlists found.\nMust Be Server Error.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(
                    items = playlists,
                    key = { index, item ->
                        val id = playlistId(item)
                        id.ifEmpty { "playlist_$index" }
                    }
                ) { _, playlist ->
                    val id = playlistId(playlist)
                    val name = playlistTitle(playlist)
                    CloudPlaylistCard(
                        title = name,
                        imageUrl = imageUrl(playlist),
                        trackCount = trackCount(playlist),
                        cardWidth = cardWidth,
                        onClick = { onPlaylistClick(id, name) }
                    )
                }
            }
        }
    }
}