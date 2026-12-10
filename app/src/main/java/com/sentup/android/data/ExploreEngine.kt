package com.sentup.android.data

import kotlin.random.Random

/** How one shelf of an Explore list came to be grouped. */
enum class ExploreShelfKind { WHOLE, CHANNEL, DURATION, FRESHNESS }

/**
 * One shelf of an Explore result: a channel's videos, a length band, an age
 * band, or the whole filtered list as one flat run.
 *
 * Only the fields that kind uses are filled. [band] and [age] are null when the
 * shelf is not of that kind; [age] being [ExploreFreshness.ANY] inside a
 * freshness grouping means the *rest* - older than a quarter - rather than "no
 * limit", because by then the window has already been applied as a filter.
 */
data class ExploreShelf(
    val id: String,
    val kind: ExploreShelfKind,
    val videos: List<VideoItem>,
    val channelId: String? = null,
    val channelName: String? = null,
    val avatarUrl: String? = null,
    val band: ExploreLength? = null,
    val age: ExploreFreshness? = null
) {
    /** The channel this shelf is grouped under, when it is a channel shelf. */
    val channelNavigationReference: String?
        get() = channelId?.takeIf { it.isNotBlank() }
            ?: channelName?.takeIf { it.isNotBlank() }
}

/**
 * Builds the shelves an Explore list shows, out of videos some other layer
 * already fetched.
 *
 * **Pure and deterministic for a given [Random]**, so every rule is tested on
 * the JVM rather than judged on a screen (`SubscriptionMix` is the precedent
 * for shaping this as an object rather than a repository). It never touches
 * the network, a preference or a store: filtering is a derived step over what
 * it is handed, exactly as `NotInterestedRepository.filter` is, so turning a
 * rule off brings every video straight back instead of waiting for a refetch.
 */
object ExploreEngine {

    /**
     * Filter, group, sort and cap [videos] under [rules].
     *
     * [watchedIds] is the profile's watch history as a set, [nowMs] the clock
     * the age bands are measured against, and [random] the source of the
     * shuffle. Both are arguments so a test can pin them.
     *
     * Empty input, or input where every video is filtered out, gives an empty
     * list rather than one empty shelf: an empty shelf has to be drawn, and a
     * list of nothing is what the interface already knows how to word.
     */
    fun build(
        videos: List<VideoItem>,
        rules: ExploreRules,
        nowMs: Long,
        watchedIds: Set<String>,
        random: Random = Random.Default,
        extraPerShelf: Int = 0
    ): List<ExploreShelf> {
        if (videos.isEmpty()) return emptyList()

        // First occurrence wins, so a video that arrived from two sources keeps
        // the copy that came first rather than being replaced by a later one.
        val kept = videos.distinctBy { it.videoId }
            .filter { rules.accepts(it, nowMs, watchedIds) }
        if (kept.isEmpty()) return emptyList()

        val baseLimit = rules.perShelfLimit.coerceIn(
            ExploreRules.MIN_PER_SHELF_LIMIT,
            ExploreRules.MAX_PER_SHELF_LIMIT
        )
        val limit = if (extraPerShelf > 0) {
            (baseLimit + extraPerShelf).coerceAtMost(MAX_EXPANDED_ITEMS)
        } else {
            baseLimit
        }

        val shelves = when (rules.grouping) {
            ExploreGrouping.NONE -> listOf(
                shelf(
                    id = "whole",
                    kind = ExploreShelfKind.WHOLE,
                    videos = sort(kept, rules.sort, nowMs, random).take(limit)
                )
            )

            ExploreGrouping.CHANNEL -> groupByChannel(kept, rules.sort, limit, nowMs, random)

            ExploreGrouping.DURATION -> ExploreLength.entries
                .filter { it != ExploreLength.ANY }
                .map { band ->
                    shelf(
                        id = "len_${band.id}",
                        kind = ExploreShelfKind.DURATION,
                        videos = sort(kept.filter { it.matchesBand(band) }, rules.sort, nowMs, random).take(limit),
                        band = band
                    )
                } + shelf(
                    id = "len_other",
                    kind = ExploreShelfKind.DURATION,
                    // Live streams and videos whose runtime the source never
                    // gave are in no band, and a filter that asked for a length
                    // has already dropped them - so this only appears when the
                    // length filter is [ExploreLength.ANY], and then it is a
                    // real shelf rather than a hole.
                    videos = sort(kept.filter { !it.matchesAnyBand() }, rules.sort, nowMs, random).take(limit),
                    band = null
                )

            ExploreGrouping.FRESHNESS -> ExploreFreshness.entries
                .filter { it != ExploreFreshness.ANY }
                .map { band ->
                    shelf(
                        id = "age_${band.id}",
                        kind = ExploreShelfKind.FRESHNESS,
                        videos = sort(kept.filter { ageBandOf(it, nowMs) == band }, rules.sort, nowMs, random).take(limit),
                        age = band
                    )
                } + shelf(
                    id = "age_other",
                    kind = ExploreShelfKind.FRESHNESS,
                    videos = sort(kept.filter { ageBandOf(it, nowMs) == ExploreFreshness.ANY }, rules.sort, nowMs, random).take(limit),
                    age = ExploreFreshness.ANY
                )
        }
        return shelves.filter { it.videos.isNotEmpty() }.take(MAX_SHELVES)
    }

    /** How many grouped shelves one list may draw. */
    const val MAX_SHELVES = 40

    /** Hard ceiling when paging a single shelf past [ExploreRules.MAX_PER_SHELF_LIMIT]. */
    const val MAX_EXPANDED_ITEMS = 500

    /**
     * One shelf per channel, each capped, ordered by the channel's newest
     * surviving video so the creators with something to watch now are at the
     * top rather than whoever sorts first by name.
     *
     * A video whose channel is unknown - a lockup that named none - is filed
     * under a blank channel rather than dropped, so the total on screen adds
     * up to what the filters kept.
     */
    private fun groupByChannel(
        videos: List<VideoItem>,
        sort: ExploreSort,
        limit: Int,
        nowMs: Long,
        random: Random
    ): List<ExploreShelf> {
        val grouped = videos.groupBy { it.channelId?.takeIf { id -> id.isNotBlank() } ?: it.channelName }
        val shelves = grouped.map { (key, group) ->
            shelf(
                id = "ch_$key",
                kind = ExploreShelfKind.CHANNEL,
                videos = sort(group, sort, nowMs, random).take(limit),
                // The grouping key is the id whenever the video carries one,
                // which is nearly always - so the display name is read off the
                // group itself, and the key is only the fallback for a shelf
                // that has no name to show.
                channelId = key.takeIf { it.startsWith("UC") },
                channelName = group.firstOrNull { it.channelName.isNotBlank() }?.channelName ?: key,
                avatarUrl = group.firstOrNull { !it.channelIconUrl.isNullOrBlank() }?.channelIconUrl
            )
        }
        return shelves.sortedWith(
            compareByDescending<ExploreShelf> { newestTimestamp(it, nowMs) }
                .thenBy { it.channelName?.lowercase() ?: "" }
        )
    }

    private fun newestTimestamp(shelf: ExploreShelf, nowMs: Long): Long =
        shelf.videos.maxOfOrNull { effectivePublishedAtMs(it, nowMs) ?: 0L } ?: 0L

    fun effectivePublishedAtMs(video: VideoItem, nowMs: Long = System.currentTimeMillis()): Long? =
        video.publishedAtMs ?: VideoItem.parseRelativeTime(video.uploadedDate, nowMs)

    /** Dropped when the list came back empty, so no caller has to check. */
    private fun shelf(
        id: String,
        kind: ExploreShelfKind,
        videos: List<VideoItem>,
        channelId: String? = null,
        channelName: String? = null,
        avatarUrl: String? = null,
        band: ExploreLength? = null,
        age: ExploreFreshness? = null
    ): ExploreShelf = ExploreShelf(
        id = id,
        kind = kind,
        videos = videos,
        channelId = channelId,
        channelName = channelName,
        avatarUrl = avatarUrl,
        band = band,
        age = age
    )

    fun sort(videos: List<VideoItem>, sort: ExploreSort, random: Random): List<VideoItem> =
        sort(videos, sort, System.currentTimeMillis(), random)

    /**
     * Order inside a shelf.
     *
     * Every comparator is total - a video that cannot be dated sorts last on
     * a date order rather than comparing 0 against a real timestamp - so the
     * order never depends on which item happened to arrive first. `sortedBy`
     * is stable, so equal keys keep the source order.
     */
    fun sort(
        videos: List<VideoItem>,
        sort: ExploreSort,
        nowMs: Long,
        random: Random
    ): List<VideoItem> =
        when (sort) {
            ExploreSort.NEWEST -> videos.sortedWith(
                compareByDescending<VideoItem> { effectivePublishedAtMs(it, nowMs) ?: 0L }
                    .thenByDescending { it.videoId }
            )

            ExploreSort.OLDEST -> videos.sortedWith(
                compareBy<VideoItem> { effectivePublishedAtMs(it, nowMs) ?: Long.MAX_VALUE }
                    .thenBy { it.videoId }
            )

            ExploreSort.MOST_VIEWED -> videos.sortedWith(
                compareByDescending<VideoItem> { parseViewCount(it.viewCount) ?: -1L }
                    .thenByDescending { effectivePublishedAtMs(it, nowMs) ?: 0L }
            )

            ExploreSort.QUICKEST -> videos.sortedWith(
                compareBy<VideoItem> { if (it.isLive) Long.MAX_VALUE else it.duration }
                    .thenByDescending { effectivePublishedAtMs(it, nowMs) ?: 0L }
            )

            ExploreSort.LONGEST -> videos.sortedWith(
                compareByDescending<VideoItem> { if (it.isLive) 0L else it.duration }
                    .thenByDescending { effectivePublishedAtMs(it, nowMs) ?: 0L }
            )

            ExploreSort.SHUFFLED -> videos.shuffled(random)
        }

    fun parseViewCount(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val match = VIEW_COUNT.find(text) ?: return null
        val parts = splitNumber(match.groupValues[1]) ?: return null
        val suffix = match.groupValues[2].uppercase(java.util.Locale.ROOT)
        val isTurkishViews = suffix == "B" && (
            text.contains("görüntülenme", ignoreCase = true) ||
                text.contains("izlenme", ignoreCase = true) ||
                text.contains("izliyor", ignoreCase = true) ||
                match.groupValues[0].contains(Regex("""\s+B\b""", RegexOption.IGNORE_CASE))
            )
        val scale = when (suffix) {
            "K", "BİN", "BIN" -> 1_000L
            "M", "MN", "MİLYON", "MILYON" -> 1_000_000L
            "MR", "MİLYAR", "MILYAR" -> 1_000_000_000L
            "B" -> if (isTurkishViews) 1_000L else 1_000_000_000L
            else -> 1L
        }
        return parts.whole * scale + parts.tenths * scale / 10L
    }

    /**
     * One number as whole digits and a single leading decimal digit.
     *
     * Null when there are no digits at all, which is what "No views" and an
     * empty string both are: a count nobody published is not zero.
     */
    private fun splitNumber(raw: String): NumberParts? {
        val cleaned = raw.filter { it.isDigit() || it == '.' || it == ',' }
        if (cleaned.isBlank()) return null
        val decimalAt = maxOf(cleaned.lastIndexOf('.'), cleaned.lastIndexOf(','))
        if (decimalAt < 0) {
            return cleaned.toLongOrNull()?.let { NumberParts(it, 0L) }
        }
        val trailing = cleaned.length - decimalAt - 1
        if (trailing == 3) {
            // Three digits after the last separator: grouping rather than a
            // decimal, so every separator goes and the digits read as one run.
            val grouped = cleaned.filter { it.isDigit() }.toLongOrNull() ?: return null
            return NumberParts(grouped, 0L)
        }
        val whole = cleaned.substring(0, decimalAt).filter { it.isDigit() }.toLongOrNull() ?: return null
        val tenths = cleaned.substring(decimalAt + 1).filter { it.isDigit() }.take(1)
            .toLongOrNull() ?: 0L
        return NumberParts(whole, tenths)
    }

    /** A number as [whole] units and one [tenths] digit. */
    private data class NumberParts(val whole: Long, val tenths: Long)

    private val VIEW_COUNT = Regex(
        """([\d][\d.,\s]*)\s*(?:(milyar|milyon|bin|Mn|Mr|[KMB])(?![\p{L}\p{N}]))?""",
        RegexOption.IGNORE_CASE
    )

    private fun VideoItem.matchesBand(band: ExploreLength): Boolean =
        band.matches(duration, isLive)

    private fun VideoItem.matchesAnyBand(): Boolean =
        ExploreLength.entries.any { it != ExploreLength.ANY && it.matches(duration, isLive) }

    private fun ageBandOf(video: VideoItem, nowMs: Long): ExploreFreshness =
        ExploreFreshness.bandOf(effectivePublishedAtMs(video, nowMs), nowMs)
}