package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.vod.VodCollections
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VodCollectionsTest {
    private val all = VodCollections.decode(
        """{"titles":[
          {"kind":"movie","title":"The Lion King","year":"1994","backdrop":"/lion94.jpg"},
          {"kind":"movie","title":"Skyfall","year":"2012","backdrop":"/sky.jpg"},
          {"kind":"movie","title":"The Lives of Others","original":"Das Leben der Anderen","year":"2006","backdrop":"/lives.jpg"},
          {"kind":"movie","title":"The Lion King","year":"2019","backdrop":"/lion19.jpg"},
          {"kind":"tv","title":"Fargo","year":"2014"},
          {"kind":"movie","title":"Fargo","year":"1996","backdrop":"/fargo.jpg"}],
        "collections":[
          {"id":"spies","title":"Spies","tint":"#1b2a5e","titles":[1,2,4]},
          {"id":"known","title":"Known","tint":"#000000","justWatch":true,"titles":[1,0,3,5],"later":"field"},
          {"id":"tiny","title":"Tiny","titles":[2]}]}""",
    )!!

    private fun find(movies: List<String>, shows: List<String> = emptyList(), foreign: (String) -> Boolean = { false }) = all.find(movies, shows, { it }, foreign)

    @Test
    fun `finds titles by either name, movies and shows apart`() {
        assertEquals(
            listOf(null, "EN - Skyfall (2012)", "Das Leben der Anderen", null, "Fargo", null),
            find(listOf("EN - Skyfall (2012)", "Das Leben der Anderen", "Something Else"), listOf("Fargo", "Skyfall")),
        )
    }

    @Test
    fun `a year tells a remake from the original, and without one it's the better known`() {
        val found = find(listOf("The Lion King (2019)", "The Lion King", "Skyfall (1950)"))
        assertEquals("The Lion King", found[0])
        assertEquals("The Lion King (2019)", found[3])
        assertNull(found[1])
        assertEquals("Fargo (1997)", find(listOf("Fargo (1997)"))[5])
    }

    @Test
    fun `of several copies, one in another language comes last`() {
        val found = find(listOf("FR - Skyfall (2012)", "Skyfall", "Skyfall (2012)", "Skyfall [4K]")) { it.startsWith("FR") }
        assertEquals("Skyfall (2012)", found[1])
        assertEquals("FR - Skyfall", find(listOf("FR - Skyfall")) { true }[1])
    }

    @Test
    fun `small collections are left out, and each tile has a picture of its own`() {
        val found = find(listOf("Skyfall", "The Lives of Others", "The Lion King", "Fargo"), listOf("Fargo"))
        val filled = all.fill(found, fewest = 2)
        assertEquals(listOf("spies", "known"), filled.map { it.collection.id })
        assertEquals(listOf("Skyfall", "The Lives of Others", "Fargo"), filled[0].items)
        assertEquals("https://image.tmdb.org/t/p/w780/sky.jpg", filled[0].pictureUrl)
        // Skyfall comes first here too, but its picture is on the tile before.
        assertEquals("https://image.tmdb.org/t/p/w780/lion94.jpg", filled[1].pictureUrl)
        assertEquals(listOf("tiny"), all.fill(found, fewest = 1) { it.startsWith("The Lives") }.map { it.collection.id }.drop(1))
    }

    @Test
    fun `a broken answer is none, and a tint is a color or nothing`() {
        assertNull(VodCollections.decode("<html>"))
        assertEquals(0xFF1B2A5E, VodCollections.argb("#1b2a5e"))
        assertNull(VodCollections.argb("red"))
    }
}
