package com.buddyhug.couchside.core.profile

import com.buddyhug.couchside.core.channels.ChannelFilter

/**
 * Tells a TV service made for Spanish speakers from a general one that has some Spanish folders, by how
 * many of its folder and category names are in Spanish.
 */
object SpanishService {
    /** The share of a service's names that has to be Spanish for all of it to count as Spanish. */
    private const val MOSTLY = 0.4

    /** Spanish words for what a folder holds, which a general service writes in English. */
    private val WORDS = NameWords(
        HomePages.COLOMBIA_WORDS + listOf(
            "deportes", "noticias", "accion", "comedia", "infantil", "estrenos", "documental", "entretenimiento", "ninos",
            "cultura", "musica", "religios", "ciencia ficcion", "animacion", "suspenso", "clasicas", "canales", "nacionales",
            "internacionales", "argentin", "peru", "chile", "ecuador", "venezuela", "dominican", "puerto rico", "centroamerica", "espana",
        ),
    )

    /** How much of [names] is Spanish: 0 for none of it, 1 for all. */
    fun share(names: List<String>): Double =
        if (names.isEmpty()) 0.0 else names.count { WORDS.areIn(NameWords.plain(it)) }.toDouble() / names.size

    /** The most Spanish of [services], by their folder and category names, or null when none is mostly Spanish. */
    fun <T> find(services: List<Pair<T, List<String>>>): T? =
        services.map { (service, names) -> service to share(names) }
            .filter { it.second >= MOSTLY }
            .maxByOrNull { it.second }
            ?.first

    /**
     * A Spanish service's folders or categories as [page] shows them: Colombia's own first, then the others
     * the page's words find, then the rest. Adult ones are left out.
     */
    fun <T> ordered(items: List<T>, page: CustomPage, nameOf: (T) -> String): List<T> =
        items.filter { !ChannelFilter.isAdult(nameOf(it)) }.sortedBy {
            val name = nameOf(it)
            when {
                COLOMBIA.areIn(NameWords.plain(name)) -> 0
                page.matches(name) -> 1
                else -> 2
            }
        }

    private val COLOMBIA = NameWords(listOf("colombia", "colombian", "caracol", "rcn", "co", "col"))
}
