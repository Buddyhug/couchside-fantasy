package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.profile.SpanishService
import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SpanishServiceTest {
    private val general = listOf("USA| Latin", "USA| News", "USA| Sports", "USA| Movies", "UK| Sports", "CA| Entertainment", "24/7 Shows", "USA| Latin Univision")
    private val spanish = listOf("Deportes", "Noticias", "Colombia", "México", "Cine Acción", "24/7", "Infantil", "Kids")

    @Test
    fun `the service with mostly Spanish names is the Spanish one, whichever was added first`() {
        assertEquals("new", SpanishService.find(listOf("old" to general, "new" to spanish)))
        assertEquals("new", SpanishService.find(listOf("new" to spanish, "old" to general)))
    }

    @Test
    fun `a general service with a few Latin folders isn't one, nor is one that gave no names`() {
        assertNull(SpanishService.find(listOf("old" to general, "down" to emptyList())))
    }

    @Test
    fun `its folders come Colombia first, then what the page finds, then the rest, with no adult ones`() {
        val page = CustomPage(1, "Colombia", HomePages.COLOMBIA_WORDS)
        assertEquals(
            listOf("Colombia", "CO | Caracol", "Telenovelas", "Deportes", "Infantil"),
            SpanishService.ordered(listOf("Deportes", "Adultos XXX", "Colombia", "Telenovelas", "Infantil", "CO | Caracol"), page) { it },
        )
    }

    @Test
    fun `the picked service is kept with the profile, and an older save has none`() {
        val picked = ViewerProfiles.starting("Me").settingSpanishSource("main", "abc")
        assertEquals("abc", ViewerProfiles.fromJson(picked.toJson())!!.active.spanishSourceId)
        assertNull(picked.settingSpanishSource("main", null).active.spanishSourceId)
        assertNull(ViewerProfiles.fromJson("""{"profiles":[{"id":"main","name":"Me"}],"activeId":"main"}""")!!.active.spanishSourceId)
    }
}
