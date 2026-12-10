package com.sentup.android.data.youtube

import android.content.Context
import com.sentup.android.data.SubscribedChannel
import com.sentup.android.data.ThemePreferences
import com.sentup.android.data.VideoFeedPage
import com.sentup.android.data.VideoItem
import com.sentup.android.data.VideoPlaylist
import com.sentup.android.data.VideoSearchDateFilter
import com.sentup.android.data.VideoSearchSort
import com.sentup.android.data.items
import com.sentup.android.util.KLog
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchExtractor

/**
 * Search on www.youtube.com: videos, playlists and channels.
 *
 * A sorted or date-filtered video search goes to InnerTube, which is the only
 * source that honours them; plain relevance uses NewPipe. A cursor belongs to
 * its query and sort, and an exhausted InnerTube cursor never resumes a
 * NewPipe one.
 */
internal class VideoSearch(
    private val context: Context,
    private val webApi: WebApi,
    private val newPipeGateway: NewPipeGateway,
) {
    private data class VideoSearchKey(
        val query: String,
        val sort: VideoSearchSort,
        val shortsOnly: Boolean = false,
    )

    private val videoSearchExtractorCache =
        mutableMapOf<VideoSearchKey, SearchExtractor>()

    private val videoSearchNextPageCache = mutableMapOf<VideoSearchKey, Page?>()

    // Present null means InnerTube exhausted; it must never resume NewPipe.
    private val videoSearchContinuations = mutableMapOf<VideoSearchKey, String?>()

    /** Forget every cursor: they belong to the profile that searched. */
    fun clearCaches() {
        videoSearchExtractorCache.clear()
        videoSearchNextPageCache.clear()
        videoSearchContinuations.clear()
    }

    suspend fun searchVideosPage(
        query: String,
        dateFilter: VideoSearchDateFilter = VideoSearchDateFilter.ANY,
        sort: VideoSearchSort = VideoSearchSort.RELEVANCE,
        shortsOnly: Boolean = false,
    ): VideoFeedPage = withContext(Dispatchers.IO) {
        val effectiveQuery = dateFilter.applyTo(query)
        val key = VideoSearchKey(effectiveQuery, sort, shortsOnly)
        videoSearchExtractorCache.remove(key)
        videoSearchNextPageCache.remove(key)
        videoSearchContinuations.remove(key)

        val includeShorts = !ThemePreferences.isShortsHardBlocked(context)
        if (shortsOnly && !includeShorts) {
            return@withContext VideoFeedPage(emptyList())
        }

        // Query InnerTube WEB /search first so Shorts shelves (gridShelfViewModel /
        // shortsLockupViewModel) are preserved alongside normal videos; NewPipe v0.26.5
        // skips Shorts shelves in search responses.
        val direct = searchVideosInnerTube(effectiveQuery, sort, shortsOnly, includeShorts)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (direct != null && (direct.videos.isNotEmpty() || direct.shorts.isNotEmpty())) {
            videoSearchContinuations[key] = direct.continuation
            return@withContext direct
        }
        if (shortsOnly) return@withContext direct ?: VideoFeedPage(emptyList())

        try {
            val searchExtractor = newPipeGateway.regionalSearchExtractor(effectiveQuery, listOf(FILTER_YOUTUBE_VIDEOS), "")
            searchExtractor.fetchPage()

            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            videoSearchExtractorCache[key] = searchExtractor
            videoSearchNextPageCache[key] =
                if (searchExtractor.initialPage.hasNextPage()) searchExtractor.initialPage.nextPage else null

            val extracted = searchExtractor.initialPage.items.toVideoItems(context)
            if (extracted.isNotEmpty()) {
                val inlineShorts = extracted.filter { it.isShort }.map {
                    com.sentup.android.data.ShortsItem(
                        videoId = it.videoId,
                        title = it.title,
                        viewCount = it.viewCount,
                        thumbnailUrl = it.thumbnailUrl,
                        channelId = it.channelId,
                        channelName = it.channelName,
                    )
                }
                return@withContext VideoFeedPage(
                    videos = extracted.filterNot { it.isShort },
                    shorts = if (includeShorts) inlineShorts else emptyList(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "NewPipe video search fallback failed", e)
        }

        direct ?: VideoFeedPage(emptyList())
    }

    suspend fun searchVideosPageNext(
        query: String,
        dateFilter: VideoSearchDateFilter = VideoSearchDateFilter.ANY,
        sort: VideoSearchSort = VideoSearchSort.RELEVANCE,
        shortsOnly: Boolean = false,
    ): VideoFeedPage = withContext(Dispatchers.IO) {
        try {
            val includeShorts = !ThemePreferences.isShortsHardBlocked(context)
            if (shortsOnly && !includeShorts) return@withContext VideoFeedPage(emptyList())
            val key = VideoSearchKey(dateFilter.applyTo(query), sort, shortsOnly)
            if (videoSearchContinuations.containsKey(key)) {
                val token = videoSearchContinuations[key] ?: return@withContext VideoFeedPage(emptyList())
                val response = webApi.postWatchApi("search", JSONObject()
                    .put("context", webApi.webContext()).put("continuation", token))
                    ?: return@withContext VideoFeedPage(emptyList())
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val page = parseVideoSearchPage(response, includeShorts)
                videoSearchContinuations[key] = page.continuation?.takeUnless { it == token }
                return@withContext page
            }
            if (shortsOnly) return@withContext VideoFeedPage(emptyList())
            val extractor = videoSearchExtractorCache[key] ?: return@withContext VideoFeedPage(emptyList())
            val pageInfo = videoSearchNextPageCache[key] ?: return@withContext VideoFeedPage(emptyList())
            val nextPage = extractor.getPage(pageInfo)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            videoSearchNextPageCache[key] =
                if (nextPage.hasNextPage()) nextPage.nextPage else null
            val items = nextPage.items.toVideoItems(context)
            VideoFeedPage(videos = items.filterNot { it.isShort })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "Error loading more video results", e)
            VideoFeedPage(emptyList())
        }
    }

    suspend fun searchVideos(
        query: String,
        dateFilter: VideoSearchDateFilter = VideoSearchDateFilter.ANY,
        sort: VideoSearchSort = VideoSearchSort.RELEVANCE
    ): List<VideoItem> = searchVideosPage(query, dateFilter, sort, shortsOnly = false).videos

    /** Continue exactly the query, date window and sort used for page one. */
    suspend fun searchVideosNext(
        query: String,
        dateFilter: VideoSearchDateFilter = VideoSearchDateFilter.ANY,
        sort: VideoSearchSort = VideoSearchSort.RELEVANCE
    ): List<VideoItem> = searchVideosPageNext(query, dateFilter, sort, shortsOnly = false).videos

    private fun searchVideosInnerTube(
        query: String,
        sort: VideoSearchSort,
        shortsOnly: Boolean,
        includeShorts: Boolean,
    ): VideoFeedPage? {
        return try {
            val body = JSONObject()
                .put("context", webApi.webContext())
                .put("query", query)
            buildVideoSearchParams(sort, shortsOnly)?.let { body.put("params", it) }
            val response = webApi.postWatchApi("search", body) ?: return null
            parseVideoSearchPage(response, includeShorts)
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "InnerTube video search failed", e)
            null
        }
    }

    /**
     * Protobuf `params` for `/search`:
     * - Standard relevance search omits `params` so YouTube includes Shorts shelves.
     * - Sorted standard search sends only sort order (keeps Shorts shelves on UPLOAD_DATE).
     * - Shorts-only search uses YouTube's Shorts filter (`EgIQCQ%3D%3D`) or
     *   Shorts + UPLOAD_DATE (`CAISAhAJ`).
     */
    private fun buildVideoSearchParams(sort: VideoSearchSort, shortsOnly: Boolean): String? {
        if (shortsOnly) {
            return if (sort == VideoSearchSort.UPLOAD_DATE) {
                val bytes = byteArrayOf(0x08, sort.code.toByte(), 0x12, 0x02, 0x10, 0x09)
                Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                SHORTS_FILTER_PARAMS
            }
        }
        if (sort == VideoSearchSort.RELEVANCE) return null
        val bytes = byteArrayOf(0x08, sort.code.toByte())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * Search for playlists on regular YouTube (video mode search). Mapped to
     * [VideoPlaylist] so results plug straight into the same playlist detail
     * page and models the video Library tab uses.
     */
    suspend fun searchVideoPlaylists(query: String): List<VideoPlaylist> = withContext(Dispatchers.IO) {
        try {
            val searchExtractor = newPipeGateway.regionalSearchExtractor(query, listOf(FILTER_YOUTUBE_PLAYLISTS), "")
            searchExtractor.fetchPage()

            searchExtractor.initialPage.items.filterIsInstance<PlaylistInfoItem>().mapNotNull { item ->
                val playlistId = item.url?.substringAfter("list=", "")
                    ?.substringBefore("&")
                    ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                VideoPlaylist(
                    playlistId = playlistId,
                    title = item.name.orEmpty(),
                    thumbnailUrl = item.thumbnails?.maxByOrNull { it.width }?.url
                        ?: item.thumbnails?.firstOrNull()?.url,
                    videoCountText = item.streamCount.takeIf { it > 0 }?.let { "$it videos" },
                    subtitle = item.uploaderName?.takeIf { it.isNotBlank() }
                )
            }
        } catch (e: CancellationException) {
            // A superseded query answers this cancellation with "nothing
            // found", which the screen then writes over the results of the
            // query that replaced it. Let it unwind instead.
            throw e
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "Error searching video playlists for \"$query\"", e)
            emptyList()
        }
    }

    /**
     * Channels matching [query], for video mode's Channels search filter.
     *
     * NewPipe's channel filter rather than an InnerTube search: it already
     * returns the canonical UC id, the avatar, the subscriber count and the
     * verified flag in one shape, and the channel page this feeds only needs
     * the id. Mirrors [MusicSearch.searchArtists], which does the same on the music side.
     */
    suspend fun searchChannels(query: String): List<SubscribedChannel> =
        withContext(Dispatchers.IO) {
            try {
                val searchExtractor =
                    newPipeGateway.regionalSearchExtractor(query, listOf(FILTER_YOUTUBE_CHANNELS), "")
                searchExtractor.fetchPage()

                searchExtractor.initialPage.items
                    .filterIsInstance<ChannelInfoItem>()
                    .mapNotNull { item ->
                        // Every other call in the app keys off the canonical id,
                        // so a result whose URL is a handle rather than /channel/
                        // is dropped here instead of failing later on the page.
                        val channelId = item.url?.substringAfterLast('/')
                            ?.takeIf { it.startsWith("UC") } ?: return@mapNotNull null
                        SubscribedChannel(
                            channelId = channelId,
                            name = item.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                            avatarUrl = item.thumbnails?.maxByOrNull { it.width }?.url
                                ?: item.thumbnails?.firstOrNull()?.url,
                            subscriberCountText = item.subscriberCount.takeIf { it >= 0 }
                                ?.let { "${VideoItem.formatViewCount(it)} subscribers" }
                        )
                    }
                    .distinctBy { it.channelId }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                KLog.e(YOUTUBE_TAG, "Error searching channels for \"$query\"", e)
                emptyList()
            }
        }
}

// NewPipe's content filters for a search on www.youtube.com.
private const val FILTER_YOUTUBE_VIDEOS = "videos"
private const val FILTER_YOUTUBE_PLAYLISTS = "playlists"
private const val FILTER_YOUTUBE_CHANNELS = "channels"
internal const val SHORTS_FILTER_PARAMS = "EgIQCQ=="
