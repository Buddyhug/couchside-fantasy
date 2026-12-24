package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.xtream.TitleText
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import java.time.Instant

/** The two kinds of title an Xtream source has besides channels. */
enum class VodKind(val label: String, val one: String) {
    MOVIES("Movies", "movie"),
    SHOWS("Shows", "show"),
}

/** A movie or show on a source, as its poster shows it. */
sealed class PosterItem(
    val sourceId: String,
    val id: Int,
    val title: String,
    val imageUrl: String?,
    val rating: String?,
    /** The source added it, or added to it, in the last two weeks. */
    val isNew: Boolean,
) {
    class Movie(sourceId: String, val movie: XtreamVodStream, isNew: Boolean = false) :
        PosterItem(sourceId, movie.id, TitleText.shown(movie.name), movie.iconUrl, movie.rating, isNew)

    class Show(sourceId: String, val show: XtreamSeries, isNew: Boolean = false) :
        PosterItem(sourceId, show.id, TitleText.shown(show.name), show.coverUrl, show.rating, isNew)

    /** The source's own name for it. */
    val name: String get() = when (this) {
        is Movie -> movie.name
        is Show -> show.name
    }

    /** The category the source has it in. */
    val categoryId: String? get() = when (this) {
        is Movie -> movie.categoryId
        is Show -> show.categoryId
    }

    /** Whether the source says the same of this as of [other]. */
    fun isSameAs(other: PosterItem): Boolean = isNew == other.isNew && when (this) {
        is Movie -> other is Movie && movie == other.movie
        is Show -> other is Show && show == other.show
    }

    /** The title to ask TVmaze about: only a show's. */
    val tagTitle: String? get() = title.takeIf { this is Show }

    // Sources sometimes list a title twice in a category, and a list can't show two rows with one key.
    companion object {
        fun movies(sourceId: String, movies: List<XtreamVodStream>, now: Instant): List<PosterItem> {
            val new = VodPicks.newIds(movies.map { it.id to it.added }, now)
            return movies.distinctBy { it.id }.map { Movie(sourceId, it, it.id in new) }
        }

        fun shows(sourceId: String, shows: List<XtreamSeries>, now: Instant): List<PosterItem> {
            val new = VodPicks.newIds(shows.map { it.id to it.updated }, now)
            return shows.distinctBy { it.id }.map { Show(sourceId, it, it.id in new) }
        }
    }
}
