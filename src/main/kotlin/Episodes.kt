package local.cinema.launcher

import android.content.Context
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

/**
 * Where you are in an episode of a followed series, from the app's media session ([SessionWatch]):
 * [episode] is the episode's name as the app gives it, [position] and [duration] in ms (duration 0:
 * unknown), [at] when it was last seen playing (epoch ms), [finished] when watched (nearly) to the end.
 */
data class Playback(
    val series: String,
    val episode: String,
    val position: Long,
    val duration: Long,
    val at: Long,
    val app: String,
    val finished: Boolean,
)

/** A Following card: the series' [latest] episode (for its still and channel), and [playing], an episode you're partway through. */
data class SeriesCard(val latest: NewEpisode, val playing: Playback?)

/**
 * A new episode of a followed series: aired on [channelId] (Telenet's id) at [start] (epoch ms).
 * [id]: Telenet's programme id (for its details and still); [season] and [number] from those details
 * once looked up ([detailed]).
 */
data class NewEpisode(
    val key: String,
    val series: String,
    val episode: String,
    val start: Long,
    val channelId: String,
    val id: String? = null,
    val season: Int? = null,
    val number: Int? = null,
    val detailed: Boolean = false,
)

/**
 * The Following row: series followed from the TV guide (hold OK on a programme there), one card each
 * for the latest episode that aired, from Telenet's online guide ([TvGuide]), which keeps at least the
 * past week (the guide screen itself loads only 6 hours back). A series' latest episode is kept
 * until it's marked seen or a newer one airs, also after that week. The broadcaster apps don't
 * publish no Watch Next, so a card opens the series' page in its app ([seriesPage]), where the app
 * continues it. VTM GO does say what it plays in its media session ([SessionWatch]): with that, an
 * episode watched to the end counts as seen by itself, and one you stopped partway shows on the card
 * with its progress, as Plex does ([recordPlayback], [cards]).
 *
 * An airing counts as new when Telenet marks it as a premiere. For a series Telenet never marks
 * premieres for, an episode number higher than any seen so far counts instead. Either way reruns stay
 * out (also those of an older season, once premieres are known for the series). The guide is searched once for the whole
 * week (and again after following another series), then only for what aired since, at most every
 * half hour. Only the channels in [Channels.ALL] are searched, so a namesake on a Dutch channel
 * doesn't count.
 */
object Episodes {
    /** The Following row's id among the Continue watching sources (not a package). */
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

    /** Takes [episode] off the row, with anything you were partway through in its series. */
    fun markSeen(prefs: Prefs, episode: NewEpisode) {
        prefs.seenEpisodes = prefs.seenEpisodes + episode.key
        val series = followedName(prefs.followedSeries, episode.series)?.let(::normal) ?: return
        val playback = readPlayback(prefs.playbackJson)
        if (series in playback) prefs.playbackJson = writePlayback(playback - series)
    }

    // ---- playback in the apps ----

    /**
     * [app] is playing [title] at [position] of [duration] (ms): when it's an episode of a followed
     * series ("Series name - Episode name"), keep where you are in it; watched to the end,
     * it counts as seen, like "Seen" in the card's menu. Anything else is ignored and not kept.
     */
    fun recordPlayback(prefs: Prefs, app: String, title: String, position: Long, duration: Long, now: Long = System.currentTimeMillis()) {
        // VRT MAX plays its ads in the episode's session, under the episode's name: anything that short is one.
        if (duration in 1 until EPISODE_MIN_MS) return
        val t = normal(title)
        val series = prefs.followedSeries.filter { name -> normal(name).let { t == it || t.startsWith("$it ") } }
            .maxByOrNull { it.length } ?: return
        val episode = title.trim().drop(series.length).trimStart(' ', '-', ':', '–', '|', '·').trim()
        val finished = duration > 0 && (position >= duration * WATCHED || duration - position <= CREDITS_MS)
        val key = normal(series)
        val all = readPlayback(prefs.playbackJson)
        val before = all[key]
        // Opening an episode shows its first seconds: that doesn't undo having watched it.
        if (before != null && before.finished && before.duration >= EPISODE_MIN_MS &&
            normal(before.episode) == normal(episode) && position < duration * WATCHED
        ) return
        prefs.playbackJson = writePlayback(all + (key to Playback(series, episode, position, duration, now, app, finished)))
        if (finished && before?.finished != true) {
            Log.i(TAG, "watched to the end in $app: an episode of a followed series")
            // The episode found in the guide with that name is seen. Where the guide names episodes only by
            // number ("Aflevering 6174", a daily soap) and the app only by title (VRT MAX), there's no telling which:
            // the latest one aired is taken, as that's what "the most recent episode" in the app plays.
            val store = Store.read(prefs.episodesJson)
            val ofSeries = store.episodes.filter { followedName(prefs.followedSeries, it.series)?.let(::normal) == key }
            var seen = ofSeries.filter { normal(it.episode) == normal(episode) }.map { it.key }
            if (seen.isEmpty() && ofSeries.isNotEmpty() && ofSeries.all { NUMBER_ONLY.matches(it.episode) }) {
                seen = listOfNotNull(ofSeries.filter { it.start <= now }.maxByOrNull { it.start }?.key)
            }
            if (seen.isNotEmpty()) prefs.seenEpisodes = prefs.seenEpisodes + seen
        } else if (before == null || before.position / 60_000 != position / 60_000) {
            Log.i(TAG, "playing in $app: an episode of a followed series, ${if (duration > 0) "${position * 100 / duration}%" else "${position / 60_000} min"}")
        }
    }

    /**
     * The Following row: per followed series the episode you're partway through (from the app's media
     * session, up to a month), or else its latest episode unless that's seen; most recent first.
     * Null when the guide couldn't be reached and nothing was found before.
     */
    suspend fun cards(prefs: Prefs, now: Long = System.currentTimeMillis()): List<SeriesCard>? {
        val latest = load(prefs, now) ?: return null
        val seen = prefs.seenEpisodes
        val playback = readPlayback(prefs.playbackJson)
        return latest.mapNotNull { episode ->
            val key = followedName(prefs.followedSeries, episode.series)?.let(::normal)
            val playing = playback[key]?.takeIf { !it.finished && it.position >= STARTED_MS && it.at >= now - PLAYING_KEPT_MS }
            when {
                playing != null -> SeriesCard(episode, playing)
                episode.key in seen -> null
                else -> SeriesCard(episode, null)
            }
        }.sortedByDescending { maxOf(it.latest.start, it.playing?.at ?: 0) }
    }

    /** Whether [playback] is of [episode] (by the episode's name, as the guide and the app both give it). */
    fun isOf(playback: Playback, episode: NewEpisode): Boolean = normal(playback.episode) == normal(episode.episode)

    private fun readPlayback(json: String?): Map<String, Playback> = try {
        val root = JSONObject(json ?: "{}")
        root.keys().asSequence().associateWith { k ->
            val o = root.getJSONObject(k)
            Playback(o.getString("series"), o.optString("episode"), o.getLong("position"), o.optLong("duration"),
                o.getLong("at"), o.optString("app"), o.optBoolean("finished"))
        }
    } catch (e: Exception) {
        Log.w(TAG, "stored playback unreadable, starting over: $e")
        emptyMap()
    }

    private fun writePlayback(all: Map<String, Playback>): String = JSONObject().apply {
        all.forEach { (k, p) ->
            put(k, JSONObject().put("series", p.series).put("episode", p.episode).put("position", p.position)
                .put("duration", p.duration).put("at", p.at).put("app", p.app).put("finished", p.finished))
        }
    }.toString()

    private const val WATCHED = 0.92 // this far into an episode it counts as watched…
    private const val CREDITS_MS = 2 * 60_000L // …or with this little left (the credits)
    private const val EPISODE_MIN_MS = 3 * 60_000L // shorter: an ad (VRT MAX) or a trailer, not an episode
    private val NUMBER_ONLY = Regex("(?i)(aflevering|episode)\\s*\\d+")
    private const val STARTED_MS = 60_000L // less than a minute in: not worth showing as "partway"
    private const val PLAYING_KEPT_MS = 30 * 24 * 3_600_000L

    // ---- the row ----

    /**
     * Each followed series' latest episode, newest first, also when it's marked seen ([cards] decides);
     * with season and episode number where Telenet knows them. Null when the guide couldn't be reached
     * and nothing was found before.
     */
    private suspend fun load(prefs: Prefs, now: Long = System.currentTimeMillis()): List<NewEpisode>? = lock.withLock {
        val followed = prefs.followedSeries
        if (followed.isEmpty()) return@withLock emptyList()
        val hadStore = prefs.episodesJson != null
        var store = Store.read(prefs.episodesJson)
        var reached = true
        // Episodes found before the programme id was kept (for the still): search the week again once.
        if (store.episodes.any { it.id == null && it.start > now - WEEK_MS + SEGMENT_MS }) prefs.episodesScannedUntil = 0L
        if (now - checkedAt >= RECHECK_MS || prefs.episodesScannedUntil == 0L) {
            val result = search(followed, store, prefs.episodesScannedUntil, now)
            store = result.store
            reached = result.reachedAny
            prefs.episodesJson = store.write()
            prefs.episodesScannedUntil = result.scannedUntil
            if (result.complete) checkedAt = now
        }
        if (!reached && !hadStore) return@withLock null
        val latest = store.episodes
            .groupBy { followedName(followed, it.series)?.let(::normal) }
            .filterKeys { it != null }
            .mapNotNull { (_, list) -> list.maxByOrNull { it.start } }
            .sortedByDescending { it.start }
        // Season and episode number aren't in the lite guide: look them up once per episode shown.
        val missing = latest.filter { !it.detailed && it.id != null }
        if (missing.isEmpty()) return@withLock latest
        val found = withContext(Dispatchers.IO) {
            coroutineScope { missing.map { e -> async { e.key to TvGuide.details(e.id!!) } }.awaitAll() }
        }.toMap()
        val detailed = store.episodes.map { e ->
            val d = found[e.key] ?: return@map e
            e.copy(season = d.season, number = d.episode ?: e.number, detailed = true)
        }
        store = Store(detailed, store.highest, store.withPremieres)
        prefs.episodesJson = store.write()
        val byKey = detailed.associateBy { it.key }
        latest.map { byKey[it.key] ?: it }
    }

    /**
     * The page of [series] in its broadcaster's [app], where the app shows how far you are: VTM GO's
     * own link to it (from its rows on the TV home screen, remembered once seen), or the series' web
     * address that VRT MAX and Play open. Null: open the app itself. Call off the main thread.
     */
    fun seriesPage(context: Context, prefs: Prefs, series: String, app: String?): String? {
        val name = normal(series)
        return when (app) {
            VTM_GO -> {
                val published = TvArt(context).link(VTM_GO) { normal(it) == name }
                val remembered = prefs.seriesPages.firstOrNull { it.startsWith("$name\t") }
                if (published != null && remembered != "$name\t$published") {
                    prefs.seriesPages = prefs.seriesPages.filterNot { it.startsWith("$name\t") }.toSet() + "$name\t$published"
                }
                published ?: remembered?.substringAfter('\t')
            }
            PLAY -> "https://www.play.tv/${name.replace(' ', '-')}"
            VRT_MAX -> "https://www.vrt.be/vrtmax/a-z/${name.replace(' ', '-')}/"
            else -> null
        }
    }

    private const val VTM_GO = "be.vmma.vtm.zenderapp"
    private const val PLAY = "be.goplay.app"
    private const val VRT_MAX = "be.vrt.vrtnu"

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
            val known = episodes[key]
            if (known != null) {
                if (known.id == null && p.id != null) episodes[key] = known.copy(id = p.id) // found before ids were kept
                continue
            }
            val higher = number != null && number > (highest[normal(series)] ?: 0)
            val isNew = p.premiere || (normal(series) !in withPremieres && higher)
            if (!isNew) continue // a rerun
            if (number != null) highest[normal(series)] = maxOf(number, highest[normal(series)] ?: 0)
            episodes[key] = NewEpisode(
                key, series, p.subtitle ?: number?.let { "Episode $it" }.orEmpty(), p.start, channel,
                id = p.id, number = number,
            )
            Log.i(TAG, "new: ${p.title} ${p.subtitle.orEmpty()} on $channel")
        }

        // Search a piece that failed again next time: stop the "searched until" mark before it.
        val failed = starts.zip(pieces).firstOrNull { it.second == null }?.first
        // A week's worth, and each series' latest episode also when it's older (its card stays).
        val latest = episodes.values.groupBy { normal(it.series) }.values.mapNotNull { list -> list.maxByOrNull { it.start }?.key }.toSet()
        val store = Store(episodes.values.filter { it.start >= now - WEEK_MS || it.key in latest }, highest, withPremieres)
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
                        .put("start", it.start).put("channel", it.channelId).put("id", it.id)
                        .put("season", it.season).put("number", it.number).put("detailed", it.detailed))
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
                        NewEpisode(
                            o.getString("key"), o.getString("series"), o.optString("episode"),
                            o.getLong("start"), o.getString("channel"),
                            id = o.optString("id").takeIf { it.isNotEmpty() },
                            season = o.optInt("season").takeIf { it > 0 },
                            number = o.optInt("number").takeIf { it > 0 },
                            detailed = o.optBoolean("detailed"),
                        )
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
