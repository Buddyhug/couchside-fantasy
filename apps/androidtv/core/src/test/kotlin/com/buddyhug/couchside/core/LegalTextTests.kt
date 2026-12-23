package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.LegalText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LegalTextTests {
    @Test
    fun yahooAttributionIsTheWordingYahooAsks() {
        assertEquals("Fantasy data provided by Yahoo Fantasy", LegalText.YAHOO_ATTRIBUTION)
    }
}
