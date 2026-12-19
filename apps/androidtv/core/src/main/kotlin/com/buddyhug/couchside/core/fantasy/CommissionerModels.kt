package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CommissionerPost(
    val id: String,
    val leagueId: String = "all",
    val title: String,
    val body: String,
    val category: String = "update",
    val pinned: Boolean = false,
    val author: String = "Commissioner",
    val createdAt: String = "",
)

@Serializable
data class CommissionerFeed(
    val posts: List<CommissionerPost> = emptyList(),
    val pinRequired: Boolean = false,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun fromJson(text: String): CommissionerFeed = try {
            json.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            CommissionerFeed()
        }
    }
}
