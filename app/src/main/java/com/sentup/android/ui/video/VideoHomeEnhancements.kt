package com.sentup.android.ui.video

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.sentup.android.R
import com.sentup.android.data.DownloadedVideo
import com.sentup.android.data.SubscribedChannel
import com.sentup.android.data.VideoItem
import com.sentup.android.data.VideoPlaylist
import com.sentup.android.data.googleImageAtSize
import com.sentup.android.ui.theme.SentupGroup
import com.sentup.android.ui.theme.SentupRadii
import kotlinx.coroutines.launch

private val NetflixCrimson = Color(0xFFE50914)

enum class VideoFeedSortMode(val label: String) {
    Default("Akış"),
    Shortest("En Kısa"),
    Longest("En Uzun"),
    Newest("En Yeni"),
    Shuffled("Karışık")
}

private data class EditorialTopicSpec(
    val title: String,
    val query: String,
    val icon: ImageVector,
    val accent: Color
)

internal fun applyEnhancedVideoFeedFilters(
    base: List<VideoItem>,
    searchQuery: String,
    selectedCreatorFilter: String?,
    sortMode: VideoFeedSortMode,
    shuffleSeed: Int
): List<VideoItem> {
    val q = searchQuery.trim()
    val filtered = base.filter { video ->
        val matchesQuery = q.isEmpty() ||
            video.title.contains(q, ignoreCase = true) ||
            video.channelName.contains(q, ignoreCase = true)
        val matchesCreator = selectedCreatorFilter.isNullOrBlank() ||
            video.channelId == selectedCreatorFilter ||
            video.channelName.equals(selectedCreatorFilter, ignoreCase = true)
        matchesQuery && matchesCreator
    }
    return when (sortMode) {
        VideoFeedSortMode.Default -> filtered
        VideoFeedSortMode.Shortest -> filtered.sortedBy {
            if (it.duration <= 0L) Long.MAX_VALUE else it.duration
        }
        VideoFeedSortMode.Longest -> filtered.sortedByDescending { it.duration }
        VideoFeedSortMode.Newest -> filtered.sortedByDescending {
            it.publishedAtMs ?: 0L
        }
        VideoFeedSortMode.Shuffled -> filtered.shuffled(kotlin.random.Random(shuffleSeed))
    }
}

private fun formatDurationCompact(seconds: Long): String {
    if (seconds <= 0L) return "CANLI"
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    val s = seconds % 60L
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
    else String.format("%d:%02d", m, s)
}

/**
 * Clean single-row feed header for Video Home.
 *
 * Keeps the viewport clear so video cards appear immediately while placing
 * sorting, layout density, queue-all, shuffle play, and cinema-style Topic Top 10
 * charts inside a focused Akış Stüdyosu sheet.
 */
@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoHomeCommandHeader(
    rawVideos: List<VideoItem>,
    filteredVideos: List<VideoItem>,
    watchHistory: List<VideoItem>,
    subscribedChannels: List<SubscribedChannel>,
    watchlists: List<VideoPlaylist>,
    downloadedVideos: List<DownloadedVideo>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedCreatorFilter: String?,
    onSelectCreatorFilter: (String?) -> Unit,
    sortMode: VideoFeedSortMode,
    onSortModeChange: (VideoFeedSortMode) -> Unit,
    isCompactLayout: Boolean,
    onToggleCompactLayout: () -> Unit,
    onShufflePlay: () -> Unit,
    onEnqueueAllVisible: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenWatchlist: (VideoPlaylist) -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onPlayDownloaded: (DownloadedVideo) -> Unit,
    onQuickWatchLater: (VideoItem) -> Unit,
    onLoadTopicTop10: suspend (String) -> List<VideoItem>,
    onEnqueueVideoList: ((List<VideoItem>) -> Unit)? = null,
    feedChip: Int = 0,
    onFeedChipChange: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val topicScope = rememberCoroutineScope()
    var showControlsSheet by rememberSaveable { mutableStateOf(false) }
    var showInlineSearch by rememberSaveable { mutableStateOf(false) }
    var expandedTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var topicVideosCache by remember { mutableStateOf<Map<String, List<VideoItem>>>(emptyMap()) }
    var isTopicLoading by remember { mutableStateOf(false) }

    val liveCount = remember(rawVideos) { rawVideos.count { it.isLive } }
    val hasActiveControls = sortMode != VideoFeedSortMode.Default ||
        expandedTopic != null ||
        selectedCreatorFilter != null

    val topicSpecs = remember {
        listOf(
            EditorialTopicSpec("Teknoloji & AI", "türkiye teknoloji yapay zeka popüler", Icons.Rounded.Memory, Color(0xFF3B82F6)),
            EditorialTopicSpec("Belgesel & Bilim", "türkiye bilim tarih belgesel", Icons.Rounded.Science, Color(0xFF10B981)),
            EditorialTopicSpec("Oyun & E-Spor", "türkiye oyun popüler videolar", Icons.Rounded.SportsEsports, Color(0xFF8B5CF6)),
            EditorialTopicSpec("Konser & Müzik", "türkiye canlı konser performans", Icons.Rounded.MusicNote, Color(0xFFEC4899)),
            EditorialTopicSpec("Podcast", "türkiye en popüler podcast sohbet", Icons.Rounded.Podcasts, Color(0xFFF59E0B)),
            EditorialTopicSpec("Sinema & Dizi", "türkiye sinema dizi inceleme", Icons.Rounded.Movie, NetflixCrimson),
            EditorialTopicSpec("Spor & Gündem", "türkiye spor gündem özet", Icons.Rounded.EmojiEvents, Color(0xFF06B6D4))
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = SentupGroup.inset),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "vh_controls_btn") {
                CompactFeedActionIconPill(
                    icon = Icons.Rounded.Tune,
                    contentDescription = "Akış Stüdyosu",
                    active = hasActiveControls,
                    onClick = { showControlsSheet = true }
                )
            }
            item(key = "vh_search_btn") {
                CompactFeedActionIconPill(
                    icon = if (showInlineSearch || searchQuery.isNotBlank()) Icons.Rounded.Close else Icons.Rounded.Search,
                    contentDescription = "Akışta Ara",
                    active = showInlineSearch || searchQuery.isNotBlank(),
                    onClick = {
                        if (showInlineSearch || searchQuery.isNotBlank()) {
                            onSearchQueryChange("")
                            showInlineSearch = false
                        } else {
                            showInlineSearch = true
                        }
                    }
                )
            }
            item(key = "vh_chip_all") {
                SentupActionPill(
                    label = stringResource(R.string.filter_all),
                    onClick = { onFeedChipChange(0) },
                    filled = feedChip == 0
                )
            }
            item(key = "vh_chip_unwatched") {
                SentupActionPill(
                    label = stringResource(R.string.vh_chip_unwatched),
                    onClick = { onFeedChipChange(2) },
                    filled = feedChip == 2
                )
            }
            item(key = "vh_chip_live") {
                val liveLabel = if (liveCount > 0) {
                    "${stringResource(R.string.topic_live)} ($liveCount)"
                } else {
                    stringResource(R.string.topic_live)
                }
                SentupActionPill(
                    label = liveLabel,
                    onClick = { onFeedChipChange(1) },
                    filled = feedChip == 1
                )
            }
            item(key = "vh_chip_short") {
                SentupActionPill(
                    label = "Kısa",
                    onClick = { onFeedChipChange(3) },
                    filled = feedChip == 3
                )
            }
            item(key = "vh_chip_long") {
                SentupActionPill(
                    label = "Uzun",
                    onClick = { onFeedChipChange(4) },
                    filled = feedChip == 4
                )
            }
        }

        AnimatedVisibility(visible = showInlineSearch || searchQuery.isNotBlank()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Başlık veya kanal ara...") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            onSearchQueryChange("")
                            showInlineSearch = false
                        }
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", modifier = Modifier.size(16.dp))
                    }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SentupGroup.inset)
            )
        }

        if (sortMode != VideoFeedSortMode.Default || selectedCreatorFilter != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SentupGroup.inset),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (sortMode != VideoFeedSortMode.Default) {
                    FilterChip(
                        selected = true,
                        onClick = { onSortModeChange(VideoFeedSortMode.Default) },
                        label = { Text("Sıralama: ${sortMode.label}") },
                        trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    )
                }
                if (selectedCreatorFilter != null) {
                    FilterChip(
                        selected = true,
                        onClick = { onSelectCreatorFilter(null) },
                        label = { Text("Kanal filtresi") },
                        trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    )
                    TextButton(onClick = { onOpenChannel(selectedCreatorFilter) }) {
                        Text("Kanala Git")
                    }
                }
            }
        }

        AnimatedVisibility(visible = expandedTopic != null) {
            val topicTitle = expandedTopic ?: return@AnimatedVisibility
            val rankedList = topicVideosCache[topicTitle].orEmpty()
            NetflixTop10RankedDrawer(
                topicTitle = topicTitle,
                videos = rankedList,
                isLoading = isTopicLoading && rankedList.isEmpty(),
                onPlayVideo = onPlayVideo,
                onEnqueueAll = if (rankedList.isNotEmpty() && onEnqueueVideoList != null) {
                    { onEnqueueVideoList(rankedList) }
                } else null,
                onWatchLater = onQuickWatchLater,
                onOpenChannel = onOpenChannel,
                onClose = { expandedTopic = null }
            )
        }
    }

    if (showControlsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showControlsSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Editorial Studio Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Akış Stüdyosu",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${filteredVideos.size} video hazır",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (hasActiveControls || feedChip != 0 || searchQuery.isNotBlank()) {
                        TextButton(
                            onClick = {
                                onSortModeChange(VideoFeedSortMode.Default)
                                onFeedChipChange(0)
                                onSelectCreatorFilter(null)
                                onSearchQueryChange("")
                                showInlineSearch = false
                                expandedTopic = null
                            }
                        ) {
                            Text("Sıfırla")
                        }
                    }
                }

                // 1. Connected Segmented Sort Tray
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Sıralama",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            VideoFeedSortMode.entries.forEach { mode ->
                                val selected = sortMode == mode
                                val segColor by animateColorAsState(
                                    targetValue = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    label = "sortSegColor"
                                )
                                Surface(
                                    onClick = { onSortModeChange(mode) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = segColor,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. View & Quick Actions
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Görünüm & Hızlı İşlemler",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SheetActionTile(
                            icon = Icons.Rounded.ViewAgenda,
                            label = if (isCompactLayout) "Geniş Kart" else "Kompakt Kart",
                            active = isCompactLayout,
                            onClick = {
                                onToggleCompactLayout()
                                showControlsSheet = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SheetActionTile(
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            label = "Sıraya Ekle",
                            enabled = filteredVideos.isNotEmpty(),
                            onClick = {
                                onEnqueueAllVisible()
                                showControlsSheet = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SheetActionTile(
                            icon = Icons.Rounded.Shuffle,
                            label = "Rastgele",
                            enabled = filteredVideos.isNotEmpty(),
                            onClick = {
                                onShufflePlay()
                                showControlsSheet = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 3. Cinema Top 10 Topic Grid
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = NetflixCrimson
                        ) {
                            Text(
                                text = "TOP 10",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Black,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "Türkiye Sıralamaları",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        topicSpecs.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { spec ->
                                    val active = expandedTopic == spec.title
                                    TopicGridCard(
                                        spec = spec,
                                        active = active,
                                        onClick = {
                                            if (active) {
                                                expandedTopic = null
                                            } else {
                                                expandedTopic = spec.title
                                                if (topicVideosCache[spec.title].isNullOrEmpty()) {
                                                    isTopicLoading = true
                                                    topicScope.launch {
                                                        val fetched = runCatching { onLoadTopicTop10(spec.query) }
                                                            .getOrDefault(emptyList())
                                                            .distinctBy { it.videoId }
                                                            .take(10)
                                                        topicVideosCache = topicVideosCache + (spec.title to fetched)
                                                        if (expandedTopic == spec.title) isTopicLoading = false
                                                    }
                                                } else {
                                                    isTopicLoading = false
                                                }
                                            }
                                            showControlsSheet = false
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactFeedActionIconPill(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(SentupRadii.pill),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = if (active) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        } else {
            null
        }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SheetActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = when {
            active -> MaterialTheme.colorScheme.primaryContainer
            enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            !enabled -> MaterialTheme.colorScheme.surfaceContainer
                            active -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = when {
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        active -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    active -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun TopicGridCard(
    spec: EditorialTopicSpec,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (active) 1.5.dp else 1.dp,
            color = if (active) spec.accent else spec.accent.copy(alpha = 0.25f)
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            spec.accent.copy(alpha = if (active) 0.28f else 0.14f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(spec.accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = spec.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(NetflixCrimson)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "TOP 10",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                    }
                    if (active) {
                        Text(
                            text = "Açık",
                            style = MaterialTheme.typography.labelSmall,
                            color = spec.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Cinema-grade Netflix-inspired Top 10 Ranked showcase for a selected Turkey topic.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetflixTop10RankedDrawer(
    topicTitle: String,
    videos: List<VideoItem>,
    isLoading: Boolean,
    onPlayVideo: (VideoItem) -> Unit,
    onEnqueueAll: (() -> Unit)?,
    onWatchLater: (VideoItem) -> Unit,
    onOpenChannel: (String) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, NetflixCrimson.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SentupGroup.inset)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            NetflixCrimson.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(NetflixCrimson)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "TOP 10",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Black,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(NetflixCrimson)
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                            Text(
                                text = "TÜRKİYE'DE BUGÜN",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.4.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = topicTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onEnqueueAll != null) {
                        FilledTonalButton(
                            onClick = onEnqueueAll,
                            shape = RoundedCornerShape(SentupRadii.pill),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Tümünü Sırala", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Surface(
                        onClick = onClose,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, contentDescription = "Kapat", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, color = NetflixCrimson)
                    }
                }

                videos.isEmpty() -> {
                    Text(
                        text = "Bu başlıkta şu an video getirilemedi — lütfen tekrar dene.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }

                else -> {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(videos.take(10).withIndex().toList(), key = { "nt10_${it.index}_${it.value.videoId}" }) { (idx, video) ->
                            val rank = idx + 1
                            Box(
                                modifier = Modifier
                                    .width(if (rank >= 10) 264.dp else 246.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .combinedClickable(
                                        onClick = { onPlayVideo(video) },
                                        onLongClick = { onWatchLater(video) }
                                    )
                            ) {
                                // Giant outlined Netflix rank numeral tucked behind the left edge
                                val numeralStyle = MaterialTheme.typography.displayLarge.copy(
                                    fontSize = if (rank >= 10) 76.sp else 88.sp,
                                    lineHeight = if (rank >= 10) 76.sp else 88.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = if (rank >= 10) (-4).sp else 0.sp
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(bottom = 14.dp)
                                ) {
                                    Text(
                                        text = "$rank",
                                        style = numeralStyle,
                                        color = Color.White.copy(alpha = 0.08f)
                                    )
                                    Text(
                                        text = "$rank",
                                        style = numeralStyle.copy(
                                            drawStyle = Stroke(width = 6f, join = StrokeJoin.Round)
                                        ),
                                        color = if (rank <= 3) {
                                            NetflixCrimson.copy(alpha = 0.85f)
                                        } else {
                                            Color.White.copy(alpha = 0.72f)
                                        }
                                    )
                                }

                                // Poster card overlapping the numeral
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = if (rank >= 10) 50.dp else 38.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(124.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        ) {
                                            if (!video.thumbnailUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = googleImageAtSize(video.thumbnailUrl, 480),
                                                    contentDescription = video.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.verticalGradient(
                                                            listOf(
                                                                Color.Transparent,
                                                                Color.Black.copy(alpha = 0.72f)
                                                            )
                                                        )
                                                    )
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = NetflixCrimson,
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(6.dp)
                                            ) {
                                                Text(
                                                    text = "#$rank",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Black,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color.Black.copy(alpha = 0.78f),
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(6.dp)
                                            ) {
                                                Text(
                                                    text = if (video.isLive) "CANLI" else formatDurationCompact(video.duration),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = video.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = video.channelName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.clickable { onOpenChannel(video.channelNavigationReference) }
                                                )
                                                if (video.viewCount.isNotBlank()) {
                                                    Text(
                                                        text = video.viewCount,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NetflixCrimson.copy(alpha = 0.9f),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { onWatchLater(video) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Rounded.WatchLater, contentDescription = "Daha Sonra İzle", modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
