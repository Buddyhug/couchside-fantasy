package com.buddyhug.couchside.core

/**
 * One copy of each text that the rows of a list say over and over: a category's id, "mkv", a rating.
 * A provider's list has tens of thousands of rows and a TV box has little memory, so they share it.
 * It isn't for text that's a row's own, such as a name: that would only be a second list of them all.
 */
internal class Repeated {
    private val seen = HashMap<String, String>()

    /** [text], or the one like it that was here first. */
    fun once(text: String?): String? = if (text == null) null else seen.getOrPut(text) { text }
}
