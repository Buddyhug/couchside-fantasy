package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TrackLabelsTest {
    @Test
    fun namesThatDifferStayAsTheyAre() {
        assertEquals(
            listOf("English", "Spanish"),
            distinctTrackLabels(listOf("English", "Spanish"), listOf(listOf(null, "Stereo"), listOf(null, "5.1"))),
        )
        assertEquals(emptyList<String>(), distinctTrackLabels(emptyList(), emptyList()))
    }

    @Test
    fun detailsAreAddedUntilTracksDiffer() {
        val labels = distinctTrackLabels(
            listOf("English", "English", "English", "Spanish"),
            listOf(
                listOf(null, "Stereo", "AAC"),
                listOf(null, "5.1", "Dolby Digital"),
                listOf(null, "5.1", "Dolby Digital Plus"),
                listOf(null, "5.1", "Dolby Digital"),
            ),
        )
        assertEquals(
            listOf("English · Stereo", "English · 5.1 · Dolby Digital", "English · 5.1 · Dolby Digital Plus", "Spanish"),
            labels,
        )
    }

    @Test
    fun aDetailTheTracksShareIsLeftOut() {
        assertEquals(
            listOf("English · Dolby Digital", "English · Dolby Digital Plus"),
            distinctTrackLabels(
                listOf("English", "English"),
                listOf(listOf("5.1", "Dolby Digital"), listOf("5.1", "Dolby Digital Plus")),
            ),
        )
    }

    @Test
    fun theMostTellingDetailComesFirst() {
        // A description track that's also stereo reads as the description, not as stereo.
        assertEquals(
            listOf("English", "English · Audio description"),
            distinctTrackLabels(
                listOf("English", "English"),
                listOf(listOf(null, "5.1"), listOf("Audio description", "Stereo")),
            ),
        )
    }

    @Test
    fun aTrackWithoutTheDetailKeepsItsName() {
        assertEquals(
            listOf("Captions", "Captions · Forced"),
            distinctTrackLabels(listOf("Captions", "Captions"), listOf(listOf(null), listOf("Forced"))),
        )
    }

    @Test
    fun tracksTheSameInEveryWayAreNumbered() {
        assertEquals(
            listOf("Audio (1)", "French", "Audio (2)", "Audio (3)"),
            distinctTrackLabels(
                listOf("Audio", "French", "Audio", "Audio"),
                listOf(listOf("Stereo"), listOf("Stereo"), listOf("Stereo"), listOf("Stereo")),
            ),
        )
    }

    @Test
    fun eachTrackNeedsItsDetails() {
        assertThrows(IllegalArgumentException::class.java) {
            distinctTrackLabels(listOf("English", "Spanish"), listOf(listOf("Stereo")))
        }
    }
}
