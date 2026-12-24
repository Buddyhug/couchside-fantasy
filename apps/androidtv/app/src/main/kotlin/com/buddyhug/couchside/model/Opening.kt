package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.Kept
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.profile.ViewerProfiles
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamFiles
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.data.ProfileContents
import com.buddyhug.couchside.data.ProfileLibrary
import com.buddyhug.couchside.data.SourceStore
import java.time.Instant

/** What the Shield had saved when the app opened, for [AppModel] to start with. */
class SavedState(
    val profiles: ViewerProfiles,
    /** What the profile watching now keeps. */
    val contents: ProfileContents,
    /** Null when they couldn't be read. */
    val sources: List<SourceConfig>?,
) {
    /** The ones the profile watching now shows. */
    val shownSources: List<SourceConfig> get() = sources.orEmpty().filter { profiles.active.showsSource(it.id) }

    companion object {
        /** Reads several files, and asks the Shield's Keystore to unseal one: not for the main thread. */
        fun read(store: SourceStore, library: ProfileLibrary): SavedState {
            val profiles = library.load()
            val sources = try {
                store.load()
            } catch (e: Exception) {
                null
            }
            return SavedState(profiles, library.open(profiles.activeId).load(), sources)
        }
    }
}

/**
 * What the first screen shows out of the sources' lists, as they sent them last: the top movies and
 * shows, and the channels played lately. With it, Home's first frame is the whole page. What isn't
 * here loads as it does on any other screen.
 */
class FirstLists private constructor(
    /** What the lists here leave out. */
    val filter: ChannelFilter,
    val titles: List<Titles>,
    /** The movie the hero starts on. */
    val movie: Movie?,
    /** Each source's folders, by its id. */
    val folders: Map<String, Kept<List<SourceFolder>>>,
    val channels: List<Channels>,
) {
    /** The hero's first picture, when it's a wide one. */
    val picture: String? = movie?.details?.value?.wideUrl
        ?: (titles.firstOrNull()?.top?.items?.firstOrNull() as? PosterItem.Show)?.show?.backdropUrl

    /** One kind of title on a source: its categories, and the top ten out of [category] with all that's in it. */
    class Titles(
        val kind: VodKind,
        val sourceId: String,
        val categories: Kept<List<XtreamCategory>>,
        val category: XtreamCategory,
        val posters: Kept<List<PosterItem>>,
        val top: TopTen,
    )

    class Movie(val sourceId: String, val id: Int, val details: Kept<XtreamVodInfo>)

    /** A folder's channels, and the same with the [filter]. */
    class Channels(val sourceId: String, val folderId: String, val list: Kept<LoadedChannels>, val filtered: LoadedChannels)

    companion object {
        /** Reads them from [files], off the main thread. */
        fun read(files: XtreamFiles, saved: SavedState, filter: ChannelFilter): FirstLists {
            val sources = saved.shownSources.filter { it.kind == SourceKind.XTREAM }
            val titles = sources.firstOrNull()?.let { source -> VodKind.entries.mapNotNull { titles(files, it, source.id, filter) } }.orEmpty()
            val first = titles.firstOrNull { it.kind == VodKind.MOVIES }?.run { top.items.firstOrNull() }
            val folders = HashMap<String, Kept<List<SourceFolder>>>()
            for (source in sources) {
                files.read(XtreamFileKind.CHANNEL_CATEGORIES, source.id)?.let { kept ->
                    folders[source.id] = kept.of { rows -> rows.map { SourceFolder(it.id, it.name) } }
                }
            }
            return FirstLists(
                filter,
                titles,
                first?.let { item ->
                    val details = files.read(XtreamFileKind.MOVIE_DETAILS, item.sourceId, item.id.toString())
                    details?.value?.singleOrNull()?.let { Movie(item.sourceId, item.id, Kept(it, details.at)) }
                },
                folders,
                saved.contents.recent.entries.map { it.sourceId to it.folderId }.distinct().mapNotNull { (sourceId, folderId) ->
                    val all = folders[sourceId]?.value ?: return@mapNotNull null
                    val list = files.read(XtreamFileKind.CHANNELS, sourceId, folderId)?.of { LoadedChannels.of(all, it, folderId) }
                    list?.let { Channels(sourceId, folderId, it, it.value.filtered(filter)) }
                },
            )
        }

        private fun titles(files: XtreamFiles, kind: VodKind, sourceId: String, filter: ChannelFilter): Titles? {
            val categories = when (kind) {
                VodKind.MOVIES -> files.read(XtreamFileKind.MOVIE_CATEGORIES, sourceId)
                VodKind.SHOWS -> files.read(XtreamFileKind.SHOW_CATEGORIES, sourceId)
            } ?: return null
            val category = VodPicks.topCategory(categories.value, filter) ?: return null
            val now = Instant.now()
            val posters = when (kind) {
                VodKind.MOVIES -> files.read(XtreamFileKind.MOVIES, sourceId, category.id)?.of { PosterItem.movies(sourceId, it, now) }
                VodKind.SHOWS -> files.read(XtreamFileKind.SHOWS, sourceId, category.id)?.of { PosterItem.shows(sourceId, it, now) }
            } ?: return null
            return Titles(kind, sourceId, categories, category, posters, TopTen.of(category, posters.value))
        }

        private fun <A, B> Kept<A>.of(make: (A) -> B) = Kept(make(value), at)
    }
}
