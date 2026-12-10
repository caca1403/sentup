package com.sentup.android.ui.explore

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sentup.android.data.ExploreEngine
import com.sentup.android.data.ExploreFreshness
import com.sentup.android.data.ExploreGrouping
import com.sentup.android.data.ExploreLength
import com.sentup.android.data.ExploreList
import com.sentup.android.data.ExploreListsRepository
import com.sentup.android.data.ExplorePreset
import com.sentup.android.data.ExploreRules
import com.sentup.android.data.ExploreShelf
import com.sentup.android.data.ExploreShelfKind
import com.sentup.android.data.ExploreSort
import com.sentup.android.data.ExploreSource
import com.sentup.android.data.LocalSubscription
import com.sentup.android.data.LocalSubscriptionsRepository
import com.sentup.android.data.LocalVideoPlaylistsRepository
import com.sentup.android.data.NotInterestedRepository
import com.sentup.android.data.ProfileManager
import com.sentup.android.data.SessionManager
import com.sentup.android.data.SubscriptionFeedCache
import com.sentup.android.data.VideoHistoryRepository
import com.sentup.android.data.VideoItem
import com.sentup.android.data.YouTubeRateLimit
import com.sentup.android.data.YouTubeRepository
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The Explore tab: saved lists, the rules on screen, and the shelves they
 * produce.
 *
 * **It owns rules and shelves; it does not own the feeds.** Candidates come
 * from sources the app already holds, or that it can name with a single
 * request. The subscriptions half is read out of [SubscriptionFeedCache]
 * rather than fetched again: `HomeViewModel.observeSubscriptionFeedWarmup`
 * already fills that cache from app start, independently of which tab is open,
 * so re-running a per-channel fan-out here would double the most expensive
 * thing this app does for its signed-out half. A cache miss falls back to one
 * account browse when signed in, and to nothing otherwise - which the
 * interface words as "nothing to show yet", not as a failure.
 *
 * **Editing a rule is not a fetch.** Everything the engine needs is in memory
 * by the time a rule can be changed, so a grouping or a length band re-answers
 * on the next frame. Only a rule that *adds a source* asks for one.
 */
class ExploreViewModel(application: Application) : AndroidViewModel(application) {

    private val app get() = getApplication<Application>()

    private val listsRepository = ExploreListsRepository(application)
    private val youtubeRepository = YouTubeRepository(application)
    private val sessionManager = SessionManager(application)
    private val videoHistoryRepository = VideoHistoryRepository(application)
    private val localVideoPlaylists = LocalVideoPlaylistsRepository(application)
    private val localSubscriptions = LocalSubscriptionsRepository(application)
    private val notInterested = NotInterestedRepository(application)
    private val subscriptionFeedCache = SubscriptionFeedCache(application)

    val lists: StateFlow<List<ExploreList>> = listsRepository.lists
    val selectedListId: StateFlow<String?> = listsRepository.selectedListId

    /** The rules on screen, which are not necessarily a saved list's yet. */
    private val _rules = MutableStateFlow(DEFAULT_RULES)
    val rules: StateFlow<ExploreRules> = _rules.asStateFlow()

    /**
     * What each gathered source produced, keyed by source.
     *
     * Per source rather than one merged list, because a rule can turn a source
     * off: with a single merged list there is nothing to say which videos came
     * from where, so unchecking a source would filter nothing and its videos
     * would stay on screen for ever.
     */
    private val candidatesBySource = mutableMapOf<ExploreSource, List<VideoItem>>()
    private val candidatesByChannel = mutableMapOf<String, List<VideoItem>>()
    private val channelCursors = mutableMapOf<String, ChannelCursor>()
    private val resolvedExternalChannels = mutableMapOf<String, LocalSubscription>()
    private val resolvedChannelAliases = mutableMapOf<String, String>()
    private var subscriptionsContinuation: String? = null
    private var extraPerShelf: Int = 0
    private var activeLoadRules: ExploreRules? = null
    private var loadMoreJob: Job? = null
    private var pagingExhausted: Boolean = false

    /** The profile's watch history as a set, read beside the candidates so the
     *  rebuild that follows never has to touch the store from composition. */
    private val _watchedIds = MutableStateFlow<Set<String>>(emptySet())

    private val _shelves = MutableStateFlow<List<ExploreShelf>>(emptyList())
    val shelves: StateFlow<List<ExploreShelf>> = _shelves.asStateFlow()

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

    /**
     * Real YouTube discovery, independent of the user's own sources: even an
     * empty subscriptions page opens on something alive. Rendered as ordinary
     * WHOLE shelves, so play-all, long-press and channel taps behave exactly
     * as they do everywhere else on this page.
     */
    private val _discover = MutableStateFlow<List<ExploreShelf>>(emptyList())
    val discover: StateFlow<List<ExploreShelf>> = _discover.asStateFlow()
    private var discoverLoading = false

    fun loadDiscovery() {
        if (discoverLoading || _discover.value.isNotEmpty()) return
        discoverLoading = true
        viewModelScope.launch {
            val page = runCatching { youtubeRepository.getTrendingVideos() }.getOrNull()
            _discover.value = page?.videos?.takeIf { it.isNotEmpty() }?.let { vids ->
                listOf(ExploreShelf("discover_trending", ExploreShelfKind.WHOLE, vids.take(24)))
            }.orEmpty()
            discoverLoading = false
        }
    }

    /**
     * Every channel the picker may offer, newest first, so the user selects
     * channels by tapping them instead of typing ids into a comma list.
     *
     * The device-local follows are the store that can be read without a
     * request; the signed-in account's own subscriptions are added from the
     * same cache the feed is built from, so the two halves cannot disagree.
     */
    private val _channels = MutableStateFlow<List<LocalSubscription>>(emptyList())
    val channels: StateFlow<List<LocalSubscription>> = _channels.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /**
     * Set when a load failed. A flag rather than the message, because the text
     * would be a raw exception string and the interface has nothing useful to
     * do with one - the shelf it already has is kept, and the user is offered
     * a retry.
     */
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    /** True once a load has finished, so an empty result can be told apart
     *  from a pending one - the same distinction the video Home feed keeps. */
    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _isSignedIn = MutableStateFlow(sessionManager.isLoggedIn())

    /** Whether an account is available: the Liked source and the account
     *  browse both need one, and the interface says so rather than failing. */
    val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    /** Whether this profile has anything at all an Explore list could draw on,
     *  so an empty screen can tell "nothing matched" from "nothing to match". */
    private val _hasAnySource = MutableStateFlow(false)
    val hasAnySource: StateFlow<Boolean> = _hasAnySource.asStateFlow()

    /** Sources already gathered, so editing a rule only fetches what it adds. */
    private val gathered = mutableSetOf<ExploreSource>()
    private var loadJob: Job? = null

    /**
     * Rotated per load so a shuffle genuinely reorders on a refresh while
     * staying put while the tab sits still. A list that reshuffles itself on
     * every recomposition is not a list anybody can find anything in - and
     * neither is one that reshuffles because a switch was toggled, which is why
     * this is turned by [load] and not by [rebuild].
     */
    private var shuffleSeed = 0L

    private fun rotateShuffle() {
        shuffleSeed += 1
    }

    /**
     * The picker's list, rebuilt from the device-local follows plus whatever
     * the account feed is holding. A name remembered by the candidates is
     * better than a bare id, so the feed wins where the two disagree.
     */
    private var accountPickerChannels: List<LocalSubscription> = emptyList()

    private fun publishChannels() {
        val byName = mutableMapOf<String, LocalSubscription>()
        listsRepository.getChannelMetadata().values.forEach { saved ->
            byName[saved.channelId] = saved
        }
        resolvedExternalChannels.values.forEach { ext ->
            byName[ext.channelId] = ext
        }
        accountPickerChannels.forEach { acc ->
            byName[acc.channelId] = acc
        }
        subscriptionFeedCache.read()?.videos?.forEach { video ->
            val id = video.channelId
            if (!id.isNullOrBlank()) {
                byName[id] = LocalSubscription(
                    channelId = id,
                    name = video.channelName,
                    avatarUrl = video.channelIconUrl
                )
            }
        }
        (candidatesBySource.values.flatten() + candidatesByChannel.values.flatten()).forEach { video ->
            val id = video.channelId
            if (!id.isNullOrBlank() && id !in byName) {
                byName[id] = LocalSubscription(
                    channelId = id,
                    name = video.channelName.ifBlank { id },
                    avatarUrl = video.channelIconUrl
                )
            }
        }
        localSubscriptions.getAll().forEach { local ->
            val seen = byName[local.channelId]
            byName[local.channelId] = local.copy(
                // Keep the account's avatar and handle when only it has them.
                avatarUrl = local.avatarUrl ?: seen?.avatarUrl,
                handle = local.handle ?: seen?.handle
            )
        }
        _channels.value = byName.values.sortedBy { it.name.lowercase() }
    }

    suspend fun searchChannels(query: String): List<LocalSubscription> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()
        return runCatching {
            youtubeRepository.searchChannels(trimmed).map { ch ->
                LocalSubscription(
                    channelId = ch.channelId,
                    name = ch.name.ifBlank { ch.channelId },
                    avatarUrl = ch.avatarUrl,
                    handle = ch.handle
                )
            }
        }.getOrDefault(emptyList())
            .onEach { sub ->
                resolvedExternalChannels[sub.channelId] = sub
            }
            .also {
                if (it.isNotEmpty()) {
                    listsRepository.rememberChannelMetadata(it)
                    publishChannels()
                }
            }
    }

    init {
        publishChannels()
        if (sessionManager.isLoggedIn()) {
            viewModelScope.launch {
                val remote = runCatching { youtubeRepository.getSubscribedChannels() }
                    .getOrDefault(emptyList())
                if (remote.isNotEmpty()) {
                    accountPickerChannels = remote.map { ch ->
                        LocalSubscription(
                            channelId = ch.channelId,
                            name = ch.name.ifBlank { ch.channelId },
                            avatarUrl = ch.avatarUrl,
                            handle = ch.handle
                        )
                    }
                    publishChannels()
                }
            }
        }
        _rules.value = listsRepository.find(listsRepository.selectedListId.value)?.rules ?: DEFAULT_RULES
        viewModelScope.launch {
            listsRepository.selectedListId
                .drop(1)
                .collect { selectedId ->
                    val targetRules = listsRepository.find(selectedId)?.rules ?: DEFAULT_RULES
                    if (targetRules != _rules.value || hasActiveView(targetRules) != _shelves.value.isNotEmpty()) {
                        loadMoreJob?.cancel()
                        _isLoadingMore.value = false
                        pagingExhausted = false
                        extraPerShelf = 0
                        _rules.value = targetRules
                        load()
                    }
                }
        }
        viewModelScope.launch {
            listsRepository.lists
                .drop(1)
                .collect { updatedLists ->
                    val openId = listsRepository.selectedListId.value ?: return@collect
                    val openList = updatedLists.firstOrNull { it.id == openId }
                    if (openList == null) {
                        extraPerShelf = 0
                        _rules.value = DEFAULT_RULES
                        load()
                    } else if (openList.rules != _rules.value) {
                        extraPerShelf = 0
                        _rules.value = openList.rules
                        load()
                    }
                }
        }
        viewModelScope.launch {
            ProfileManager(app).activeProfileId
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    // History and the account feed are profile-scoped, so the
                    // shelves have to be answered again for whoever is signed
                    // in now rather than showing the last profile's videos.
                    _isSignedIn.value = sessionManager.isLoggedIn()
                    gathered.clear()
                    // The candidates are the previous profile's videos; leaving
                    // them would show them under the new identity until the
                    // refetch landed.
                    candidatesBySource.clear()
                    subscriptionsContinuation = null
                    extraPerShelf = 0
                    pagingExhausted = false
                    loadMoreJob?.cancel()
                    _isLoadingMore.value = false
                    load(force = true)
                }
        }
    }

    private fun hasActiveView(rules: ExploreRules = _rules.value): Boolean =
        listsRepository.selectedListId.value != null || rules != DEFAULT_RULES

    private fun canonicalChannelId(raw: String): String =
        resolvedChannelAliases[raw.trim()] ?: raw.trim()

    private fun wantsAllTimeHistory(rules: ExploreRules): Boolean =
        rules.freshness == ExploreFreshness.ANY ||
            rules.sort == ExploreSort.MOST_VIEWED ||
            rules.sort == ExploreSort.OLDEST

    private fun missingChannelFetches(rules: ExploreRules): Boolean {
        if (rules.channelIds.isEmpty()) return false
        val wantsAllTime = wantsAllTimeHistory(rules)
        return rules.channelIds.any { raw ->
            val id = canonicalChannelId(raw)
            if (id !in candidatesByChannel) return@any true
            if (!wantsAllTime) return@any false
            val cursor = channelCursors[id] ?: return@any false
            (rules.sort == ExploreSort.OLDEST && !cursor.oldestFetched && cursor.oldestToken != null) ||
                (!cursor.popularFetched && cursor.popularToken != null)
        }
    }

    /**
     * Answer the current rules.
     *
     * Three paths: everything the rules name is already gathered, so the
     * shelves are re-answered from memory with no coroutine and no spinner;
     * something local is missing, so it is read off the device in the
     * background without the spinner either; otherwise a load starts and
     * [gather] fetches what the network is needed for.
     */
    fun load(force: Boolean = false) {
        val active = _rules.value
        loadMoreJob?.cancel()
        _isLoadingMore.value = false
        pagingExhausted = false
        if (force) {
            extraPerShelf = 0
        }
        if (loadJob?.isActive == true) {
            if (!force && activeLoadRules == active) return
            loadJob?.cancel()
        }
        if (!hasActiveView(active)) {
            _shelves.value = emptyList()
            _hasMore.value = false
            _hasLoaded.value = true
            _isLoading.value = false
            return
        }
        activeLoadRules = active
        publishChannels()
        val missingSources = active.sources.filterNot { it in gathered }.toSet()
        val needChannels = active.channelIds.isNotEmpty() && (force || missingChannelFetches(active))
        if (!force && missingSources.isEmpty() && !needChannels) {
            rebuild()
            return
        }
        if (!force && !needChannels && missingSources.none { it.needsNetwork }) {
            loadJob = viewModelScope.launch {
                readLocal(missingSources)
                rotateShuffle()
                rebuild()
                _hasLoaded.value = true
            }
            return
        }
        loadJob = viewModelScope.launch {
            rotateShuffle()
            _isLoading.value = true
            _loadFailed.value = false
            try {
                gather(active, force)
                rebuild()
                _hasLoaded.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _loadFailed.value = true
                _hasLoaded.value = true
            } finally {
                _isLoading.value = false
            }
        }
    }

    /**
     * Open [listId], or clear the screen when it is null.
     *
     * The selection is written to the store rather than kept here, so returning
     * to the tab lands on the list that was open - the same "coming back is not
     * a reset" rule the Home feed follows. Null shows nothing: the tab is
     * user-created only, and there is no built-in list to fall back to.
     */
    fun selectList(listId: String?) {
        loadMoreJob?.cancel()
        _isLoadingMore.value = false
        pagingExhausted = false
        extraPerShelf = 0
        listsRepository.select(listId)
        _rules.value = listsRepository.find(listId)?.rules ?: DEFAULT_RULES
        load()
    }

    /**
     * Apply edited rules.
     *
     * A source or external channel added here is gathered before the shelves are
     * rebuilt, so picking unsubscribed channels or changing to All Time answers
     * right away without leaving the tab.
     */
    fun updateRules(rules: ExploreRules) {
        val old = _rules.value
        if (rules.channelIds != old.channelIds || rules.sources != old.sources) {
            extraPerShelf = 0
        }
        loadMoreJob?.cancel()
        _isLoadingMore.value = false
        pagingExhausted = false
        if (rules.channelIds.isNotEmpty()) {
            val metaToSave = rules.channelIds.mapNotNull { id ->
                _channels.value.firstOrNull { it.channelId == id } ?: resolvedExternalChannels[id]
            }
            if (metaToSave.isNotEmpty()) listsRepository.rememberChannelMetadata(metaToSave)
        }
        _rules.value = rules
        val needSources = rules.sources.any { it !in gathered }
        val needChannels = missingChannelFetches(rules)
        if (needSources || needChannels) load() else rebuild()
    }

    /** Back to the rules the tab opens with. */
    fun resetRules() {
        loadMoreJob?.cancel()
        _isLoadingMore.value = false
        pagingExhausted = false
        extraPerShelf = 0
        _rules.value = DEFAULT_RULES
        rebuild()
    }

    /** Whether the on-screen rules differ from what the open list stores. */
    fun isDirty(): Boolean {
        val openId = listsRepository.selectedListId.value
            ?: return _rules.value != DEFAULT_RULES
        return listsRepository.find(openId)?.rules != _rules.value
    }

    fun saveAsList(name: String) {
        val rules = _rules.value
        viewModelScope.launch {
            listsRepository.saveAsList(name, rules)
            // Saving selects the new list, and only a load turns it into
            // shelves: with the default view gone, this is the moment the
            // screen fills for a list built from an empty tab.
            load()
        }
    }

    /**
     * A new list holding the tab's own default rules, which becomes the open
     * one.
     *
     * Distinct from [saveAsList] on purpose: that one stores what is on screen,
     * and a user asking for "a new list" has not asked to keep whatever filters
     * happened to be set when they pressed the button.
     */
    fun newList(name: String) {
        viewModelScope.launch {
            listsRepository.saveAsList(name, DEFAULT_RULES)
            _rules.value = DEFAULT_RULES
            load()
        }
    }

    fun createFromPreset(preset: ExplorePreset, name: String) {
        viewModelScope.launch {
            val id = listsRepository.createFromPreset(preset, name)
            // The opened list's rules are the preset's, not whatever the editor
            // happened to be holding: the chips and isDirty read them from
            // here, so a fresh list must not arrive already marked as edited.
            id?.let { listId ->
                listsRepository.find(listId)?.rules?.let { _rules.value = it }
            }
            load()
        }
    }

    /** Write the on-screen rules back into the open list. */
    fun saveToOpenList() {
        val id = listsRepository.selectedListId.value ?: return
        val rules = _rules.value
        viewModelScope.launch { listsRepository.updateRules(id, rules) }
    }

    fun deleteList(listId: String) {
        val wasOpen = listsRepository.selectedListId.value == listId
        viewModelScope.launch {
            listsRepository.delete(listId)
            // Only the list that was on screen can take the screen's rules with
            // it; deleting another one must leave what is being read alone.
            if (wasOpen) _rules.value = DEFAULT_RULES
            load()
        }
    }

    fun renameList(listId: String, name: String) {
        viewModelScope.launch { listsRepository.rename(listId, name) }
    }

    fun duplicateList(listId: String, name: String) {
        viewModelScope.launch { listsRepository.duplicate(listId, name) }
    }

    fun setPinned(listId: String, pinned: Boolean) {
        viewModelScope.launch { listsRepository.setPinned(listId, pinned) }
    }

    // ---------------- Sources ----------------

    /** Whether reading this source costs a request. */
    private val ExploreSource.needsNetwork: Boolean
        get() = this == ExploreSource.SUBSCRIPTIONS || this == ExploreSource.LIKED

    /**
     * Read the sources in [wanted] into the candidates.
     *
     * The result is deduplicated here rather than in the engine, so a video
     * reached from two sources is one candidate and the copy that arrived
     * first is the one kept - which is the copy most likely to carry a channel
     * id, the field grouping needs.
     */
    private suspend fun gather(rules: ExploreRules, force: Boolean) {
        for (source in rules.sources) {
            if (!force && source in gathered) continue
            candidatesBySource[source] = readSource(source, force)
            gathered += source
        }
        gatherChannels(rules, force)
        refreshWatchedIds()
        _hasAnySource.value = hasAnythingToDrawFrom()
    }

    private suspend fun gatherChannels(rules: ExploreRules, force: Boolean) {
        if (rules.channelIds.isEmpty()) return
        val wantsAllTime = wantsAllTimeHistory(rules)
        val semaphore = Semaphore(4)
        val outcomes = coroutineScope {
            rules.channelIds.mapNotNull { raw ->
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        var canonicalId = resolvedChannelAliases[trimmed] ?: trimmed
                        var known = _channels.value.firstOrNull { it.channelId == canonicalId }
                            ?: resolvedExternalChannels[canonicalId]
                        if (!canonicalId.startsWith("UC")) {
                            val found = runCatching {
                                youtubeRepository.searchChannels(trimmed).firstOrNull()
                            }.getOrNull()
                            if (found != null) {
                                canonicalId = found.channelId
                                known = LocalSubscription(
                                    channelId = found.channelId,
                                    name = found.name.ifBlank { found.channelId },
                                    avatarUrl = found.avatarUrl,
                                    handle = found.handle
                                )
                            }
                        } else if (known == null || known.name == canonicalId) {
                            val profile = runCatching {
                                youtubeRepository.getChannelProfile(canonicalId)
                            }.getOrNull()
                            if (profile != null) {
                                known = LocalSubscription(
                                    channelId = profile.channelId,
                                    name = profile.name.ifBlank { profile.channelId },
                                    avatarUrl = profile.avatarUrl ?: known?.avatarUrl,
                                    handle = profile.handle ?: known?.handle
                                )
                            }
                        }
                        if (!canonicalId.startsWith("UC")) return@withPermit null

                        val cached = if (force) null else candidatesByChannel[canonicalId]
                        val prevCursor = if (force) null else channelCursors[canonicalId]
                        val collected = ArrayList<VideoItem>()
                        var cursor = prevCursor ?: ChannelCursor()
                        var replace = cached == null

                        if (cached == null) {
                            val page1 = youtubeRepository.getChannelExploreVideosPage(
                                channelId = canonicalId,
                                channelName = known?.name,
                                channelAvatarUrl = known?.avatarUrl,
                                continuationToken = null
                            )
                            collected.addAll(page1.videos)
                            cursor = ChannelCursor(
                                latestNext = page1.nextToken,
                                popularToken = page1.popularToken,
                                oldestToken = page1.oldestToken
                            )
                        }

                        if (wantsAllTime && !YouTubeRateLimit.isHeld()) {
                            if (rules.sort == ExploreSort.OLDEST && !cursor.oldestFetched && cursor.oldestToken != null) {
                                val oldestPage = youtubeRepository.getChannelExploreVideosPage(
                                    channelId = canonicalId,
                                    channelName = known?.name,
                                    channelAvatarUrl = known?.avatarUrl,
                                    continuationToken = cursor.oldestToken
                                )
                                collected.addAll(oldestPage.videos)
                                cursor = cursor.copy(
                                    oldestFetched = true,
                                    oldestNext = oldestPage.nextToken
                                )
                            } else if (!cursor.popularFetched && cursor.popularToken != null) {
                                val popularPage = youtubeRepository.getChannelExploreVideosPage(
                                    channelId = canonicalId,
                                    channelName = known?.name,
                                    channelAvatarUrl = known?.avatarUrl,
                                    continuationToken = cursor.popularToken
                                )
                                collected.addAll(popularPage.videos)
                                cursor = cursor.copy(
                                    popularFetched = true,
                                    popularNext = popularPage.nextToken
                                )
                            } else if (cached == null && cursor.latestNext != null) {
                                val page2 = youtubeRepository.getChannelExploreVideosPage(
                                    channelId = canonicalId,
                                    channelName = known?.name,
                                    channelAvatarUrl = known?.avatarUrl,
                                    continuationToken = cursor.latestNext
                                )
                                collected.addAll(page2.videos)
                                cursor = cursor.copy(latestNext = page2.nextToken)
                            }
                        }

                        ChannelFetchOutcome(
                            rawKey = trimmed,
                            canonicalId = canonicalId,
                            profile = known,
                            videos = collected,
                            cursor = cursor,
                            replaceExisting = replace
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }

        outcomes.forEach { out ->
            resolvedChannelAliases[out.rawKey] = out.canonicalId
            out.profile?.let {
                resolvedExternalChannels[out.canonicalId] = it
                listsRepository.rememberChannelMetadata(it)
            }
            val merged = if (out.replaceExisting) {
                out.videos.distinctBy { it.videoId }
            } else {
                (candidatesByChannel[out.canonicalId].orEmpty() + out.videos).distinctBy { it.videoId }
            }
            candidatesByChannel[out.canonicalId] = merged
            channelCursors[out.canonicalId] = out.cursor
        }
        val currentRules = _rules.value
        if (currentRules.channelIds.any { it.trim() != canonicalChannelId(it) }) {
            val normalized = currentRules.channelIds.map { canonicalChannelId(it) }.distinct()
            if (normalized != currentRules.channelIds) {
                _rules.value = currentRules.copy(channelIds = normalized)
            }
        }
        if (outcomes.isNotEmpty()) publishChannels()
    }

    /** Load additional pages across selected channels or subscription feed. */
    fun loadMore() {
        if (_isLoadingMore.value || _isLoading.value || !_hasMore.value) return
        val rules = _rules.value
        val previousShown = _shelves.value.sumOf { it.videos.size }
        val previousPoolSize = candidatesByChannel.values.sumOf { it.size } + candidatesBySource.values.sumOf { it.size }
        _isLoadingMore.value = true
        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            try {
                extraPerShelf += 24
                if (rules.channelIds.isNotEmpty()) {
                    val semaphore = Semaphore(4)
                    val updates = coroutineScope {
                        rules.channelIds.map { raw -> canonicalChannelId(raw) }
                            .distinct()
                            .filter { it.startsWith("UC") }
                            .mapNotNull { ucId ->
                                val cursor = channelCursors[ucId] ?: return@mapNotNull null
                                val tokenPick = pickNextChannelToken(cursor, rules.sort) ?: return@mapNotNull null
                                async(Dispatchers.IO) {
                                    semaphore.withPermit {
                                        val known = _channels.value.firstOrNull { it.channelId == ucId }
                                            ?: resolvedExternalChannels[ucId]
                                        val page = youtubeRepository.getChannelExploreVideosPage(
                                            channelId = ucId,
                                            channelName = known?.name,
                                            channelAvatarUrl = known?.avatarUrl,
                                            continuationToken = tokenPick.second
                                        )
                                        val nextCursor = applyConsumedChannelToken(
                                            cursor = cursor,
                                            slot = tokenPick.first,
                                            nextToken = page.nextToken
                                        )
                                        Triple(ucId, page.videos, nextCursor)
                                    }
                                }
                            }.awaitAll()
                    }
                    updates.forEach { (ucId, moreVideos, nextCursor) ->
                        candidatesByChannel[ucId] =
                            (candidatesByChannel[ucId].orEmpty() + moreVideos).distinctBy { it.videoId }
                        channelCursors[ucId] = nextCursor
                    }
                } else if (ExploreSource.SUBSCRIPTIONS in rules.sources) {
                    val token = subscriptionsContinuation
                    if (!token.isNullOrBlank()) {
                        val nextPage = withContext(Dispatchers.IO) {
                            youtubeRepository.getVideoFeedContinuation(token)
                        }
                        subscriptionsContinuation = nextPage.continuation?.takeUnless { it == token }
                        if (nextPage.videos.isNotEmpty()) {
                            candidatesBySource[ExploreSource.SUBSCRIPTIONS] =
                                (candidatesBySource[ExploreSource.SUBSCRIPTIONS].orEmpty() + nextPage.videos)
                                    .distinctBy { it.videoId }
                        }
                    }
                }
                rebuild()
                val nextShown = _shelves.value.sumOf { it.videos.size }
                val nextPoolSize = candidatesByChannel.values.sumOf { it.size } + candidatesBySource.values.sumOf { it.size }
                if (nextShown <= previousShown && nextPoolSize <= previousPoolSize) {
                    pagingExhausted = true
                    _hasMore.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                rebuild()
            } finally {
                _isLoadingMore.value = false
            }
        }
    }

    private enum class ChannelTokenSlot { LATEST, POPULAR_FIRST, POPULAR_NEXT, OLDEST_FIRST, OLDEST_NEXT }

    private fun pickNextChannelToken(
        cursor: ChannelCursor,
        sort: ExploreSort
    ): Pair<ChannelTokenSlot, String>? {
        val candidates: List<Pair<ChannelTokenSlot, String?>> = when (sort) {
            ExploreSort.OLDEST -> listOf(
                ChannelTokenSlot.OLDEST_FIRST to (if (!cursor.oldestFetched) cursor.oldestToken else null),
                ChannelTokenSlot.OLDEST_NEXT to cursor.oldestNext,
                ChannelTokenSlot.LATEST to cursor.latestNext,
                ChannelTokenSlot.POPULAR_FIRST to (if (!cursor.popularFetched) cursor.popularToken else null),
                ChannelTokenSlot.POPULAR_NEXT to cursor.popularNext
            )
            ExploreSort.MOST_VIEWED -> listOf(
                ChannelTokenSlot.POPULAR_FIRST to (if (!cursor.popularFetched) cursor.popularToken else null),
                ChannelTokenSlot.POPULAR_NEXT to cursor.popularNext,
                ChannelTokenSlot.LATEST to cursor.latestNext,
                ChannelTokenSlot.OLDEST_FIRST to (if (!cursor.oldestFetched) cursor.oldestToken else null),
                ChannelTokenSlot.OLDEST_NEXT to cursor.oldestNext
            )
            else -> listOf(
                ChannelTokenSlot.LATEST to cursor.latestNext,
                ChannelTokenSlot.POPULAR_FIRST to (if (!cursor.popularFetched) cursor.popularToken else null),
                ChannelTokenSlot.POPULAR_NEXT to cursor.popularNext,
                ChannelTokenSlot.OLDEST_FIRST to (if (!cursor.oldestFetched) cursor.oldestToken else null),
                ChannelTokenSlot.OLDEST_NEXT to cursor.oldestNext
            )
        }
        for ((slot, token) in candidates) {
            if (!token.isNullOrBlank()) return slot to token
        }
        return null
    }

    private fun applyConsumedChannelToken(
        cursor: ChannelCursor,
        slot: ChannelTokenSlot,
        nextToken: String?
    ): ChannelCursor = when (slot) {
        ChannelTokenSlot.LATEST -> cursor.copy(latestNext = nextToken)
        ChannelTokenSlot.POPULAR_FIRST -> cursor.copy(popularFetched = true, popularNext = nextToken)
        ChannelTokenSlot.POPULAR_NEXT -> cursor.copy(popularNext = nextToken)
        ChannelTokenSlot.OLDEST_FIRST -> cursor.copy(oldestFetched = true, oldestNext = nextToken)
        ChannelTokenSlot.OLDEST_NEXT -> cursor.copy(oldestNext = nextToken)
    }

    private data class ChannelCursor(
        val latestNext: String? = null,
        val popularToken: String? = null,
        val oldestToken: String? = null,
        val popularNext: String? = null,
        val oldestNext: String? = null,
        val popularFetched: Boolean = false,
        val oldestFetched: Boolean = false
    ) {
        fun hasAnyRemaining(): Boolean =
            latestNext != null ||
                (!popularFetched && popularToken != null) ||
                popularNext != null ||
                (!oldestFetched && oldestToken != null) ||
                oldestNext != null
    }

    private data class ChannelFetchOutcome(
        val rawKey: String,
        val canonicalId: String,
        val profile: LocalSubscription?,
        val videos: List<VideoItem>,
        val cursor: ChannelCursor,
        val replaceExisting: Boolean
    )

    /**
     * The local-only half of [gather], for a rule change that added nothing but
     * a source this device can answer by itself. Runs on IO like the rest.
     */
    private suspend fun readLocal(wanted: Set<ExploreSource>) {
        for (source in wanted) {
            // Never reached for the network sources: [load] only takes this path
            // when nothing missing costs a request.
            candidatesBySource[source] = when (source) {
                ExploreSource.SUBSCRIPTIONS, ExploreSource.LIKED -> emptyList()
                ExploreSource.HISTORY -> historyOnce()
                ExploreSource.DEVICE_PLAYLISTS -> localVideoPlaylists.playlists.value
                    .flatMap { it.videos }
            }
            gathered += source
        }
        refreshWatchedIds()
        _hasAnySource.value = hasAnythingToDrawFrom()
    }

    /** The profile's watch history, read once per pass. */
    private suspend fun historyOnce(): List<VideoItem> =
        withContext(Dispatchers.IO) { videoHistoryRepository.getHistory() }

    private suspend fun refreshWatchedIds() {
        _watchedIds.value = historyOnce().mapTo(HashSet()) { it.videoId }
    }

    private suspend fun readSource(source: ExploreSource, force: Boolean): List<VideoItem> =
        when (source) {
            ExploreSource.SUBSCRIPTIONS -> subscriptions(force)
            ExploreSource.HISTORY -> historyOnce()
            ExploreSource.DEVICE_PLAYLISTS -> localVideoPlaylists.playlists.value.flatMap { it.videos }
            ExploreSource.LIKED -> liked()
        }

    /**
     * The subscriptions feed, from the cache `HomeViewModel` keeps warm.
     *
     * The cache is read, never written: its key is built from the subscription
     * source, the sign-in state and the selected group, all of which belong to
     * that ViewModel, and writing a feed under a key this class cannot compute
     * is how a later reader ends up served a list built from a different set of
     * channels.
     */
    private suspend fun subscriptions(force: Boolean): List<VideoItem> {
        val cached = withContext(Dispatchers.IO) { subscriptionFeedCache.read() }
        if (!force && cached != null && cached.videos.isNotEmpty()) {
            if (subscriptionsContinuation == null) subscriptionsContinuation = cached.continuation
            return cached.videos
        }
        if (!sessionManager.isLoggedIn()) return cached?.videos.orEmpty()
        return try {
            val page = youtubeRepository.getSubscriptionsFeedPage()
            subscriptionsContinuation = page.continuation
            page.videos.ifEmpty { cached?.videos.orEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The cache is a service here rather than an optimisation: an empty
            // shelf because one browse failed would be a worse answer than the
            // feed this device already has.
            cached?.videos.orEmpty()
        }
    }

    /** The account's liked videos. Empty when signed out, which is not an error. */
    private suspend fun liked(): List<VideoItem> {
        if (!sessionManager.isLoggedIn()) return emptyList()
        return try {
            youtubeRepository.getPlaylistVideos(LIKED_PLAYLIST_ID)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Whether any source could return anything, so an empty result reads right. */
    private fun hasAnythingToDrawFrom(): Boolean {
        if (_rules.value.channelIds.isNotEmpty()) return true
        if (candidatesByChannel.values.any { it.isNotEmpty() }) return true
        if (candidatesBySource.values.any { it.isNotEmpty() }) return true
        if (localSubscriptions.getAll().isNotEmpty()) return true
        if (localVideoPlaylists.playlists.value.isNotEmpty()) return true
        return sessionManager.isLoggedIn()
    }

    // ---------------- Shelves ----------------

    /**
     * Re-answer the shelves from what is in memory.
     *
     * The blocklist is applied before the rules, so a channel the user blocked
     * cannot come back through a list of their own - the derived-filter rule
     * every other feed follows. Incognito is not consulted: it stops
     * *recording*, and an Explore list reads history rather than writing to it.
     */
    private fun rebuild() {
        val rules = _rules.value
        if (!hasActiveView(rules)) {
            _shelves.value = emptyList()
            _hasMore.value = false
            return
        }
        val effectiveRules = if (rules.channelIds.isEmpty()) {
            rules
        } else {
            rules.copy(channelIds = rules.channelIds.map { canonicalChannelId(it) }.distinct())
        }
        val channelPool = effectiveRules.channelIds.flatMap { candidatesByChannel[it].orEmpty() }
        val sourcePool = effectiveRules.sources.flatMap { candidatesBySource[it].orEmpty() }
        val visible = notInterested.filter(
            (channelPool + sourcePool).distinctBy { it.videoId }
        )
        publishChannels()
        val nowMs = System.currentTimeMillis()
        val built = ExploreEngine.build(
            videos = visible,
            rules = effectiveRules,
            nowMs = nowMs,
            watchedIds = _watchedIds.value,
            random = Random(shuffleSeed),
            extraPerShelf = extraPerShelf
        )
        _shelves.value = built
        val currentLimit = (effectiveRules.perShelfLimit + extraPerShelf).coerceAtMost(ExploreEngine.MAX_EXPANDED_ITEMS)
        val underCeiling = currentLimit < ExploreEngine.MAX_EXPANDED_ITEMS
        val anyShelfAtCap = built.any { it.videos.size >= currentLimit }
        val matchingCount = visible.count { effectiveRules.accepts(it, nowMs, _watchedIds.value) }
        val shownCount = built.sumOf { it.videos.size }
        val canRevealMoreBuffered = underCeiling && anyShelfAtCap && matchingCount > shownCount
        val hasChannelCursor = underCeiling && effectiveRules.channelIds.any { id ->
            channelCursors[id]?.hasAnyRemaining() == true
        }
        val hasSubCursor = underCeiling && effectiveRules.channelIds.isEmpty() &&
            ExploreSource.SUBSCRIPTIONS in effectiveRules.sources &&
            subscriptionsContinuation != null
        _hasMore.value = !pagingExhausted && (canRevealMoreBuffered || hasChannelCursor || hasSubCursor)
    }

    companion object {
        /** The synthetic id YouTube's liked-videos list answers to. */
        const val LIKED_PLAYLIST_ID = "LL"

        /**
         * The rules a brand-new list starts from. Nothing answers them on
         * screen any more - with no list open the tab is empty by design - so
         * this is the editor's starting point, not a view the tab falls back
         * to.
         */
        val DEFAULT_RULES = ExploreRules(
            sources = setOf(ExploreSource.SUBSCRIPTIONS),
            grouping = ExploreGrouping.NONE,
            sort = ExploreSort.NEWEST,
            length = ExploreLength.ANY
        )
    }
}