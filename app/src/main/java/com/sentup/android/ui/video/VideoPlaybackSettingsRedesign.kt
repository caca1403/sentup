package com.sentup.android.ui.video

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentup.android.R
import com.sentup.android.data.PlayerTrackOption
import com.sentup.android.data.VideoQuality
import com.sentup.android.data.VideoShaderCustomization
import com.sentup.android.data.VideoShaderPreset
import com.sentup.android.ui.theme.SentupRadii
import com.sentup.android.util.rememberSentupHaptics
import kotlin.math.abs

private enum class PlaybackDeckTab {
    QUALITY,
    SPEED,
    AUDIO,
    PICTURE
}

private data class DeckTabSpec(
    val tab: PlaybackDeckTab,
    val icon: ImageVector,
    val title: String,
    val liveValue: String,
    val highlighted: Boolean
)

private data class QuickControlSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val onToggle: (Boolean) -> Unit
)

private data class DockShortcutSpec(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Unified Material 3 Expressive playback control surface shared by the portrait
 * bottom sheet and the fullscreen landscape drawer.
 */
@Composable
internal fun ModernVideoPlaybackSettings(
    isLoading: Boolean,
    qualities: List<VideoQuality>,
    currentQuality: VideoQuality?,
    onQualitySelected: (VideoQuality) -> Unit,
    audioTracks: List<PlayerTrackOption>,
    onAudioTrackSelected: (PlayerTrackOption) -> Unit,
    playbackSpeed: Float,
    onSpeedPreview: (Float) -> Unit,
    onSpeedSelected: (Float) -> Unit,
    showEndBehavior: Boolean,
    autoplayEnabled: Boolean,
    onAutoplayChanged: (Boolean) -> Unit,
    isLooping: Boolean,
    onLoopChanged: (Boolean) -> Unit,
    sleepTimerEndsAt: Long?,
    sleepTimerEndOfVideo: Boolean,
    onSleepTimerClick: () -> Unit,
    abLoopActive: Boolean,
    onPowerToolsClick: () -> Unit,
    showPip: Boolean,
    onPipClick: () -> Unit,
    showComments: Boolean,
    commentsActive: Boolean,
    onCommentsClick: () -> Unit,
    showQueue: Boolean,
    onQueueClick: () -> Unit,
    showTimedComments: Boolean,
    timedCommentsActive: Boolean,
    onTimedCommentsChanged: (Boolean) -> Unit,
    showLiveChat: Boolean,
    liveChatActive: Boolean,
    onLiveChatChanged: (Boolean) -> Unit,
    showVerticalLive: Boolean,
    onVerticalLiveClick: () -> Unit,
    showZoomToFill: Boolean,
    zoomToFillActive: Boolean,
    onZoomToFillChanged: (Boolean) -> Unit,
    showListenAsMusic: Boolean,
    onListenAsMusic: () -> Unit,
    showSmoothMotion: Boolean,
    smoothMotionOn: Boolean,
    onSmoothMotionChanged: (Boolean) -> Unit,
    smoothMotionStatus: String,
    videoShaders: VideoShaderCustomization,
    videoShadersInstalled: Boolean,
    onVideoShadersPreview: (VideoShaderCustomization) -> Unit,
    onVideoShadersChanged: (VideoShaderCustomization) -> Unit,
    speedLabel: (Float) -> String
) {
    val haptics = rememberSentupHaptics()
    var activeTab by rememberSaveable { mutableStateOf(PlaybackDeckTab.QUALITY) }

    LaunchedEffect(audioTracks.isEmpty()) {
        if (audioTracks.isEmpty() && activeTab == PlaybackDeckTab.AUDIO) {
            activeTab = PlaybackDeckTab.QUALITY
        }
    }

    val selectedAudio = remember(audioTracks) { audioTracks.firstOrNull { it.isSelected } }
    val shadersActive = videoShaders.masterEnabled || videoShaders.activePreset != VideoShaderPreset.NONE
    val hasSleep = sleepTimerEndsAt != null || sleepTimerEndOfVideo

    val tabs = buildList {
        add(
            DeckTabSpec(
                tab = PlaybackDeckTab.QUALITY,
                icon = Icons.Rounded.HighQuality,
                title = "Kalite",
                liveValue = currentQuality?.resolution ?: "Oto",
                highlighted = currentQuality != null
            )
        )
        add(
            DeckTabSpec(
                tab = PlaybackDeckTab.SPEED,
                icon = Icons.Rounded.Speed,
                title = "Hız",
                liveValue = speedLabel(playbackSpeed),
                highlighted = abs(playbackSpeed - 1f) > 0.02f
            )
        )
        if (audioTracks.isNotEmpty()) {
            add(
                DeckTabSpec(
                    tab = PlaybackDeckTab.AUDIO,
                    icon = Icons.Rounded.Audiotrack,
                    title = "Ses",
                    liveValue = selectedAudio?.label?.take(10) ?: "${audioTracks.size}",
                    highlighted = false
                )
            )
        }
        add(
            DeckTabSpec(
                tab = PlaybackDeckTab.PICTURE,
                icon = Icons.Rounded.Tune,
                title = "Görüntü",
                liveValue = if (shadersActive) "Aktif" else "Normal",
                highlighted = shadersActive
            )
        )
    }

    val quickControls = buildList {
        if (showEndBehavior) {
            add(
                QuickControlSpec(
                    icon = Icons.Rounded.PlayArrow,
                    title = stringResource(R.string.vpc_autoplay),
                    subtitle = if (autoplayEnabled) "Açık" else "Kapalı",
                    checked = autoplayEnabled,
                    onToggle = onAutoplayChanged
                )
            )
            add(
                QuickControlSpec(
                    icon = Icons.Rounded.RepeatOne,
                    title = stringResource(R.string.vpc_loop),
                    subtitle = if (isLooping) "Açık" else "Kapalı",
                    checked = isLooping,
                    onToggle = onLoopChanged
                )
            )
        }
        if (showZoomToFill) {
            add(
                QuickControlSpec(
                    icon = Icons.Rounded.ZoomIn,
                    title = stringResource(R.string.vpc_zoom_to_fill),
                    subtitle = if (zoomToFillActive) "Açık" else "Kapalı",
                    checked = zoomToFillActive,
                    onToggle = onZoomToFillChanged
                )
            )
        }
        if (showSmoothMotion) {
            add(
                QuickControlSpec(
                    icon = Icons.Rounded.Animation,
                    title = stringResource(R.string.vpc_smooth_motion),
                    subtitle = smoothMotionStatus,
                    checked = smoothMotionOn,
                    onToggle = onSmoothMotionChanged
                )
            )
        }
        if (showTimedComments) {
            add(
                QuickControlSpec(
                    icon = Icons.AutoMirrored.Rounded.Comment,
                    title = stringResource(R.string.sp_timed_comments),
                    subtitle = if (timedCommentsActive) "Açık" else "Kapalı",
                    checked = timedCommentsActive,
                    onToggle = onTimedCommentsChanged
                )
            )
        }
        if (showLiveChat) {
            add(
                QuickControlSpec(
                    icon = Icons.AutoMirrored.Rounded.Chat,
                    title = stringResource(R.string.vp_live_chat),
                    subtitle = if (liveChatActive) "Açık" else "Kapalı",
                    checked = liveChatActive,
                    onToggle = onLiveChatChanged
                )
            )
        }
    }

    val shortcuts = buildList {
        if (showPip) {
            add(
                DockShortcutSpec(
                    icon = Icons.Rounded.PictureInPictureAlt,
                    label = stringResource(R.string.vpc_pip),
                    onClick = onPipClick
                )
            )
        }
        if (showQueue) {
            add(
                DockShortcutSpec(
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    label = stringResource(R.string.swipe_action_queue),
                    onClick = onQueueClick
                )
            )
        }
        if (showComments) {
            add(
                DockShortcutSpec(
                    icon = Icons.AutoMirrored.Rounded.Comment,
                    label = if (commentsActive) {
                        stringResource(R.string.cd_close_comments)
                    } else {
                        stringResource(R.string.cd_comments)
                    },
                    active = commentsActive,
                    onClick = onCommentsClick
                )
            )
        }
        if (showListenAsMusic) {
            add(
                DockShortcutSpec(
                    icon = Icons.Rounded.MusicNote,
                    label = stringResource(R.string.vpc_listen_as_music),
                    onClick = onListenAsMusic
                )
            )
        }
        if (showVerticalLive) {
            add(
                DockShortcutSpec(
                    icon = Icons.Rounded.StayCurrentPortrait,
                    label = stringResource(R.string.vpc_vertical_live),
                    onClick = onVerticalLiveClick
                )
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Unified Segmented Deck Bar with live telemetry
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabs.forEach { spec ->
                    val selected = activeTab == spec.tab
                    val containerColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        label = "deckTabContainer"
                    )
                    val contentColor = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        onClick = {
                            if (!selected) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                activeTab = spec.tab
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = containerColor,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = spec.icon,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = spec.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = spec.liveValue,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (spec.highlighted || selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                                } else if (spec.highlighted) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // 2. Active Deck Panel
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
        ) {
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "playbackDeckContent"
            ) { tab ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (tab) {
                        PlaybackDeckTab.QUALITY -> {
                            QualityDeckSection(
                                isLoading = isLoading,
                                qualities = qualities,
                                currentQuality = currentQuality,
                                onQualitySelected = { q ->
                                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                    onQualitySelected(q)
                                }
                            )
                        }

                        PlaybackDeckTab.SPEED -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Oynatma Hızı",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    shape = RoundedCornerShape(SentupRadii.pill),
                                    color = if (abs(playbackSpeed - 1f) > 0.02f) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ) {
                                    Text(
                                        text = speedLabel(playbackSpeed),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (abs(playbackSpeed - 1f) > 0.02f) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            SpeedDeck(
                                playbackSpeed = playbackSpeed,
                                speedLabel = speedLabel,
                                onSpeedPreview = onSpeedPreview,
                                onSpeedSelected = onSpeedSelected
                            )
                        }

                        PlaybackDeckTab.AUDIO -> {
                            AudioDeckSection(
                                audioTracks = audioTracks,
                                onAudioTrackSelected = { track ->
                                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                    onAudioTrackSelected(track)
                                }
                            )
                        }

                        PlaybackDeckTab.PICTURE -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Görüntü & Renk",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    shape = RoundedCornerShape(SentupRadii.pill),
                                    color = if (shadersActive) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ) {
                                    Text(
                                        text = if (shadersActive) "Aktif" else "Kapalı",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (shadersActive) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            ShaderDeck(
                                settings = videoShaders,
                                installed = videoShadersInstalled,
                                onPreview = onVideoShadersPreview,
                                onChange = onVideoShadersChanged
                            )
                        }
                    }
                }
            }
        }

        // 3. Quick Controls 2-Column Tactile Grid (only rendered when items exist)
        if (quickControls.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quickControls.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { control ->
                            QuickControlTile(
                                spec = control,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    control.onToggle(!control.checked)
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

        // 4. Playback Tools Card (Sleep Timer & A-B Loop / Bookmarks)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                ToolActionRow(
                    icon = Icons.Rounded.Bedtime,
                    title = stringResource(R.string.sleep_timer_title),
                    subtitle = sleepTimerSubtitle(sleepTimerEndsAt, sleepTimerEndOfVideo),
                    highlighted = hasSleep,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        onSleepTimerClick()
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
                ToolActionRow(
                    icon = Icons.Rounded.Bookmarks,
                    title = "A-B Döngü ve Notlar",
                    subtitle = if (abLoopActive) {
                        "A-B döngüsü şu an aktif"
                    } else {
                        "Bölüm tekrarı ve zaman damgalı notlar"
                    },
                    highlighted = abLoopActive,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        onPowerToolsClick()
                    }
                )
            }
        }

        // 5. Balanced Shortcuts Dock
        if (shortcuts.isNotEmpty()) {
            val rowSize = if (shortcuts.size <= 3) shortcuts.size else 2
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shortcuts.chunked(rowSize).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { shortcut ->
                            ShortcutDockTile(
                                spec = shortcut,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                    shortcut.onClick()
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowSize == 2 && rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityDeckSection(
    isLoading: Boolean,
    qualities: List<VideoQuality>,
    currentQuality: VideoQuality?,
    onQualitySelected: (VideoQuality) -> Unit
) {
    val activeCodec = currentQuality?.codec?.substringBefore('.')?.uppercase()
    val metaLine = listOfNotNull(
        activeCodec?.takeIf { it.isNotBlank() },
        if (currentQuality?.isHdr == true) "HDR" else null
    ).joinToString(" • ")

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Çözünürlük",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (qualities.size > 1) {
            val lowest = qualities.last()
            val highest = qualities.first()
            val isLowest = isSameQuality(currentQuality, lowest)
            val isHighest = isSameQuality(currentQuality, highest)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickPresetPill(
                    label = "Tasarruf",
                    selected = isLowest,
                    onClick = { onQualitySelected(lowest) }
                )
                QuickPresetPill(
                    label = "En Yüksek",
                    selected = isHighest,
                    onClick = { onQualitySelected(highest) }
                )
            }
        }
    }

    when {
        isLoading && qualities.isEmpty() -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
            }
        }

        qualities.isEmpty() -> {
            Text(
                text = "Çözünürlük bilgisi henüz hazır değil",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        else -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                qualities.chunked(3).forEach { rowQualities ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowQualities.forEach { q ->
                            val selected = isSameQuality(currentQuality, q)
                            val subTag = listOfNotNull(
                                q.codec?.substringBefore('.')?.uppercase()?.takeIf { it.isNotBlank() },
                                if (q.isHdr) "HDR" else null
                            ).joinToString(" • ")
                            Surface(
                                onClick = { onQualitySelected(q) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                border = if (selected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                } else {
                                    null
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = q.resolution,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    if (subTag.isNotBlank()) {
                                        Text(
                                            text = subTag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        repeat(3 - rowQualities.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(SentupRadii.pill),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        } else {
            null
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun AudioDeckSection(
    audioTracks: List<PlayerTrackOption>,
    onAudioTrackSelected: (PlayerTrackOption) -> Unit
) {
    Text(
        text = "Ses Kanalı",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            audioTracks.forEachIndexed { index, track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAudioTrackSelected(track) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (track.isSelected) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.RadioButtonUnchecked
                        },
                        contentDescription = null,
                        tint = if (track.isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (track.isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (track.isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        track.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (index < audioTracks.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickControlTile(
    spec: QuickControlSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor by animateColorAsState(
        targetValue = if (spec.checked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "quickTileContainer"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (spec.checked) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = if (spec.checked) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (spec.checked) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = spec.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (spec.checked) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ToolActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (highlighted) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun ShortcutDockTile(
    spec: DockShortcutSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (spec.active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = if (spec.active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = spec.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (spec.active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun isSameQuality(a: VideoQuality?, b: VideoQuality): Boolean =
    a != null && a.url == b.url && a.resolution == b.resolution

private fun sleepTimerSubtitle(endsAtMs: Long?, endOfVideo: Boolean): String = when {
    endOfVideo -> "Video sonunda durdur"
    endsAtMs != null -> {
        val remainingMinutes = ((endsAtMs - System.currentTimeMillis()).coerceAtLeast(0L) / 60_000L) + 1L
        "Aktif • $remainingMinutes dk kaldı"
    }
    else -> "Kapalı • Zamanlayıcı ayarla"
}
