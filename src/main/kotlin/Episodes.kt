package local.cinema.launcher

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** A new episode of a followed series: aired on [channelId] (Telenet's id) at [start] (epoch ms). */
data class NewEpisode(
    val key: String,
    val series: String,
    val episode: String,
    val start: Long,
    val channelId: String,
)

/**
 * The New episodes row: series followed from the TV guide (hold OK on a programme there), and the
 * episodes of them that aired in the last week, from Telenet's online guide ([TvGuide]), which keeps
 * at least that week (the guide screen itself loads only 6 hours back).
 *
 * An airing counts as new when Telenet marks it as a premiere. For a series Telenet never marks
 * premieres for, an episode number higher than any seen so far counts instead. Either way reruns stay
 * out (also those of an older season, once premieres are known for the series). The guide is searched once for the whole
 * week (and again after following another series), then only for what aired since, at most every
 * half hour. Only the channels in [Channels.ALL] are searched, so a namesake on a Dutch channel
 * doesn't count.
 */
object Episodes {
    /** The New episodes row's id among the Continue watching sources (not a package). */
    const val SOURCE = "cinema:episodes"

    private const val TAG = "CinemaEpisodes"
    private const val SEGMENT_MS = 6 * 3_600_000L
    private const val WEEK_MS = 7 * 24 * 3_600_000L
    private const val RECHECK_MS = 30 * 60_000L
    private const val PARALLEL = 4 // pieces of the guide fetched at once

    private val lock = Mutex()
    @Volatile private var checkedAt = 0L

    // ---- following ----

    fun isFollowed(prefs: Prefs, title: String): Boolean = followedName(prefs.followedSeries, title) != null

    /** Follows [title]; the next look searches the whole week again, for this series' episodes too. */
    fun follow(prefs: Prefs, title: String) {
        if (isFollowed(prefs, title)) return
        prefs.followedSeries = prefs.followedSeries + title.trim()
        prefs.episodesScannedUntil = 0L
        checkedAt = 0L
    }

    fun unfollow(prefs: Prefs, title: String) {
        val name = followedName(prefs.followedSeries, title) ?: return
        prefs.followedSeries = prefs.followedSeries - name
    }

    /** Takes [episode] off the row. */
    fun markSeen(prefs: Prefs, episode: NewEpisode) {
        prefs.seenEpisodes = prefs.seenEpisodes + episode.key
    }

    // ---- the row ----

    /**
     * The new episodes of followed series from the last week, newest first, not marked seen. Null
     * when the guide couldn't be reached and nothing was found before.
     */
    suspend fun load(prefs: Prefs, now: Long = System.currentTimeMillis()): List<NewEpisode>? = lock.withLock {
        val followed = prefs.followedSeries
        if (followed.isEmpty()) return@withLock emptyList()
        val hadStore = prefs.episodesJson != null
        var store = Store.read(prefs.episodesJson)
        var reached = true
        if (now - checkedAt >= RECHECK_MS || prefs.episodesScannedUntil == 0L) {
            val result = search(followed, store, prefs.episodesScannedUntil, now)
            store = result.store
            reached = result.reachedAny
            prefs.episodesJson = store.write()
            prefs.episodesScannedUntil = result.scannedUntil
            if (result.complete) checkedAt = now
        }
        if (!reached && !hadStore) return@withLock null
        val seen = prefs.seenEpisodes
        store.episodes
            .filter { it.start >= now - WEEK_MS && it.key !in seen && followedName(followed, it.series) != null }
            .sortedByDescending { it.start }
    }

    private class SearchResult(val store: Store, val scannedUntil: Long, val complete: Boolean, val reachedAny: Boolean)

    /** Searches the pieces of the guide since [scannedUntil] (at most a week back) for new episodes. */
    private suspend fun search(followed: Set<String>, before: Store, scannedUntil: Long, now: Long): SearchResult {
        val wanted = Channels.ALL.mapNotNull { it.guideId }.toSet()
        var from = maxOf(scannedUntil - SEGMENT_MS, now - WEEK_MS) // a piece of overlap, to be safe
        from -= from % SEGMENT_MS
        val starts = generateSequence(from) { it + SEGMENT_MS }.takeWhile { it < now }.toList()
        val pieces: List<Map<String, List<Programme>>?> = withContext(Dispatchers.IO) {
            starts.chunked(PARALLEL).flatMap { batch ->
                coroutineScope { batch.map { async { piece(it, wanted) } }.awaitAll() }
            }
        }

        val episodes = before.episodes.associateBy { it.key }.toMutableMap()
        val highest = before.highest.toMutableMap()
        val withPremieres = before.withPremieres.toMutableSet()
        // Oldest first, so an episode number is "higher" than the ones that aired before it.
        val airings = pieces.filterNotNull()
            .flatMap { piece -> piece.flatMap { (channel, programmes) -> programmes.map { channel to it } } }
            .filter { (_, p) -> p.start <= now }
            .distinctBy { (channel, p) -> channel to p.start }
            .sortedBy { (_, p) -> p.start }
        // Series Telenet marks premieres for: for those, only a premiere is new.
        airings.filter { (_, p) -> p.premiere }
            .mapNotNullTo(withPremieres) { (_, p) -> followedName(followed, p.title)?.let { normal(it) } }
        for ((channel, p) in airings) {
            val series = followedName(followed, p.title) ?: continue
            val number = episodeNumber(p)
            val key = "${normal(series)}|${number ?: normal(p.subtitle ?: p.start.toString())}"
            if (key in episodes) continue
            val higher = number != null && number > (highest[normal(series)] ?: 0)
            val isNew = p.premiere || (normal(series) !in withPremieres && higher)
            if (!isNew) continue // a rerun
            if (number != null) highest[normal(series)] = maxOf(number, highest[normal(series)] ?: 0)
            episodes[key] = NewEpisode(key, series, p.subtitle ?: number?.let { "Episode $it" }.orEmpty(), p.start, channel)
            Log.i(TAG, "new: ${p.title} ${p.subtitle.orEmpty()} on $channel")
        }

        // Search a piece that failed again next time: stop the "searched until" mark before it.
        val failed = starts.zip(pieces).firstOrNull { it.second == null }?.first
        val store = Store(episodes.values.filter { it.start >= now - WEEK_MS }, highest, withPremieres)
        return SearchResult(
            store = store,
            scannedUntil = failed ?: now,
            complete = failed == null,
            reachedAny = pieces.any { it != null },
        )
    }

    /** One piece of the guide, or null if it couldn't be loaded. */
    private fun piece(start: Long, wanted: Set<String>): Map<String, List<Programme>>? =
        TvGuide.segment(start, wanted).takeIf { it.isNotEmpty() }

    // ---- matching ----

    /** The followed name [title] belongs to: the same title, or with a season or year after it. */
    private fun followedName(followed: Set<String>, title: String): String? {
        val t = normal(title)
        return followed.firstOrNull { name ->
            val n = normal(name)
            t == n || Regex(Regex.escape(n) + " (s ?\\d+|seizoen \\d+|season \\d+|\\d{4})").matches(t)
        }
    }

    /** The number in "Aflevering 3", or else at the end of Telenet's programme id ("…EP066963110003"). */
    private fun episodeNumber(p: Programme): Int? {
        Regex("(?:aflevering|episode)\\s*(\\d+)", RegexOption.IGNORE_CASE).find(p.subtitle.orEmpty())
            ?.let { return it.groupValues[1].toInt() }
        return Regex("EP\\d{8}(\\d{4})").find(p.id.orEmpty())?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }
    }

    /** Lower case, without accents and punctuation: "Over de Oceaan!" and "over de oceaan" match. */
    private fun normal(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    // ---- storage ----

    /**
     * What's kept between looks: the episodes found (a week's worth), each series' highest episode
     * number, and the series Telenet marks premieres for (normalised names).
     */
    private class Store(val episodes: List<NewEpisode>, val highest: Map<String, Int>, val withPremieres: Set<String>) {
        fun write(): String = JSONObject()
            .put("episodes", JSONArray().apply {
                episodes.forEach {
                    put(JSONObject().put("key", it.key).put("series", it.series).put("episode", it.episode)
                        .put("start", it.start).put("channel", it.channelId))
                }
            })
            .put("highest", JSONObject(highest))
            .put("premieres", JSONArray(withPremieres))
            .toString()

        companion object {
            fun read(json: String?): Store {
                if (json == null) return Store(emptyList(), emptyMap(), emptySet())
                return try {
                    val root = JSONObject(json)
                    val list = root.optJSONArray("episodes") ?: JSONArray()
                    val episodes = (0 until list.length()).map { i ->
                        val o = list.getJSONObject(i)
                        NewEpisode(o.getString("key"), o.getString("series"), o.optString("episode"),
                            o.getLong("start"), o.getString("channel"))
                    }
                    val h = root.optJSONObject("highest") ?: JSONObject()
                    val p = root.optJSONArray("premieres") ?: JSONArray()
                    Store(
                        episodes,
                        h.keys().asSequence().associateWith { h.getInt(it) },
                        (0 until p.length()).map { p.getString(it) }.toSet(),
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "stored episodes unreadable, starting over: $e")
                    Store(emptyList(), emptyMap(), emptySet())
                }
            }
        }
    }
}
