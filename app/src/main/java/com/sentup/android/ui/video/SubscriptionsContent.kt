package com.sentup.android.ui.video
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.sentup.android.R

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.sentup.android.data.ExploreFreshness
import com.sentup.android.data.ExploreLength
import com.sentup.android.data.ExploreList
import com.sentup.android.data.ExploreShelf
import com.sentup.android.data.ExploreShelfKind
import com.sentup.android.data.SubscribedChannel
import com.sentup.android.data.VideoItem
import com.sentup.android.ui.components.ChannelRowSkeleton
import com.sentup.android.ui.components.ExpressivePullToRefresh
import com.sentup.android.ui.components.PredictiveBackStack
import com.sentup.android.ui.components.SEARCH_FIELD_MIN_ITEMS
import com.sentup.android.ui.components.SearchEmptyState
import com.sentup.android.ui.components.SearchField
import com.sentup.android.ui.components.SkeletonList
import com.sentup.android.ui.components.VideoCardSkeleton
import com.sentup.android.ui.explore.ExploreViewModel
import com.sentup.android.ui.explore.ModernExploreRulesSheet
import com.sentup.android.ui.home.HomeViewModel
import com.sentup.android.ui.theme.SentupGroupHeader
import com.sentup.android.util.MatchField
import com.sentup.android.util.fuzzyScore

private enum class SubscriptionFeedPeriod(val label: String, val ageMs: Long?) {
    ALL("Any time", null),
    TODAY("Today", 24L * 60L * 60L * 1000L),
    THIS_WEEK("This week", 7L * 24L * 60L * 60L * 1000L)
}

private enum class SubscriptionFeedOrder(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first")
}

/**
 * Subscriptions tab for Video Mode. Default view is the subscriptions feed
 * (latest uploads across all subscribed channels) topped by a horizontal
 * rail of channel avatars. The rail is a feed filter: tapping a creator shows
 * only their uploads, while the leading All item clears the selection.
 *
 * The feed no longer implies a Google account. Channels followed on this
 * device sit in the same list as the account's, so the sign-in wall only
 * appears when there is genuinely nothing to show - and even then it offers
 * importing a list as an equal alternative to signing in, because for
 * somebody arriving from NewPipe or PipePipe it is the better one.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)
@Composable
fun SubscriptionsContent(
    viewModel: HomeViewModel,
    onVideoClick: (VideoItem) -> Unit,
    onEnqueueVideo: ((VideoItem, Boolean) -> Unit)? = null,
    onLoginClick: () -> Unit,
    /** Open a creator's page: from a channel row, or from the long-press sheet. */
    onOpenChannel: ((String) -> Unit)? = null,
    contentPadding: PaddingValues,
    onManageSubscriptions: () -> Unit = {},
    exploreViewModel: ExploreViewModel = viewModel(),
    /**
     * Hoisted by HomeScreen for the tab's root feed only. The channel list
     * keeps its own state: it is reached deliberately and popped with Back, so
     * the tab button scrolling the feed underneath it would act on a list the
     * user cannot see.
     */
    feedListState: LazyListState = rememberLazyListState()
) {
    val feed by viewModel.subscriptionFeed.collectAsState()
    val isFeedLoading by viewModel.isSubscriptionFeedLoading.collectAsState()
    val feedProgress by viewModel.subscriptionFeedProgress.collectAsState()
    val feedError by viewModel.subscriptionFeedError.collectAsState()
    val feedUpdatedAt by viewModel.subscriptionFeedUpdatedAt.collectAsState()
    val listLayout = com.sentup.android.ui.video.LocalVideoListLayout.current
    val selectedChannelFeed by viewModel.selectedChannelFeed.collectAsState()
    val isSelectedChannelFeedLoading by viewModel.isSelectedChannelFeedLoading.collectAsState()
    val selectedChannelFeedError by viewModel.selectedChannelFeedError.collectAsState()
    val channels by viewModel.subscribedChannels.collectAsState()
    val bellWrites by viewModel.bellWrites.collectAsState()
    val isChannelsLoading by viewModel.isSubscriptionsLoading.collectAsState()
    val isYouTubeConnected by viewModel.isYouTubeConnected.collectAsState()
    val localSubscriptions by viewModel.localSubscriptions.collectAsState()
    val exploreLists by exploreViewModel.lists.collectAsState()
    val selectedFolderId by exploreViewModel.selectedListId.collectAsState()
    val exploreRules by exploreViewModel.rules.collectAsState()
    val exploreShelves by exploreViewModel.shelves.collectAsState()
    val exploreChannels by exploreViewModel.channels.collectAsState()
    val isExploreLoading by exploreViewModel.isLoading.collectAsState()
    val isExploreLoadingMore by exploreViewModel.isLoadingMore.collectAsState()
    val exploreHasMore by exploreViewModel.hasMore.collectAsState()
    val exploreHasLoaded by exploreViewModel.hasLoaded.collectAsState()
    val exploreLoadFailed by exploreViewModel.loadFailed.collectAsState()
    val selectedFolder = remember(exploreLists, selectedFolderId) {
        selectedFolderId?.let { id -> exploreLists.firstOrNull { it.id == id } }
    }
    var showRulesSheet by rememberSaveable { mutableStateOf(false) }
    var rulesSheetInitialTab by rememberSaveable { mutableStateOf(0) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<ExploreList?>(null) }
    var folderToDelete by remember { mutableStateOf<ExploreList?>(null) }
    LaunchedEffect(selectedFolderId) {
        if (selectedFolderId != null && !exploreHasLoaded && !isExploreLoading) {
            exploreViewModel.load()
        }
    }
    val backgroundColor = MaterialTheme.colorScheme.background

    val context = androidx.compose.ui.platform.LocalContext.current

    var selectedChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    // Persisted rather than remembered. rememberSaveable survives rotation and
    // process death, but this tab lives inside Home's AnimatedContent: leaving
    // the tab disposes it and takes the saved state with it, so the feed came
    // back on "Any time" every single time. Matched by name rather than
    // ordinal, so a period removed in a later version falls back to the
    // default instead of throwing.
    val themePreferences = remember(context) {
        com.sentup.android.data.ThemePreferences(context)
    }
    val feedPeriodName by themePreferences.subscriptionFeedPeriod.collectAsState()
    val feedOrderName by themePreferences.subscriptionFeedOrder.collectAsState()
    val hideWatched by themePreferences.hideWatchedInFeed.collectAsState()
    val feedOptions by themePreferences.videoFeed.collectAsState()
    val watchHistoryRepository = remember(context) {
        com.sentup.android.data.VideoHistoryRepository(context)
    }
    val watchHistory by watchHistoryRepository.history.collectAsState()
    val watchedIds = remember(watchHistory) { watchHistory.map { it.videoId }.toSet() }
    val feedPeriod = remember(feedPeriodName) {
        SubscriptionFeedPeriod.entries.firstOrNull { it.name == feedPeriodName } ?: SubscriptionFeedPeriod.ALL
    }
    val feedOrder = remember(feedOrderName) {
        SubscriptionFeedOrder.entries.firstOrNull { it.name == feedOrderName } ?: SubscriptionFeedOrder.NEWEST
    }
    var showKindMenu by remember { mutableStateOf(false) }
    var showOrderMenu by remember { mutableStateOf(false) }

    val visibleFeed = remember(
        feed,
        selectedChannelFeed,
        channels,
        selectedChannelId,
        feedPeriod,
        feedOrder,
        hideWatched,
        watchedIds,
        feedOptions.showLive
    ) {
        val selectedChannel = channels.firstOrNull { it.channelId == selectedChannelId }
        val sourceFeed = if (selectedChannel == null) feed else selectedChannelFeed
        val now = System.currentTimeMillis()
        sourceFeed.asSequence()
            .filter { video ->
                feedPeriod.ageMs == null ||
                    (video.publishedAtMs ?: VideoItem.parseRelativeTime(video.uploadedDate, now))
                        ?.let { now - it <= feedPeriod.ageMs } == true
            }
            // A filter over the fetched list rather than a write into it, the
            // same shape the dismissal store uses: marking something unwatched
            // has to put it back on the next frame, not on the next refresh.
            .filter { video -> !hideWatched || video.videoId !in watchedIds }
            // The Video feed setting. Not while one creator is selected: that
            // view is everything from one channel, live included.
            .filter { video -> feedOptions.showLive || selectedChannel != null || !video.isLive }
            .sortedWith(compareBy<VideoItem> {
                it.publishedAtMs ?: VideoItem.parseRelativeTime(it.uploadedDate) ?: Long.MIN_VALUE
            }.let { if (feedOrder == SubscriptionFeedOrder.NEWEST) it.reversed() else it })
            .toList()
    }

    // Endless feed: ask for the account feed's next page when the last
    // visible row is within five of the end, as Home does. Not while one
    // creator is selected (that list is theirs, not the feed), not in
    // oldest-first order (the end of the list is then the newest video, and
    // older pages would land above it), and not once everything loaded is
    // already older than the period filter: every further page would be
    // filtered away, leaving the trigger standing and the paging running
    // to the end of the account's history for nothing.
    val isFeedLoadingMore by viewModel.isSubscriptionFeedLoadingMore.collectAsState()
    val canPageFeed = remember(feed, selectedChannelId, feedPeriod, feedOrder) {
        val now = System.currentTimeMillis()
        val periodMs = feedPeriod.ageMs
        selectedChannelId == null && feed.isNotEmpty() &&
            feedOrder == SubscriptionFeedOrder.NEWEST &&
            (periodMs == null || feed.all { video ->
                (video.publishedAtMs ?: VideoItem.parseRelativeTime(video.uploadedDate, now))
                    ?.let { now - it <= periodMs } == true
            })
    }
    val currentCanPageFeed by rememberUpdatedState(canPageFeed)
    val isFolderMode by rememberUpdatedState(selectedFolderId != null)
    val currentFolderCanPage by rememberUpdatedState(exploreHasMore && !isExploreLoadingMore)
    LaunchedEffect(feedListState) {
        snapshotFlow {
            val info = feedListState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }.collect { (lastVisible, totalCount) ->
            if (totalCount > 0 && lastVisible >= totalCount - 5) {
                if (isFolderMode) {
                    if (currentFolderCanPage) exploreViewModel.loadMore()
                } else if (currentCanPageFeed) {
                    viewModel.loadMoreSubscriptionFeed()
                }
            }
        }
    }

    // Community posts from followed channels, scattered between the uploads.
    // Not while one creator is selected: that view is a filter on one
    // channel, and another channel's post in it would be a wrong answer.
    val feedPosts by viewModel.feedPosts.collectAsState()
    val postPhotoViewer = remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    FeedPostOverlays(viewModel, postPhotoViewer, onOpenChannel)
    FeedPostDemand(
        viewModel = viewModel,
        listState = feedListState,
        videoCount = visibleFeed.size,
        postCount = feedPosts.size,
        enabled = selectedFolderId == null && selectedChannelId == null && feedOptions.showPosts
    )

    LaunchedEffect(channels, selectedChannelId) {
        if (selectedChannelId != null && channels.none { it.channelId == selectedChannelId }) {
            selectedChannelId = null
        }
    }

    val locallyFollowedIds = remember(localSubscriptions) {
        localSubscriptions.map { it.channelId }.toSet()
    }

    // YouTube does not expose a stable ordering contract for the subscription
    // list itself. The feed does expose the thing this rail is meant to answer:
    // who uploaded most recently. Channels missing from the current feed stay
    // available after those recent creators, alphabetically.
    val recentlyUploadingChannels = remember(channels, feed) {
        val newestUploadById = mutableMapOf<String, Long>()
        val newestUploadByName = mutableMapOf<String, Long>()
        val now = System.currentTimeMillis()
        feed.forEachIndexed { index, video ->
            val uploadedAt = video.publishedAtMs
                ?: VideoItem.parseRelativeTime(video.uploadedDate, now)
                // The merged feed is already newest-first. Preserve that
                // server/feed order when an item omitted its date entirely.
                ?: (now - index)
            video.channelId?.takeIf { it.isNotBlank() }?.let { id ->
                newestUploadById[id] = maxOf(newestUploadById[id] ?: Long.MIN_VALUE, uploadedAt)
            }
            val normalizedName = video.channelName.trim().lowercase()
            if (normalizedName.isNotEmpty()) {
                newestUploadByName[normalizedName] = maxOf(
                    newestUploadByName[normalizedName] ?: Long.MIN_VALUE,
                    uploadedAt
                )
            }
        }
        channels.sortedWith(
            compareByDescending<SubscribedChannel> { channel ->
                newestUploadById[channel.channelId]
                    ?: newestUploadByName[channel.name.trim().lowercase()]
                    ?: Long.MIN_VALUE
            }.thenBy { it.name.lowercase() }
        )
    }

    // Confirmation before dropping a channel, because the gesture that opens
    // it (a long-press on an avatar) is easy to trigger by accident while
    // scrolling the rail.
    var channelToUnfollow by remember { mutableStateOf<SubscribedChannel?>(null) }

    // Options sheet (long-press on a video card), mirroring the video home feed
    // so a long-press means the same thing wherever a video card appears.
    var saveTargetVideo by remember { mutableStateOf<VideoItem?>(null) }

    fun onVideoLongPress(video: VideoItem) {
        saveTargetVideo = video
    }

    // Internal navigation: feed -> channel list. A channel itself is no longer
    // a drill-in here: it is the full channel screen, on its own route, which
    // is what makes tapping an avatar in this rail land in the same place as
    // tapping a creator's name in the player or in search.
    // Saveable for the same reason the tab index is: opening a channel from
    // this list navigates away, and coming back to the feed instead of to the
    // list you were reading is a step the user did not ask for.
    var showChannelList by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(false)
    }

    /**
     * Filter over the channel list. Held out here rather than inside the branch,
     * and saveable, so it survives opening a channel: coming back to a list that
     * had silently reset itself is the worse of the two behaviours, and
     * comparing two channels is exactly what the filter was opened for.
     */
    var channelQuery by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf("")
    }
    val focusManager = LocalFocusManager.current

    // Name first, @handle second - both sources carry a handle, so typing one
    // finds account and device-local channels alike. Ranked by score while a
    // query is running; the underlying list is already alphabetical without one.
    val matchedChannels = remember(channels, channelQuery) {
        if (channelQuery.isBlank()) {
            channels
        } else {
            channels
                .mapNotNull { channel ->
                    fuzzyScore(
                        channelQuery,
                        MatchField(channel.name, weight = 3),
                        MatchField(channel.handle.orEmpty(), weight = 2)
                    )?.let { channel to it }
                }
                .sortedByDescending { it.second }
                .map { it.first }
        }
    }

    // Re-runs when the account connects or the local list changes size, so
    // subscribing to a first channel while signed out fills the tab straight
    // away instead of leaving the empty state up until a manual refresh. The
    // ViewModel also warms this before the tab is composed; this non-forced
    // call simply covers account connection without duplicating an in-flight
    // local refresh.
    LaunchedEffect(isYouTubeConnected, localSubscriptions.size) {
        viewModel.loadSubscriptionFeed()
        viewModel.loadSubscriptions()
    }

    // Back unwinds: a running query, then the channel list. The query step is
    // deliberately not previewed - nothing leaves the screen for it, the list
    // simply widens again.
    val subscriptionsBack = {
        when {
            channelQuery.isNotBlank() -> channelQuery = ""
            else -> showChannelList = false
        }
    }
    val subscriptionsChildOpen = showChannelList
    val subscriptionsPreviewable = showChannelList && channelQuery.isBlank()

    // Animation state
    var isVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { isVisible = true }

    // Nothing followed anywhere is the only case that still blocks the tab -
    // and it offers importing as well as signing in.
    if (!isYouTubeConnected && localSubscriptions.isEmpty() && exploreLists.isEmpty()) {
        SubscriptionsEmptyWall(
            onLoginClick = onLoginClick,
            onImportClick = onManageSubscriptions,
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor)
                .windowInsetsPadding(WindowInsets.statusBars)
        )
        return
    }

    // Declared outside the `when` below so the sheets survive a drill-in or
    // back-out while one is open.
    saveTargetVideo?.let { video ->
        VideoOptionsSheetHost(
            video = video,
            viewModel = viewModel,
            onDismiss = { saveTargetVideo = null },
            onEnqueue = onEnqueueVideo?.let { enqueue -> { next -> enqueue(video, next) } },
            allowBlockChannel = selectedFolderId != null,
            onOpenChannel = onOpenChannel
        )
    }

    if (showRulesSheet) {
        ModernExploreRulesSheet(
            rules = exploreRules,
            channels = exploreChannels,
            matchingVideoCount = exploreShelves.sumOf { it.videos.size },
            initialTab = rulesSheetInitialTab,
            isOpenList = selectedFolderId != null,
            onSearchChannels = { query -> exploreViewModel.searchChannels(query) },
            onRulesChange = { updated -> exploreViewModel.updateRules(updated) },
            onResetRules = { exploreViewModel.resetRules() },
            onSaveOpenList = if (selectedFolderId != null) {
                {
                    exploreViewModel.saveToOpenList()
                    showRulesSheet = false
                }
            } else null,
            onSaveAsList = {
                showCreateFolderDialog = true
                showRulesSheet = false
            },
            onDismiss = {
                showRulesSheet = false
                if (selectedFolderId == null && !showCreateFolderDialog) {
                    exploreViewModel.resetRules()
                }
            }
        )
    }

    if (showCreateFolderDialog) {
        FolderNameDialog(
            title = stringResource(R.string.explore_save_as_list),
            confirmLabel = stringResource(R.string.explore_save),
            onConfirm = { name ->
                exploreViewModel.saveAsList(name)
                showCreateFolderDialog = false
            },
            onDismiss = {
                showCreateFolderDialog = false
                if (selectedFolderId == null) {
                    exploreViewModel.resetRules()
                }
            }
        )
    }

    folderToRename?.let { list ->
        FolderNameDialog(
            title = stringResource(R.string.explore_rename),
            initialName = list.name,
            confirmLabel = stringResource(R.string.explore_save),
            onConfirm = { name ->
                exploreViewModel.renameList(list.id, name)
                folderToRename = null
            },
            onDismiss = { folderToRename = null }
        )
    }

    folderToDelete?.let { list ->
        AlertDialog(
            onDismissRequest = { folderToDelete = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(32.dp),
            title = { Text(list.name, fontWeight = FontWeight.Bold) },
            text = {
                Text(stringResource(R.string.explore_delete) + ": ${list.name}?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        exploreViewModel.deleteList(list.id)
                        folderToDelete = null
                    }
                ) { Text(stringResource(R.string.explore_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { folderToDelete = null }) {
                    Text(stringResource(R.string.explore_cancel))
                }
            }
        )
    }

    channelToUnfollow?.let { channel ->
        AlertDialog(
            onDismissRequest = { channelToUnfollow = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(32.dp),
            title = { Text("Unfollow ${channel.name}?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.sc_unfollow_body)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.unsubscribeLocally(channel.channelId)
                    channelToUnfollow = null
                }) { Text(stringResource(R.string.unfollow)) }
            },
            dismissButton = {
                TextButton(onClick = { channelToUnfollow = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    PredictiveBackStack(
        childOpen = subscriptionsChildOpen,
        onBack = subscriptionsBack,
        previewable = subscriptionsPreviewable,
        background = {
            ExpressivePullToRefresh(
                // As above: the pull spinner covers refreshes over existing
                // videos, the skeleton covers the empty first load.
                isRefreshing = when {
                    selectedFolderId != null -> isExploreLoading && exploreShelves.isNotEmpty()
                    selectedChannelId != null -> isSelectedChannelFeedLoading && selectedChannelFeed.isNotEmpty()
                    else -> isFeedLoading && feed.isNotEmpty()
                },
                onRefresh = {
                    if (selectedFolderId != null) {
                        exploreViewModel.load(force = true)
                    } else {
                        val selected = channels.firstOrNull { it.channelId == selectedChannelId }
                        if (selected != null) {
                            viewModel.loadSelectedChannelFeed(selected)
                        } else {
                            viewModel.refreshFeedPosts()
                            viewModel.loadSubscriptionFeed(force = true)
                            viewModel.loadSubscriptions(force = true)
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    state = feedListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(backgroundColor),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        AnimatedVisibility(
                            visible = isVisible,
                            enter = fadeIn() + slideInVertically(
                                initialOffsetY = { -40 },
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 20.dp, end = 8.dp)
                                    .padding(top = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_subscriptions),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = subscriptionsSubtitle(
                                            channelCount = channels.size,
                                            localCount = localSubscriptions.size,
                                            isConnected = isYouTubeConnected
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (selectedFolderId != null) {
                                            rulesSheetInitialTab = 0
                                        } else {
                                            exploreViewModel.resetRules()
                                            rulesSheetInitialTab = 2
                                        }
                                        showRulesSheet = true
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = stringResource(R.string.explore_filters),
                                        tint = if (selectedFolderId != null) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = onManageSubscriptions) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = stringResource(R.string.sp_manage_subscriptions),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    item(key = "group-filter") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "group-all") {
                                VideoSegmentPill(
                                    label = stringResource(R.string.filter_all),
                                    selected = selectedFolderId == null,
                                    onClick = {
                                        exploreViewModel.selectList(null)
                                        viewModel.selectSubscriptionGroup(null)
                                    }
                                )
                            }
                            items(exploreLists, key = { it.id }) { folder ->
                                VideoSegmentPill(
                                    label = folder.name,
                                    selected = selectedFolderId == folder.id,
                                    onClick = {
                                        if (selectedFolderId == folder.id) {
                                            exploreViewModel.selectList(null)
                                        } else {
                                            selectedChannelId = null
                                            viewModel.clearSelectedChannelFeed()
                                            exploreViewModel.selectList(folder.id)
                                        }
                                    }
                                )
                            }
                            item(key = "group-new") {
                                SentupActionPill(
                                    label = stringResource(R.string.explore_new_list),
                                    onClick = {
                                        exploreViewModel.selectList(null)
                                        exploreViewModel.resetRules()
                                        rulesSheetInitialTab = 2
                                        showRulesSheet = true
                                    },
                                    icon = Icons.Rounded.Add
                                )
                            }
                        }
                    }

                    if (selectedFolderId != null) {
                        item(key = "folder-controls") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SentupActionPill(
                                    label = stringResource(R.string.explore_filters),
                                    onClick = {
                                        rulesSheetInitialTab = 0
                                        showRulesSheet = true
                                    },
                                    filled = false,
                                    icon = Icons.Rounded.Tune
                                )
                                if (exploreViewModel.isDirty()) {
                                    SentupActionPill(
                                        label = stringResource(R.string.explore_save),
                                        onClick = { exploreViewModel.saveToOpenList() },
                                        filled = true,
                                        icon = Icons.Rounded.Check
                                    )
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                selectedFolder?.let { folder ->
                                    IconButton(onClick = { folderToRename = folder }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = stringResource(R.string.explore_rename),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { folderToDelete = folder }) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.explore_delete),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (isExploreLoading && exploreShelves.isEmpty()) {
                            item(key = "folder-loading") {
                                SkeletonList(
                                    count = 3,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) { alpha -> VideoCardSkeleton(alpha = alpha) }
                            }
                        } else if (exploreLoadFailed && exploreShelves.isEmpty()) {
                            item(key = "folder-failed") {
                                FeedEmptyState(
                                    error = stringResource(R.string.explore_failed_title),
                                    hasChannels = true,
                                    isGroupFiltered = false,
                                    onRetry = { exploreViewModel.load(force = true) },
                                    onClearGroup = { exploreViewModel.selectList(null) },
                                    onManage = onManageSubscriptions
                                )
                            }
                        } else if (exploreShelves.isEmpty()) {
                            item(key = "folder-empty") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 40.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.explore_empty_title),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(16.dp))
                                    OutlinedButton(
                                        onClick = {
                                            rulesSheetInitialTab = 2
                                            showRulesSheet = true
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.explore_filters))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    TextButton(onClick = { exploreViewModel.selectList(null) }) {
                                        Text(stringResource(R.string.show_all_channels))
                                    }
                                }
                            }
                        } else {
                            exploreShelves.forEach { shelf ->
                                if (shelf.kind != ExploreShelfKind.WHOLE) {
                                    item(key = "folder_hdr_${shelf.id}") {
                                        SentupGroupHeader(
                                            text = folderShelfTitle(shelf),
                                            subtitle = pluralStringResource(
                                                R.plurals.explore_video_count,
                                                shelf.videos.size,
                                                shelf.videos.size
                                            ),
                                            modifier = if (shelf.kind == ExploreShelfKind.CHANNEL &&
                                                shelf.channelNavigationReference != null &&
                                                onOpenChannel != null
                                            ) {
                                                Modifier.clickable { onOpenChannel(shelf.channelNavigationReference!!) }
                                            } else Modifier
                                        )
                                    }
                                }
                                videoListItems(
                                    videos = shelf.videos,
                                    layout = listLayout,
                                    keyPrefix = "folder_${shelf.id}_"
                                ) { video, cell ->
                                    VideoCard(
                                        video = video,
                                        onClick = { onVideoClick(video) },
                                        onLongClick = { onVideoLongPress(video) },
                                        onOpenChannel = onOpenChannel,
                                        modifier = cell
                                    )
                                }
                            }
                            if (isExploreLoadingMore) {
                                item(key = "folder-loading-more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        androidx.compose.material3.LoadingIndicator(
                                            modifier = Modifier.size(36.dp),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            } else if (exploreHasMore) {
                                item(key = "folder-load-more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        OutlinedButton(onClick = { exploreViewModel.loadMore() }) {
                                            Text(stringResource(R.string.explore_load_more))
                                        }
                                    }
                                }
                            }
                        }
                    } else {

                    // "42 of 130 channels" during a device-local refresh. That
                    // refresh is one request per channel, so on a large list an
                    // indeterminate spinner reads as a hang.
                    feedProgress?.let { (done, total) ->
                        item(key = "feed-progress") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                            ) {
                                Text(
                                    text = "Checking $done of $total channels",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(6.dp))
                                LinearWavyProgressIndicator(
                                    progress = { if (total > 0) done.toFloat() / total else 0f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // Creator rail: selection filters the feed in place instead
                    // of navigating away from the uploads the user came to see.
                    if (channels.isNotEmpty()) {
                        item(key = "channel-filter") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                item(key = "all-channels") {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                selectedChannelId = null
                                                viewModel.clearSelectedChannelFeed()
                                            }
                                            .padding(4.dp)
                                            .width(64.dp)
                                    ) {
                                        Surface(
                                            modifier = Modifier.size(56.dp),
                                            shape = CircleShape,
                                            color = if (selectedChannelId == null) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = if (selectedChannelId == null) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                            else null
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Rounded.Subscriptions,
                                                    contentDescription = stringResource(R.string.cd_all_channels),
                                                    tint = if (selectedChannelId == null) MaterialTheme.colorScheme.onPrimaryContainer
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.filter_all),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selectedChannelId == null) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                items(recentlyUploadingChannels, key = { it.channelId }) { channel ->
                                    val selected = selectedChannelId == channel.channelId
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (selected) {
                                                    selectedChannelId = null
                                                    viewModel.clearSelectedChannelFeed()
                                                } else {
                                                    selectedChannelId = channel.channelId
                                                    viewModel.loadSelectedChannelFeed(channel)
                                                }
                                            }
                                            .padding(4.dp)
                                            .width(64.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            border = if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
                                            color = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.size(56.dp)
                                        ) {
                                            ChannelAvatar(channel = channel, size = 56.dp)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = channel.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "feed-controls") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box {
                                    SentupActionPill(
                                        label = feedPeriodLabel(feedPeriod),
                                        onClick = { showKindMenu = true },
                                        filled = feedPeriod != SubscriptionFeedPeriod.ALL,
                                        icon = Icons.Rounded.FilterList
                                    )
                                    DropdownMenu(expanded = showKindMenu, onDismissRequest = { showKindMenu = false }) {
                                        SubscriptionFeedPeriod.entries.forEach { period ->
                                            DropdownMenuItem(
                                                text = { Text(feedPeriodLabel(period)) },
                                                onClick = {
                                                    themePreferences.setSubscriptionFeedPeriod(period.name)
                                                    showKindMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                                // A chip rather than a menu entry, because it
                                // is a switch with two states and its own state
                                // is the answer to "where did those videos go".
                                SentupActionPill(
                                    label = stringResource(R.string.sc_hide_watched),
                                    onClick = { themePreferences.setHideWatchedInFeed(!hideWatched) },
                                    filled = hideWatched,
                                    icon = if (hideWatched) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    }
                                )
                                Box {
                                    SentupActionPill(
                                        label = feedOrderLabel(feedOrder),
                                        onClick = { showOrderMenu = true },
                                        filled = feedOrder != SubscriptionFeedOrder.NEWEST,
                                        icon = Icons.AutoMirrored.Rounded.Sort
                                    )
                                    DropdownMenu(expanded = showOrderMenu, onDismissRequest = { showOrderMenu = false }) {
                                        SubscriptionFeedOrder.entries.forEach { order ->
                                            DropdownMenuItem(
                                                text = { Text(feedOrderLabel(order)) },
                                                onClick = {
                                                    themePreferences.setSubscriptionFeedOrder(order.name)
                                                    showOrderMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isSelectedChannelFeedLoading && selectedChannelId != null) {
                        item(key = "selected-channel-loading") {
                            SkeletonList(
                                count = 3,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            ) { alpha -> VideoCardSkeleton(alpha = alpha) }
                        }
                    } else if (isFeedLoading && feed.isEmpty()) {
                        item {
                            SkeletonList(
                                count = 3,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            ) { alpha -> VideoCardSkeleton(alpha = alpha) }
                        }
                    } else if (feed.isEmpty()) {
                        item {
                            FeedEmptyState(
                                error = feedError,
                                hasChannels = channels.isNotEmpty(),
                                isGroupFiltered = false,
                                onRetry = { viewModel.loadSubscriptionFeed(force = true) },
                                onClearGroup = { viewModel.selectSubscriptionGroup(null) },
                                onManage = onManageSubscriptions
                            )
                        }
                    } else if (visibleFeed.isEmpty()) {
                        item(key = "filtered-feed-empty") {
                            FeedEmptyState(
                                error = selectedChannelFeedError ?: stringResource(R.string.sc_no_uploads_match),
                                hasChannels = true,
                                isGroupFiltered = false,
                                onRetry = {
                                    val selected = channels.firstOrNull { it.channelId == selectedChannelId }
                                    if (selected != null && selectedChannelFeedError != null) {
                                        viewModel.loadSelectedChannelFeed(selected)
                                    } else {
                                        selectedChannelId = null
                                        themePreferences.setSubscriptionFeedPeriod(
                                            SubscriptionFeedPeriod.ALL.name
                                        )
                                        viewModel.clearSelectedChannelFeed()
                                    }
                                },
                                onClearGroup = { viewModel.selectSubscriptionGroup(null) },
                                onManage = onManageSubscriptions
                            )
                        }
                    } else {
                        feedUpdatedAt?.let { at ->
                            item(key = "feed_updated") {
                                Text(
                                    text = stringResource(
                                        R.string.subs_feed_updated,
                                        android.text.format.DateUtils.getRelativeTimeSpanString(
                                            at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS
                                        ).toString()
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                                )
                            }
                        }
                        videoListItemsWithPosts(
                            videos = visibleFeed,
                            posts = if (selectedChannelId == null && feedOptions.showPosts) {
                                feedPosts
                            } else {
                                emptyList()
                            },
                            layout = listLayout,
                            post = { post ->
                                FeedPostCard(post, viewModel, onVideoClick, onOpenChannel, postPhotoViewer)
                            }
                        ) { video, cell ->
                            VideoCard(
                                video = video,
                                onClick = { onVideoClick(video) },
                                onLongClick = { onVideoLongPress(video) },
                                onOpenChannel = onOpenChannel,
                                modifier = cell
                            )
                        }
                        if (isFeedLoadingMore) {
                            item(key = "feed-loading-more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.LoadingIndicator(
                                        modifier = Modifier.size(36.dp),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                    }

                    item { Spacer(modifier = Modifier.height(32.dp)) }
                }
            }
        }
    ) { _ ->
    when {
        // Full channel list
        showChannelList -> {
            ExpressivePullToRefresh(
                // The pull spinner only ever means "refreshing what is already
                // on screen". First load is the skeleton's job below, and
                // driving both off the same flag runs two indicators at once.
                isRefreshing = isChannelsLoading && channels.isNotEmpty(),
                onRefresh = { viewModel.loadSubscriptions(force = true) },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(backgroundColor),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .padding(top = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = {
                                showChannelList = false
                                channelQuery = ""
                            }) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.cd_back),
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            Column {
                                Text(
                                    text = stringResource(R.string.cd_all_channels),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    // While filtering, the subtitle answers the
                                    // question the filter asked instead of
                                    // repeating a total the list no longer shows.
                                    text = if (channelQuery.isBlank()) {
                                        subscriptionsSubtitle(
                                            channelCount = channels.size,
                                            localCount = localSubscriptions.size,
                                            isConnected = isYouTubeConnected
                                        )
                                    } else {
                                        "${matchedChannels.size} of ${channels.size} channels"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Only once the list is long enough to be worth searching,
                    // and never while it is still loading: a field over a
                    // skeleton is a control that cannot do anything yet.
                    if (channels.size >= SEARCH_FIELD_MIN_ITEMS) {
                        item(key = "channel-search") {
                            SearchField(
                                query = channelQuery,
                                onQueryChange = { channelQuery = it },
                                placeholder = stringResource(R.string.search_channels),
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }

                    if (isChannelsLoading && channels.isEmpty()) {
                        item {
                            // A list of rows is a known shape, so it gets
                            // placeholders rather than a spinner: nothing jumps
                            // when the channels land.
                            SkeletonList(
                                count = 7,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                spacing = 8.dp
                            ) { alpha -> ChannelRowSkeleton(alpha = alpha) }
                        }
                    } else if (channels.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    stringResource(R.string.sc_none_found),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (matchedChannels.isEmpty()) {
                        item(key = "no-channel-matches") {
                            SearchEmptyState(
                                title = "No channels match \"$channelQuery\"",
                                hint = stringResource(R.string.sc_search_hint)
                            )
                        }
                    } else {
                        items(matchedChannels, key = { it.channelId }) { channel ->
                            ChannelRow(
                                channel = channel,
                                isLocal = channel.channelId in locallyFollowedIds,
                                onClick = {
                                    // The keyboard outlives the field it was
                                    // opened from, and it would sit over the
                                    // channel page this is about to open.
                                    focusManager.clearFocus()
                                    onOpenChannel?.invoke(channel.channelId)
                                },
                                onUnfollow = { channelToUnfollow = channel },
                                onBellChosen = { level -> viewModel.setChannelBell(channel, level) },
                                bellBusy = channel.channelId in bellWrites,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }

                    item { Spacer(modifier = Modifier.height(32.dp)) }
                }
            }
        }

        // Default: subscriptions feed with the channel avatar rail
        // The feed lives underneath now; this layer is empty over it,
        // and full size so every state measures the same.
        else -> Spacer(Modifier.fillMaxSize())
    }
    }
}

/**
 * Shown only when nothing is followed anywhere.
 *
 * Signing in and importing a list are offered as peers rather than one being
 * the fallback: for someone coming from NewPipe or PipePipe with a
 * subscriptions.json in Downloads, importing is the shorter path to a working
 * feed and does not involve a Google account at all.
 */
@Composable
private fun SubscriptionsEmptyWall(
    onLoginClick: () -> Unit,
    onImportClick: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Subscriptions,
                contentDescription = null,
                modifier = Modifier.size(80.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.settings_subscriptions),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.sc_empty_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(32.dp))
            Button(
                onClick = onImportClick,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Rounded.FileUpload, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.import_subscriptions))
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onLoginClick,
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Icon(Icons.Rounded.Login, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.log_in_youtube))
            }
        }
    }
}

/**
 * What an empty feed actually means, which is never just "nothing here":
 * a failed refresh, a group that filters everything out, and channels that
 * genuinely have no recent uploads are three different problems with three
 * different fixes.
 */
@Composable
private fun FeedEmptyState(
    error: String?,
    hasChannels: Boolean,
    isGroupFiltered: Boolean,
    onRetry: () -> Unit,
    onClearGroup: () -> Unit,
    onManage: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp)
    ) {
        Text(
            text = when {
                error != null -> error
                isGroupFiltered -> stringResource(R.string.sc_group_empty)
                !hasChannels -> stringResource(R.string.sc_not_following)
                else -> stringResource(R.string.sc_no_uploads)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        when {
            error != null -> OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
            isGroupFiltered -> OutlinedButton(onClick = onClearGroup) { Text(stringResource(R.string.show_all_channels)) }
            !hasChannels -> Button(onClick = onManage) { Text(stringResource(R.string.import_subscriptions)) }
        }
    }
}

/** "128 channels - 40 on this device", or just the count when there is one source. */
@Composable
private fun subscriptionsSubtitle(
    channelCount: Int,
    localCount: Int,
    isConnected: Boolean
): String = when {
    channelCount == 0 -> stringResource(R.string.sc_latest_from_channels)
    localCount == 0 -> pluralStringResource(R.plurals.n_channels, channelCount, channelCount)
    !isConnected || localCount == channelCount -> stringResource(R.string.sc_on_device, channelCount)
    else -> stringResource(R.string.sc_channels_on_device, channelCount, localCount)
}

@Composable
private fun ChannelRow(
    channel: SubscribedChannel,
    onClick: () -> Unit,
    /** The account bell; drawn only when [channel] carries one. */
    onBellChosen: (com.sentup.android.data.BellLevel) -> Unit,
    bellBusy: Boolean,
    modifier: Modifier = Modifier,
    isLocal: Boolean = false,
    onUnfollow: (() -> Unit)? = null
) {
    Surface(
        // Clip before the click handler so the ripple follows the card's corners
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ChannelAvatar(channel = channel, size = 48.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (channel.subscriberCountText != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = channel.subscriberCountText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // The account bell is the one account write a row offers: it is
            // cheap to undo and this list is where many are set at once.
            channel.bell?.let { bell ->
                com.sentup.android.ui.channel.ChannelBellButton(
                    bell = bell,
                    channelName = channel.name,
                    onLevelChosen = onBellChosen,
                    busy = bellBusy,
                    size = 40.dp
                )
            }
            // Unfollow only appears for device-followed channels: dropping an
            // account subscription is a write to the user's Google account,
            // which belongs behind the channel page, not a list row.
            if (isLocal && onUnfollow != null) {
                IconButton(onClick = onUnfollow) {
                    Icon(
                        imageVector = Icons.Rounded.PersonRemove,
                        contentDescription = "Unfollow ${channel.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelAvatar(channel: SubscribedChannel, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        if (channel.avatarUrl != null) {
            AsyncImage(
                model = channel.avatarUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = channel.name.take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun feedPeriodLabel(period: SubscriptionFeedPeriod): String = when (period) {
    SubscriptionFeedPeriod.ALL -> stringResource(R.string.sc_any_time)
    SubscriptionFeedPeriod.TODAY -> stringResource(R.string.sc_today)
    SubscriptionFeedPeriod.THIS_WEEK -> stringResource(R.string.sc_this_week)
}

@Composable
private fun feedOrderLabel(order: SubscriptionFeedOrder): String = when (order) {
    SubscriptionFeedOrder.NEWEST -> stringResource(R.string.sc_newest_first)
    SubscriptionFeedOrder.OLDEST -> stringResource(R.string.sc_oldest_first)
}

@Composable
private fun folderShelfTitle(shelf: ExploreShelf): String = when (shelf.kind) {
    ExploreShelfKind.WHOLE -> stringResource(R.string.explore_shelf_default)
    ExploreShelfKind.CHANNEL -> shelf.channelName ?: stringResource(R.string.explore_shelf_unknown_channel)
    ExploreShelfKind.DURATION -> when (shelf.band) {
        ExploreLength.SHORT -> stringResource(R.string.explore_length_short)
        ExploreLength.MEDIUM -> stringResource(R.string.explore_length_medium)
        ExploreLength.LONG -> stringResource(R.string.explore_length_long)
        ExploreLength.ANY, null -> stringResource(R.string.explore_shelf_other_length)
    }
    ExploreShelfKind.FRESHNESS -> when (shelf.age) {
        ExploreFreshness.TODAY -> stringResource(R.string.explore_age_today)
        ExploreFreshness.WEEK -> stringResource(R.string.explore_age_week)
        ExploreFreshness.MONTH -> stringResource(R.string.explore_age_month)
        ExploreFreshness.QUARTER -> stringResource(R.string.explore_age_quarter)
        ExploreFreshness.ANY, null -> stringResource(R.string.explore_age_older)
    }
}

@Composable
private fun FolderNameDialog(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val clean = name.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(32.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.explore_list_name)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (clean.isNotEmpty()) onConfirm(clean)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = clean.isNotEmpty(),
                onClick = { onConfirm(clean) }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.explore_cancel))
            }
        }
    )
}
