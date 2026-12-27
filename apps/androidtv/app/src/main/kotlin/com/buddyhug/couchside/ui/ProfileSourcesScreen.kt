package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.model.AppModel

/**
 * Which of the TV's sources one profile shows. One that's off is left out of Live TV, the Guide, Movies,
 * Shows, Search and Sports there; its login, and the profile's favorites on it, stay for when it's on again.
 * Search can look in them too, when the profile asks for that.
 */
@Composable
internal fun ProfileSourcesScreen(profileId: String, model: AppModel, onClose: () -> Unit) {
    val profile = model.profiles.find(profileId)
    if (profile == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val focus = rememberFocusMemory("source:${model.savedSources.firstOrNull()?.id}")
    var note by remember { mutableStateOf<String?>(null) }

    SettingsLayout(icon = SettingsCategory.SOURCES.icon, title = "Sources for ${profile.name}", note = note) {
        SettingsSection("Shown for ${profile.name}") {
            for (source in model.savedSources) {
                val shown = profile.showsSource(source.id)
                SettingsRow(
                    source.label,
                    summary(source),
                    if (shown) "On" else "Off",
                    modifier = Modifier.remembersFocus(focus, "source:${source.id}"),
                ) {
                    note = when {
                        !model.setSourceHidden(profileId, source, hidden = shown) -> "${profile.name} needs at least one source on."
                        shown -> "${source.label} is off for ${profile.name}. Other profiles still see it."
                        else -> "${source.label} is on for ${profile.name}."
                    }
                }
            }
        }
        SettingsSection("Search") {
            SettingsRow(
                "Search Sources That Are Off",
                "Finds their channels, movies and shows too. They stay out of every other page",
                if (profile.searchesHidden) "On" else "Off",
                modifier = Modifier.remembersFocus(focus, "search"),
            ) {
                model.setSearchesHidden(profileId, !profile.searchesHidden)
                note = if (profile.searchesHidden) "Search keeps to the sources that are on." else "Search looks in every source for ${profile.name}."
            }
            if (!com.buddyhug.couchside.BuildConfig.IPTV_ONLY) SettingsRow(
                "AI Search",
                "Ask for something like “a funny heist movie in Spanish”. Each new ask is billed to the key on your bridge",
                if (profile.asksAi) "On" else "Off",
                modifier = Modifier.remembersFocus(focus, "ai"),
            ) {
                model.setAsksAi(profileId, !profile.asksAi)
                note = if (profile.asksAi) "Search only finds names for ${profile.name}." else "Search can ask AI for ${profile.name}."
            }
        }
    }
}

/** What a page says when the profile watching now shows no source of the kind it [needs] to [use] it. */
internal fun noSourceText(model: AppModel, use: String, needs: (SourceConfig) -> Boolean): String {
    val hidden = model.savedSources.filter(needs)
    return when {
        hidden.isNotEmpty() -> "${hidden.joinToString(" and ") { it.label }} ${if (hidden.size == 1) "is" else "are"} off for " +
            "${model.profiles.active.name}. Turn ${if (hidden.size == 1) "it" else "one"} on in Settings, Sources & Channels, to $use."
        else -> "Add an Xtream source in Settings to $use."
    }
}
