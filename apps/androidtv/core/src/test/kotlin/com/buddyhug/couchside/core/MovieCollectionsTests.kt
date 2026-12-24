package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.vod.MovieCollections
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MovieCollectionsTests {
    private val today = "2026-12-01"

    private val list = MovieCollections.decode(
        """{"building":false,"later":1,"collections":[
          {"id":"mcu","name":"Marvel Cinematic Universe","parts":[
            {"title":"Iron Man","date":"2008-04-30"},{"title":"The Avengers","names":["Avengers Assemble","Los Vengadores"],"date":"2012-04-25"}]},
          {"id":"86311","name":"The Avengers","overview":"Heroes.","parts":[
            {"title":"The Avengers","names":["Avengers Assemble","Los Vengadores"],"date":"2012-04-25"},
            {"title":"Avengers: Age of Ultron","date":"2015-04-22"},
            {"title":"Avengers: Endgame","date":"2019-04-24"},
            {"title":"Avengers: Doomsday","date":"2026-12-16"},{"title":"Avengers: Secret Wars"}]},
          {"id":"91361","name":"Halloween","parts":[{"title":"Halloween","date":"1978-10-24"},{"title":"Halloween II","date":"1981-10-30"},{"title":"Halloween","date":"2018-10-18"}]},
          {"id":"1","name":"Wonder Woman","parts":[{"title":"Wonder Woman","date":"2017-05-30"},{"title":"Wonder Woman 1984","date":"2020-12-16"}]}]}""",
    )!!

    private fun find(vararg names: String) = list.find(names.toList()) { it }

    @Test
    fun `finds a series under the names a provider gives it, in the order the movies came out`() {
        val found = find("EN - Avengers: Endgame (2019) 4K MULTI", "Heat (1995)", "|EN| Avengers Age Of Ultron 2015", "EN - The Avengers (2012)")
        assertEquals(listOf("The Avengers"), found.map { it.collection.name })
        val avengers = found.single()
        assertEquals(listOf("EN - The Avengers (2012)", "|EN| Avengers Age Of Ultron 2015", "EN - Avengers: Endgame (2019) 4K MULTI"), avengers.here.map { it.second })
        assertEquals("3 movies", avengers.countText(today))
        assertEquals("2012 – 2019", avengers.yearsText(today))
        assertEquals(listOf("Avengers: Doomsday (2026, not out yet)", "Avengers: Secret Wars (not out yet)"), avengers.missingLines(today))
        assertEquals("3 of 4 movies", avengers.countText("2026-12-24"))
    }

    @Test
    fun `a movie can be in two series, and one movie isn't a series`() {
        assertEquals(listOf("Marvel Cinematic Universe", "The Avengers"), find("Iron Man", "Los Vengadores", "Avengers: Endgame").map { it.collection.name })
        assertTrue(find("Avengers: Endgame", "Iron Man").isEmpty())
    }

    @Test
    fun `the year tells movies of one name apart`() {
        // The Avengers of 1998 is another movie.
        assertTrue(find("The Avengers (1998)", "Avengers: Endgame (2019)").isEmpty())
        val halloween = find("Halloween (2018)", "Halloween 2 (1981)", "Halloween (1978)").single()
        assertEquals(listOf("Halloween (1978)", "Halloween 2 (1981)", "Halloween (2018)"), halloween.items)
        assertEquals(listOf("Wonder Woman (2017)", "Wonder Woman 1984"), find("Wonder Woman 1984", "Wonder Woman (2017)").single().items)
    }

    @Test
    fun `of several copies, the one that isn't dubbed and has its year wins`() {
        val found = list.find(listOf("FR - Avengers: Endgame (2019)", "Avengers: Endgame", "EN - Avengers: Endgame (2019)", "FR - The Avengers (2012)"), { it.startsWith("FR") }) { it }
        assertEquals(listOf("FR - The Avengers (2012)", "EN - Avengers: Endgame (2019)"), found.single().here.map { it.second })
    }

    @Test
    fun `names are compared by what providers and TMDB agree on`() {
        fun same(a: String, b: String) = assertEquals(MovieCollections.key(a), MovieCollections.key(b))
        same("Rocky II", "Rocky 2 (1979)")
        same("Dune: Part Two", "EN - Dune Part 2 (2024) [4K]")
        same("Fast & Furious", "Fast and Furious")
        same("Guardians of the Galaxy Vol. 2", "Guardians of the Galaxy Volume 2")
        same("Star Wars: Episode IV - A New Hope", "Star Wars Episode 4 A New Hope")
        assertEquals("the", MovieCollections.key("The"))
        assertNull(MovieCollections.yearIn("Se7en (Extended)"))
        assertEquals(1995, MovieCollections.yearIn("Se7en (1995) (4K)"))
        assertNull(MovieCollections.decode("not json"))
    }
}
