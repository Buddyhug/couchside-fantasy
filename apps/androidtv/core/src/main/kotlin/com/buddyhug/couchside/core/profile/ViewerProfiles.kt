package com.buddyhug.couchside.core.profile

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One person in the house: who the top bar greets, and whose favorites, watchlist and Continue watching show. */
@Serializable
data class ViewerProfile(
    val id: String,
    val name: String,
    /** Which of the avatar colors, counted from 0 (see [ViewerProfiles.COLORS]). */
    val color: Int = 0,
)

/**
 * The people who watch on this Shield, and which of them is watching now. There is always at least one.
 * The first one's data stays where the app kept it before profiles ([ViewerProfiles.scoped]), so
 * nothing moves when profiles turn up.
 */
@Serializable
data class ViewerProfiles(
    val profiles: List<ViewerProfile>,
    val activeId: String,
) {
    val active: ViewerProfile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    val canAdd: Boolean get() = profiles.size < MAX

    fun find(id: String): ViewerProfile? = profiles.firstOrNull { it.id == id }

    /** A new profile, not switched to. A blank name becomes "Viewer N". */
    fun adding(name: String): ViewerProfiles {
        if (!canAdd) return this
        var n = 2
        while (profiles.any { it.id == "p$n" }) n += 1
        val color = (0 until COLORS).firstOrNull { c -> profiles.none { it.color == c } } ?: (profiles.size % COLORS)
        val label = clean(name).ifEmpty { "Viewer ${profiles.size + 1}" }
        return copy(profiles = profiles + ViewerProfile("p$n", label, color))
    }

    /** Renames a profile. A blank name leaves it as it was. */
    fun renaming(id: String, name: String): ViewerProfiles {
        val label = clean(name)
        if (label.isEmpty()) return this
        return copy(profiles = profiles.map { if (it.id == id) it.copy(name = label) else it })
    }

    fun switchedTo(id: String): ViewerProfiles = if (find(id) == null) this else copy(activeId = id)

    /** Without [id]. The last profile can't be removed. When the active one goes, the first left is active. */
    fun removing(id: String): ViewerProfiles {
        if (profiles.size <= 1 || find(id) == null) return this
        val left = profiles.filterNot { it.id == id }
        return ViewerProfiles(left, if (activeId == id) left.first().id else activeId)
    }

    fun toJson(): String = Json.encodeToString(this)

    companion object {
        /** The profile made from what the app already kept, so nothing is lost. */
        const val FIRST_ID = "main"
        const val MAX = 6
        const val COLORS = 6

        /** The only profile, for an app that had none: named after the name typed in Settings, if one was. */
        fun starting(name: String): ViewerProfiles =
            ViewerProfiles(listOf(ViewerProfile(FIRST_ID, clean(name).ifEmpty { "Me" }, 0)), FIRST_ID)

        /** What [toJson] wrote, or null when it can't be read or holds no profile. */
        fun fromJson(text: String?): ViewerProfiles? {
            if (text.isNullOrBlank()) return null
            return try {
                Json { ignoreUnknownKeys = true }.decodeFromString<ViewerProfiles>(text).takeIf { it.profiles.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * The name of a store's preferences file or folder for one profile. The first profile keeps [base]
         * itself, where the data already was.
         */
        fun scoped(base: String, profileId: String): String =
            if (profileId == FIRST_ID) base else "${base}_" + profileId.replace(Regex("[^A-Za-z0-9]"), "")

        private fun clean(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(20)
    }
}
