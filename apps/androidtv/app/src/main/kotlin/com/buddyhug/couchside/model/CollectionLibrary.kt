package com.buddyhug.couchside.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.vod.FilledCollection
import com.buddyhug.couchside.core.vod.VodCollections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.time.Duration

/** The bridge's collections, and which of their titles the sources have ([VodCollections.find]). */
internal class FoundCollections(private val answer: VodCollections, private val found: List<PosterItem?>) {
    /** The collections to show: of [kind] alone, or of movies and shows together for null. */
    fun shown(kind: VodKind?): List<FilledCollection<PosterItem>> = answer.fill(found) { item ->
        when (kind) {
            null -> true
            VodKind.MOVIES -> item is PosterItem.Movie
            VodKind.SHOWS -> item is PosterItem.Show
        }
    }
}

/**
 * The themed collections under the search bar: the bridge's lists, found by name in the movies and shows of the
 * sources that searches look in. A profile that keeps to Spanish gets them out of its Spanish categories, or
 * all of its Spanish service. They're kept, so Search opens on them the next time. Use it from the main thread.
 */
@Stable
internal class CollectionLibrary(private val model: AppModel) {
    /** Where they come from (the bridge); set by the app once it has one. Null when it can't be asked. */
    var source: (suspend (spanish: Boolean) -> VodCollections?)? = null

    private data class Key(val spanish: Boolean, val sourceIds: List<String>, val homeId: String?, val filter: ChannelFilter)

    private class Kept(val key: Key, val answer: VodCollections, val lists: List<WeakReference<List<PosterItem>>>, val found: FoundCollections)

    private class Answer(val value: VodCollections, val at: Long)

    private var kept: Kept? by mutableStateOf(null)
    private val answers = HashMap<Boolean, Answer>()

    private fun key() = Key(
        model.profiles.active.spanishOnly,
        model.searchSources.filter { it.kind == SourceKind.XTREAM }.map { it.id },
        model.spanishHome?.id,
        model.channelFilter,
    )

    /** What was found last for the profile watching now, or null. */
    val found: FoundCollections? get() = kept?.takeIf { it.key == key() }?.found

    /** Finds them, or brings them up to date. What's here stays when the bridge can't be reached. */
    suspend fun load() {
        val key = key()
        val sources = model.searchSources.filter { it.kind == SourceKind.XTREAM }
        if (sources.isEmpty()) return
        val answer = answer(key.spanish) ?: return
        val lists = coroutineScope {
            sources.flatMap { source -> VodKind.entries.map { kind -> async { titles(kind, source, key) } } }.awaitAll()
        }
        // It's tens of thousands of names to go through, for the same answer while the lists are the same.
        val whole = lists.map { it.whole }
        kept?.let { old ->
            if (old.key == key && old.answer === answer && old.lists.size == whole.size && whole.indices.all { whole[it] === old.lists[it].get() }) return
        }
        // A source that didn't answer this time has nothing to say about what's gone.
        if (whole.all { it.isEmpty() }) return
        val found = withContext(Dispatchers.Default) {
            val foreign = lists.flatMapTo(HashSet()) { it.foreign }
            val kinds = VodKind.entries.associateWith { kind -> lists.filter { it.kind == kind }.flatMap { it.kept() } }
            answer.find(kinds.getValue(VodKind.MOVIES), kinds.getValue(VodKind.SHOWS), PosterItem::name) { item ->
                if (key.spanish) return@find false
                val mark = ChannelFilter.countryMark(item.name)
                if (mark != null) mark !in ChannelFilter.ENGLISH else Triple(item is PosterItem.Movie, item.sourceId, item.categoryId) in foreign
            }
        }
        kept = Kept(key, answer, whole.map { WeakReference(it) }, FoundCollections(answer, found))
    }

    private suspend fun answer(spanish: Boolean): VodCollections? {
        val now = System.nanoTime()
        val old = answers[spanish]
        if (old != null && now - old.at < KEEP.toNanos()) return old.value
        val new = source?.invoke(spanish) ?: return old?.value
        answers[spanish] = Answer(new, now)
        return new
    }

    /** A source's titles of a kind: [whole] is all of them, and [kept] the ones collections may have. */
    private class Titles(
        val kind: VodKind,
        val whole: List<PosterItem>,
        /** Categories marked for a country where another language is spoken. */
        val foreign: Set<Triple<Boolean, String, String?>>,
        val kept: () -> List<PosterItem>,
    )

    private suspend fun titles(kind: VodKind, source: SourceConfig, key: Key): Titles {
        val whole = orNull { model.vod.posters(kind, source, null) }.orEmpty()
        val categories = orNull { model.vod.categories(kind, source) }.orEmpty()
        // A Spanish service is Spanish whatever it calls its categories.
        val spanishOnly = key.spanish && source.id != key.homeId
        val popular = if (spanishOnly) model.spanishPicks(source, kind, SPANISH_PICKS) else emptyList()
        return withContext(Dispatchers.Default) {
            val out = categories.filter { ChannelFilter.isAdult(it.name) || (!key.spanish && key.filter.hidesFolder(it.name)) }.mapTo(HashSet<String?>()) { it.id }
            val spanish = if (spanishOnly) categories.filter { HomePages.isSpanish(it.name) }.mapTo(HashSet<String?>()) { it.id } else null
            val foreign = categories.filter { c -> ChannelFilter.countryMark(c.name)?.let { it !in ChannelFilter.ENGLISH } == true }
                .mapTo(HashSet()) { Triple(kind == VodKind.MOVIES, source.id, it.id as String?) }
            Titles(kind, whole, foreign) {
                whole.filter { it.categoryId !in out && (spanish == null || it.categoryId in spanish) } + popular.filter { it.categoryId !in out }
            }
        }
    }

    private companion object {
        /** The bridge reads TMDB twice a day. */
        val KEEP: Duration = Duration.ofHours(6)
        const val SPANISH_PICKS = 300
    }
}
