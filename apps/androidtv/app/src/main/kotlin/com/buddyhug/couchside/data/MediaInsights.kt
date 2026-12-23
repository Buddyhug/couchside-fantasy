package com.buddyhug.couchside.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.buddyhug.couchside.core.xtream.ShowTag
import com.buddyhug.couchside.core.xtream.ShowTags
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

data class ActorSummary(
    val name: String,
    val photoUrl: String? = null,
    val tvmazeId: Int? = null,
    val characterName: String? = null,
    val subtitle: String? = null,
)

data class ActorCredit(
    val title: String,
    val year: String? = null,
    val kind: String = "Show",
    val imageUrl: String? = null,
    val characterName: String? = null,
    val summary: String? = null,
)

data class ActorProfile(
    val name: String,
    val photoUrl: String? = null,
    val bio: String? = null,
    val birthday: String? = null,
    val country: String? = null,
    val credits: List<ActorCredit> = emptyList(),
)

data class ProgramInsights(
    val title: String,
    val summary: String? = null,
    val cast: List<ActorSummary> = emptyList(),
)

/**
 * Public, zero-API-key metadata client for TV Insights, cast portraits, actor search,
 * and actor filmographies (TVMaze + Wikipedia REST summary API).
 * Uses its own clean OkHttpClient and never sends any IPTV or bridge credentials.
 */
object MediaInsights {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val wikiCache = object : LinkedHashMap<String, Pair<String?, String?>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String?, String?>>?): Boolean = size > 120
    }
    private val showCastCache = object : LinkedHashMap<String, ProgramInsights>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProgramInsights>?): Boolean = size > 60
    }
    private val profileCache = object : LinkedHashMap<String, ActorProfile>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ActorProfile>?): Boolean = size > 50
    }
    private val searchCache = object : LinkedHashMap<String, List<ActorSummary>>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ActorSummary>>?): Boolean = size > 40
    }

    /** Searches public TV/movie actors by name via TVMaze + Wikipedia fallback. */
    suspend fun searchActors(query: String): List<ActorSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        val key = clean.lowercase()
        synchronized(searchCache) { searchCache[key] }?.let { return@withContext it }

        val results = mutableListOf<ActorSummary>()
        val seen = linkedSetOf<String>()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val body = fetch("https://api.tvmaze.com/search/people?q=$encoded")
        if (body != null) {
            val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull()
            arr?.take(12)?.forEach { el ->
                val person = (el as? JsonObject)?.get("person") as? JsonObject ?: return@forEach
                val name = person.str("name") ?: return@forEach
                if (!seen.add(name.lowercase())) return@forEach
                val img = (person["image"] as? JsonObject)?.str("medium")
                    ?: (person["image"] as? JsonObject)?.str("original")
                val country = (person["country"] as? JsonObject)?.str("name")
                val bday = person.str("birthday")?.take(4)
                val sub = listOfNotNull(country, bday?.let { "b. $it" }).joinToString(" · ").takeIf { it.isNotBlank() }
                results += ActorSummary(
                    name = name,
                    photoUrl = img,
                    tvmazeId = person.int("id"),
                    subtitle = sub,
                )
            }
        }
        synchronized(searchCache) { searchCache[key] = results }
        results
    }

    /** Looks up a single actor's portrait + short bio from Wikipedia REST summary API. */
    suspend fun actorPortraitAndBio(name: String): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.isEmpty()) return@withContext null to null
        val key = clean.lowercase()
        synchronized(wikiCache) { wikiCache[key] }?.let { return@withContext it }

        val slug = URLEncoder.encode(clean.replace(' ', '_'), "UTF-8").replace("+", "%20")
        val body = fetch("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
        val pair = if (body != null) {
            val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            val type = obj?.str("type")
            if (type == "disambiguation" || type == "https://mediawiki.org/wiki/HyperSwitch/errors/not_found") {
                null to null
            } else {
                val thumb = (obj?.get("thumbnail") as? JsonObject)?.str("source")
                val extract = obj?.str("extract")?.takeIf { it.isNotBlank() }
                thumb to extract
            }
        } else {
            null to null
        }
        synchronized(wikiCache) { wikiCache[key] = pair }
        pair
    }

    /**
     * Looks up a TV show or Live TV program's cast & characters (with photos) via TVMaze,
     * falling back to Wikipedia summary when TVMaze doesn't know the title (e.g. a movie).
     */
    suspend fun programInsights(rawTitle: String): ProgramInsights = withContext(Dispatchers.IO) {
        val clean = stripTitleNoise(rawTitle)
        if (clean.length < 2) return@withContext ProgramInsights(rawTitle)
        val key = clean.lowercase()
        synchronized(showCastCache) { showCastCache[key] }?.let { return@withContext it }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val body = fetch("https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed=cast")
        val cast = mutableListOf<ActorSummary>()
        var summary: String? = null
        var resolvedTitle = clean

        if (body != null) {
            val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            if (obj != null) {
                resolvedTitle = obj.str("name") ?: clean
                summary = obj.str("summary")?.replace(Regex("<[^>]+>"), "")?.trim()
                val embedded = obj["_embedded"] as? JsonObject
                val castArr = embedded?.get("cast") as? JsonArray
                val seen = linkedSetOf<String>()
                castArr?.take(16)?.forEach { item ->
                    val entry = item as? JsonObject ?: return@forEach
                    val person = entry["person"] as? JsonObject ?: return@forEach
                    val name = person.str("name") ?: return@forEach
                    if (!seen.add(name.lowercase())) return@forEach
                    val character = (entry["character"] as? JsonObject)?.str("name")
                    val img = (person["image"] as? JsonObject)?.str("medium")
                        ?: (entry["character"] as? JsonObject)?.let { (it["image"] as? JsonObject)?.str("medium") }
                    cast += ActorSummary(
                        name = name,
                        photoUrl = img,
                        tvmazeId = person.int("id"),
                        characterName = character,
                    )
                }
            }
        }
        if (summary == null) {
            summary = actorPortraitAndBio(clean).second
        }
        val insights = ProgramInsights(title = resolvedTitle, summary = summary, cast = cast)
        synchronized(showCastCache) { showCastCache[key] = insights }
        insights
    }

    /** Loads an actor's full profile: photo, Wikipedia bio, and TVMaze filmography/credits. */
    suspend fun actorProfile(name: String, knownPhoto: String? = null, knownTvmazeId: Int? = null): ActorProfile =
        withContext(Dispatchers.IO) {
            val clean = name.trim()
            val key = clean.lowercase()
            synchronized(profileCache) { profileCache[key] }?.let { return@withContext it }

            var photo = knownPhoto
            var tvmazeId = knownTvmazeId
            var birthday: String? = null
            var country: String? = null

            val encoded = URLEncoder.encode(clean, "UTF-8")
            if (tvmazeId == null || photo == null) {
                val searchBody = fetch("https://api.tvmaze.com/search/people?q=$encoded")
                val arr = searchBody?.let { runCatching { json.parseToJsonElement(it).jsonArray }.getOrNull() }
                val best = arr?.mapNotNull { (it as? JsonObject)?.get("person") as? JsonObject }
                    ?.firstOrNull { it.str("name").equals(clean, ignoreCase = true) }
                    ?: arr?.firstOrNull()?.let { (it as? JsonObject)?.get("person") as? JsonObject }
                if (best != null) {
                    if (tvmazeId == null) tvmazeId = best.int("id")
                    if (photo == null) photo = (best["image"] as? JsonObject)?.str("medium")
                    birthday = best.str("birthday")
                    country = (best["country"] as? JsonObject)?.str("name")
                }
            }

            val (wikiPhoto, wikiBio) = actorPortraitAndBio(clean)
            if (photo == null) photo = wikiPhoto

            val credits = mutableListOf<ActorCredit>()
            if (tvmazeId != null) {
                val creditsBody = fetch("https://api.tvmaze.com/people/$tvmazeId/castcredits?embed=show")
                val arr = creditsBody?.let { runCatching { json.parseToJsonElement(it).jsonArray }.getOrNull() }
                val seenShows = linkedSetOf<String>()
                arr?.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    val show = (obj["_embedded"] as? JsonObject)?.get("show") as? JsonObject ?: return@forEach
                    val title = show.str("name") ?: return@forEach
                    if (!seenShows.add(title.lowercase())) return@forEach
                    val year = show.str("premiered")?.take(4)
                    val img = (show["image"] as? JsonObject)?.str("medium")
                    val summary = show.str("summary")?.replace(Regex("<[^>]+>"), "")?.trim()
                    credits += ActorCredit(
                        title = title,
                        year = year,
                        kind = show.str("type") ?: "Series",
                        imageUrl = img,
                        summary = summary,
                    )
                }
            }

            val profile = ActorProfile(
                name = clean,
                photoUrl = photo,
                bio = wikiBio,
                birthday = birthday,
                country = country,
                credits = credits.sortedByDescending { it.year ?: "0000" },
            )
            synchronized(profileCache) { profileCache[key] = profile }
            profile
        }


    /** A show's poster tag with when it was looked up, so a title is asked about once in a while, not on every scroll. */
    private class TaggedShow(val tag: ShowTag?, val at: Long, val failed: Boolean = false)

    private val tagCache = object : LinkedHashMap<String, TaggedShow>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TaggedShow>?): Boolean = size > 400
    }

    /** TVmaze allows about 20 calls in 10 seconds, so a screen of posters asks two at a time... */
    private val tagLimit = Semaphore(2)

    /** ...and no faster than one call every [TAG_GAP_MS] between them, or TVmaze answers 429 and the tags go missing. */
    private val tagPace = kotlinx.coroutines.sync.Mutex()
    private var lastTagCallAt = 0L
    private const val TAG_GAP_MS = 600L

    private const val TAG_FRESH_MS = 6L * 60 * 60 * 1000
    private const val TAG_MISS_MS = 30L * 60 * 1000

    /** A call that failed (429, no network): tried again soon, not after half an hour like a show TVmaze doesn't know. */
    private const val TAG_FAIL_MS = 2L * 60 * 1000

    private suspend fun pacedTagFetch(url: String): Fetched {
        tagPace.withLock {
            val wait = lastTagCallAt + TAG_GAP_MS - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            lastTagCallAt = System.currentTimeMillis()
        }
        return withContext(Dispatchers.IO) { fetchStatus(url) }
    }

    /** A body, or why there isn't one: [missing] is TVmaze saying it doesn't know the title (404). */
    private class Fetched(val body: String?, val missing: Boolean)

    private fun fetchStatus(url: String): Fetched = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "CouchsideTV/1.0 (AndroidTV)")
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            when {
                resp.isSuccessful -> Fetched(resp.body.string(), missing = false)
                resp.code == 404 -> Fetched(null, missing = true)
                else -> Fetched(null, missing = false)
            }
        }
    }.getOrElse { Fetched(null, missing = false) }

    /**
     * What's coming for a show: "New season soon", "New episode Friday", "Season finale" or "Final season".
     * Null when nothing is, or TVmaze doesn't know the title. Cached for six hours, and a miss for half an
     * hour, so a failed call isn't repeated as the poster scrolls back into view.
     */
    suspend fun showTag(rawTitle: String): ShowTag? {
        val clean = stripTitleNoise(rawTitle)
        if (clean.length < 2) return null
        val key = clean.lowercase()
        val now = System.currentTimeMillis()
        synchronized(tagCache) { tagCache[key] }?.let { hit ->
            val keep = when {
                hit.failed -> TAG_FAIL_MS
                hit.tag == null -> TAG_MISS_MS
                else -> TAG_FRESH_MS
            }
            if (now - hit.at < keep) return hit.tag
        }
        return tagLimit.withPermit {
            // Another poster of the same show may have asked while this one waited.
            synchronized(tagCache) { tagCache[key] }?.takeIf { !it.failed && System.currentTimeMillis() - it.at < TAG_MISS_MS }?.let { return@withPermit it.tag }
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val show = pacedTagFetch("https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed%5B%5D=nextepisode&embed%5B%5D=previousepisode")
            val body = show.body
            val facts = body?.let(ShowTags::parseShow)
            val today = LocalDate.now()
            var failed = body == null && !show.missing
            val tag = if (facts == null) {
                null
            } else {
                val seasons = if (ShowTags.needsSeasons(facts, today)) {
                    val id = runCatching { json.parseToJsonElement(body).jsonObject.int("id") }.getOrNull()
                    val answer = id?.let { pacedTagFetch("https://api.tvmaze.com/shows/$it/seasons") }
                    if (answer != null && answer.body == null) failed = true
                    answer?.body?.let(ShowTags::parseSeasons).orEmpty()
                } else {
                    emptyMap()
                }
                ShowTags.tag(facts, seasons, today)
            }
            synchronized(tagCache) { tagCache[key] = TaggedShow(tag, System.currentTimeMillis(), failed) }
            tag
        }
    }

    /** Strips IPTV prefixes, years, and quality tags so TVMaze/Wikipedia queries match cleanly. */
    fun stripTitleNoise(raw: String): String = raw
        .replace(Regex("^(?:EN|US|UK|4K|UHD|FHD|HD|SD|MULTI)\\s*[-:|]\\s*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\(\\d{4}\\)"), "")
        .replace(Regex("\\[[^\\]]*]"), "")
        .replace(Regex("\\b(2160p|1080p|720p|4K|UHD|HDR|HEVC|NEW)\\b", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun fetch(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "CouchsideTV/1.0 (AndroidTV)")
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.string()
        }
    }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}
