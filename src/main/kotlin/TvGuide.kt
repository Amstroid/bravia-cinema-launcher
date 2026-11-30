package local.cinema.launcher

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * One programme in the guide: times in epoch milliseconds. For a match, [title] is the teams and
 * [subtitle] the competition; otherwise [subtitle] is the episode's name, if known. [premiere]: Telenet
 * marks it as a first airing; [id]: Telenet's programme id, which ends in the episode's number
 * ("…EP066963110003"), used by [Episodes].
 */
data class Programme(
    val start: Long,
    val end: Long,
    val title: String,
    val subtitle: String? = null,
    val premiere: Boolean = false,
    val id: String? = null,
)

/**
 * Reads Telenet's online TV guide (the one behind telenet.tv's TV gids), which needs no account.
 * It comes in 6-hour pieces for all of Telenet's ~230 channels; only [Channels.ALL] are kept.
 * Unofficial: if Telenet changes it, the guide is empty but the channels still open.
 */
object TvGuide {
    private const val TAG = "CinemaGuide"
    private const val BASE = "https://spark-prod-be.gnp.cloud.telenet.tv/eng/web/epg-service-lite/be/nl/events/segments/"
    private const val SEGMENT_MS = 6 * 3_600_000L
    private const val KEEP_MS = 30 * 60_000L // reuse a loaded guide this long

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var cached: Pair<Long, Map<String, List<Programme>>>? = null

    /** The pieces this guide covers: from [SEGMENT_MS] before the current one to 18 hours after. */
    fun range(now: Long): LongRange {
        val first = now - now % SEGMENT_MS - SEGMENT_MS
        return first until first + 4 * SEGMENT_MS
    }

    /** What's on [channel] at [now], from the guide already loaded (null if it isn't, or nothing is known). */
    fun onNow(channel: GuideChannel, now: Long = System.currentTimeMillis()): Programme? {
        val id = channel.guideId ?: return null
        return cached?.second?.get(id)?.firstOrNull { now >= it.start && now < it.end }
    }

    /** Programmes per Telenet channel id, sorted; empty for channels the guide couldn't load. */
    suspend fun load(now: Long = System.currentTimeMillis()): Map<String, List<Programme>> {
        cached?.let { (at, guide) -> if (now - at < KEEP_MS && guide.isNotEmpty()) return guide }
        val wanted = Channels.ALL.mapNotNull { it.guideId }.toSet()
        val starts = range(now).first.let { first -> (0 until 4).map { first + it * SEGMENT_MS } }
        val pieces = withContext(Dispatchers.IO) {
            coroutineScope { starts.map { async { segment(it, wanted) } }.awaitAll() }
        }
        val guide = wanted.associateWith { id ->
            pieces.flatMap { it[id].orEmpty() }
                .distinctBy { it.start } // a programme crossing a piece's edge is in both
                .sortedBy { it.start }
        }
        if (guide.values.any { it.isNotEmpty() }) cached = now to guide
        return guide
    }

    /** The 6-hour piece starting at [start] (a multiple of 6 hours, UTC), for the channels in [wanted]. */
    fun segment(start: Long, wanted: Set<String>): Map<String, List<Programme>> {
        val name = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(start)
        return try {
            http.newCall(Request.Builder().url(BASE + name).build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) {
                    Log.w(TAG, "guide $name: HTTP ${response.code}")
                    return emptyMap()
                }
                JsonReader(body.charStream()).use { parse(it, wanted) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "guide $name: $e")
            emptyMap()
        }
    }

    /**
     * {"entries": [{"channelId": "vtmhd", "events": [{"startTime": s, "endTime": s, "title": "",
     * "seriesName": "", "isSportsTeamEvent": true}]}]}; seriesName is the teams for a match, else the
     * episode name.
     */
    private fun parse(json: JsonReader, wanted: Set<String>): Map<String, List<Programme>> {
        val result = HashMap<String, List<Programme>>()
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() != "entries") {
                json.skipValue()
                continue
            }
            json.beginArray()
            while (json.hasNext()) {
                var id: String? = null
                var events: List<Programme>? = null
                json.beginObject()
                while (json.hasNext()) {
                    when (json.nextName()) {
                        "channelId" -> id = json.nextString()
                        // Read only the channels we show (channelId comes first in practice).
                        "events" -> if (id == null || id in wanted) events = programmes(json) else json.skipValue()
                        else -> json.skipValue()
                    }
                }
                json.endObject()
                if (id != null && id in wanted && events != null) result[id] = events
            }
            json.endArray()
        }
        json.endObject()
        return result
    }

    private fun programmes(json: JsonReader): List<Programme> {
        val list = ArrayList<Programme>()
        json.beginArray()
        while (json.hasNext()) {
            var start = 0L
            var end = 0L
            var title = ""
            var series: String? = null
            var match = false
            var premiere = false
            var id: String? = null
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "startTime" -> start = json.nextLong() * 1000
                    "endTime" -> end = json.nextLong() * 1000
                    "title" -> title = json.nextString()
                    "seriesName" -> series = json.nextString().takeIf { it.isNotBlank() }
                    "isSportsTeamEvent" -> match = json.nextBoolean()
                    "premiere" -> if (json.peek() == JsonToken.BOOLEAN) premiere = json.nextBoolean() else json.skipValue()
                    "id" -> if (json.peek() == JsonToken.STRING) id = json.nextString() else json.skipValue()
                    else -> json.skipValue()
                }
            }
            json.endObject()
            if (end > start) {
                list += if (match && series != null) {
                    Programme(start, end, series, title)
                } else {
                    Programme(start, end, title, series, premiere, id)
                }
            }
        }
        json.endArray()
        return list
    }
}
