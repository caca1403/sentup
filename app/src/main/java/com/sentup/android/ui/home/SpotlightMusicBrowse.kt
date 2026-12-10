package com.sentup.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sentup.android.R
import com.sentup.android.data.ArtistItem
import com.sentup.android.data.MusicShelfItem
import com.sentup.android.data.PlaylistDisplayItem
import com.sentup.android.data.Song
import com.sentup.android.data.googleImageAtSize

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.musicBrowseItems(
    state: HomeViewModel.MusicBrowseState?,
    moodTitle: String?,
    onCloseMood: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onPlaylistClick: (PlaylistDisplayItem) -> Unit,
    onArtistClick: (ArtistItem) -> Unit,
    onPlayTracks: (List<Song>, Song?) -> Unit,
    onMoodClick: (MusicShelfItem.Mood) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
) {
    if (moodTitle != null) {
        item(key = "mood-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCloseMood) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    Text(stringResource(R.string.filter_explore), modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    text = moodTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
    val shelves = state?.shelves.orEmpty()
    if (shelves.isEmpty()) {
        item(key = "browse-status") {
            Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                if (state?.failed == true) {
                    FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
                } else {
                    LoadingIndicator()
                }
            }
        }
        return
    }
    var editorialIndex = 0
    shelves.forEachIndexed { index, shelf ->
        val tracks = shelf.items.filterIsInstance<MusicShelfItem.Track>().map { it.song }
        val artists = shelf.items.filterIsInstance<MusicShelfItem.Artist>().map { it.artist }
        val moods = shelf.items.filterIsInstance<MusicShelfItem.Mood>()
        val collections = shelf.items.filterIsInstance<MusicShelfItem.Collection>()
        if (shelf.title.isNotBlank()) {
            item(key = "bh-$index") {
                SpotlightSectionHeader(
                    title = shelf.title,
                    actionLabel = if (tracks.size > 1) stringResource(R.string.action_play_all) else null,
                    onAction = if (tracks.size > 1) ({ onPlayTracks(tracks, tracks.first()) }) else null,
                )
            }
        }
        val layoutSlot = editorialIndex
        val shelfItems = shelf.items.mapNotNull { item ->
            when (item) {
                is MusicShelfItem.Collection -> ShelfItem(
                    id = item.key,
                    title = item.playlist.name,
                    subtitle = item.playlist.uploaderName,
                    artwork = item.playlist.thumbnailUrl,
                    artworkHighRes = googleImageAtSize(item.playlist.thumbnailUrl, 512),
                )
                is MusicShelfItem.Track -> ShelfItem(
                    id = item.key,
                    title = item.song.title,
                    subtitle = item.song.artist,
                    artwork = item.song.thumbnailUrl,
                    artworkHighRes = item.song.highResThumbnailUrl,
                )
                else -> null
            }
        }
        if (moods.isEmpty() && !(artists.size >= shelf.items.size / 2 && artists.isNotEmpty())) {
            editorialIndex++
        }
        item(key = "bs-$index") {
            val handleClick: (String) -> Unit = { key ->
                collections.find { it.key == key }?.let { onPlaylistClick(it.playlist) }
                    ?: tracks.find { "t_${it.id}" == key }?.let { onPlayTracks(tracks, it) }
            }
            when {
                moods.isNotEmpty() -> MoodRail(moods, onMoodClick)
                artists.size >= shelf.items.size / 2 && artists.isNotEmpty() ->
                    SpotlightArtistRail(artists = artists, onClick = onArtistClick)
                shelfItems.isEmpty() -> Unit
                layoutSlot % 4 == 0 -> EditorialBentoShelf(items = shelfItems, onClick = handleClick)
                layoutSlot % 4 == 1 -> MagazinePosterRail(items = shelfItems, onClick = handleClick)
                layoutSlot % 4 == 2 -> DenseListeningDeckRail(items = shelfItems, onClick = handleClick)
                else -> NumberedEditorialRail(items = shelfItems, onClick = handleClick)
            }
        }
    }
    if (state?.continuation != null) {
        item(key = "browse-more") {
            LaunchedEffect(shelves.size) { onLoadMore() }
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
    }
}

@Composable
private fun EditorialArtworkImage(
    artwork: String?,
    highRes: String?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val model = highRes?.takeIf { it.isNotBlank() } ?: artwork?.takeIf { it.isNotBlank() }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(scheme.surfaceContainerHighest, scheme.surfaceContainerHigh)
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.25f),
            modifier = Modifier.size(32.dp)
        )
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * 1 Hero wide banner + 2-column visual tiles below + overflow poster rail.
 */
@Composable
private fun EditorialBentoShelf(
    items: List<ShelfItem>,
    onClick: (String) -> Unit,
) {
    val hero = items.firstOrNull() ?: return
    val secondary = items.drop(1).take(2)
    val overflow = items.drop(3)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(194.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable { onClick(hero.id) }
        ) {
            EditorialArtworkImage(
                artwork = hero.artwork,
                highRes = hero.artworkHighRes,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.12f),
                            0.45f to Color.Black.copy(alpha = 0.25f),
                            1.0f to Color.Black.copy(alpha = 0.90f)
                        )
                    )
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.White.copy(alpha = 0.20f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp)
            ) {
                Text(
                    text = "ÖNE ÇIKAN",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = hero.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (hero.subtitle.isNotBlank()) {
                        Text(
                            text = hero.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.80f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Çal",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        if (secondary.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                secondary.forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(148.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onClick(item.id) }
                    ) {
                        EditorialArtworkImage(
                            artwork = item.artwork,
                            highRes = item.artworkHighRes,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.2f to Color.Transparent,
                                        1.0f to Color.Black.copy(alpha = 0.88f)
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.subtitle.isNotBlank()) {
                                Text(
                                    text = item.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (secondary.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }

        if (overflow.isNotEmpty()) {
            MagazinePosterRail(items = overflow, onClick = onClick)
        }
    }
}

/** Tall full-bleed portrait posters with bottom gradient scrim & frosted play badge. */
@Composable
private fun MagazinePosterRail(
    items: List<ShelfItem>,
    onClick: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { item ->
            Box(
                modifier = Modifier
                    .width(162.dp)
                    .height(212.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable { onClick(item.id) }
            ) {
                EditorialArtworkImage(
                    artwork = item.artwork,
                    highRes = item.artworkHighRes,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.42f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.90f)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Dense 3-row horizontally scrollable listening deck. */
@Composable
private fun DenseListeningDeckRail(
    items: List<ShelfItem>,
    onClick: (String) -> Unit,
) {
    val columns = items.chunked(3)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(columns) { colItems ->
            Column(
                modifier = Modifier.width(276.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                colItems.forEach { item ->
                    Surface(
                        onClick = { onClick(item.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            ) {
                                EditorialArtworkImage(
                                    artwork = item.artwork,
                                    highRes = item.artworkHighRes,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Numbered curated editorial posters (`01`, `02`, `03`...). */
@Composable
private fun NumberedEditorialRail(
    items: List<ShelfItem>,
    onClick: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(items, key = { _, it -> it.id }) { idx, item ->
            val rankLabel = String.format("%02d", idx + 1)
            Box(
                modifier = Modifier
                    .width(156.dp)
                    .height(198.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { onClick(item.id) }
            ) {
                EditorialArtworkImage(
                    artwork = item.artwork,
                    highRes = item.artworkHighRes,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.14f),
                                0.45f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.88f)
                            )
                        )
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.56f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = rankLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Moods and genres as a two-row rail of tonal tiles. */
@Composable
private fun MoodRail(moods: List<MusicShelfItem.Mood>, onClick: (MusicShelfItem.Mood) -> Unit) {
    val rows = moods.chunked((moods.size + 1) / 2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(row, key = { it.key }) { mood ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.width(148.dp).height(56.dp).clickable { onClick(mood) }
                    ) {
                        Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(
                                text = mood.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
