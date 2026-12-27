package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.model.AppModel

private val TAB_LABELS = mapOf(
    "HOME" to "Home", "LIVE_TV" to "Live TV", "GUIDE" to "Guide", "MOVIES" to "Movies",
    "SHOWS" to "Shows", "SPORTS" to "Sports", "FANTASY" to "Fantasy",
)

/**
 * Settings, Appearance, Tabs & Pages: which tabs the profile watching now sees, and the pages it added
 * (the ready-made Colombia one, or its own, found by words in the category names). Each profile has its own.
 */
@Composable
internal fun TabsEditorScreen(model: AppModel, navigator: Navigator) {
    val focus = rememberFocusMemory("tab:HOME")
    val profile = model.profiles.active
    var note by remember { mutableStateOf<String?>(null) }

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) {
        SettingsRow(title, subtitle, value, modifier = Modifier.remembersFocus(focus, key), onClick = onClick)
    }

    SettingsLayout(icon = SEARCH_ICON, title = "Tabs & Pages for ${profile.name}", note = note) {
        SettingsSection("Tabs") {
            for (name in HomePages.TABS.filter(model::tabAvailable)) {
                val shown = model.tabShown(name)
                row("tab:$name", TAB_LABELS.getValue(name), value = if (shown) "Shown" else "Hidden") {
                    model.setTabHidden(name, shown)
                    note = if (shown) "${TAB_LABELS.getValue(name)} is hidden for ${profile.name}." else null
                }
            }
        }
        SettingsSection("Content") {
            row("spanish", "Spanish Movies & Shows", "Movies and Shows keep to Spanish and Latin categories for ${profile.name}", if (profile.spanishOnly) "On" else "Off") {
                model.setSpanishOnly(!profile.spanishOnly)
            }
            val services = model.sources.filter { it.kind != SourceKind.APP }
            if (services.size > 1 && model.wantsSpanish) {
                val picked = services.firstOrNull { it.id == profile.spanishSourceId }
                row(
                    "spanish-source",
                    "Spanish Service",
                    "Where the Colombia page and Spanish Movies & Shows look first. Press to change",
                    picked?.label ?: "Automatic: ${model.spanishHome?.label ?: "none found"}",
                ) {
                    // Automatic, then each source in turn.
                    model.setSpanishSource(services.getOrNull(services.indexOf(picked) + 1)?.id)
                }
            }
        }
        SettingsSection("Pages") {
            for (page in profile.pages.filter { model.tabAvailable(it.tabName) }) {
                val shown = model.tabShown(page.tabName)
                row("page:${page.slot}", page.title, if (page.isKaraoke) "Song queue, guests add songs from their phones" else "Finds: " + page.words.take(5).joinToString(", "), if (shown) "Shown" else "Hidden") {
                    model.setTabHidden(page.tabName, shown)
                }
                if (!page.isKaraoke) row("words:${page.slot}", "Words for ${page.title}", "Categories whose names hold any of these, separated by commas") {
                    navigator.push(
                        Screen.EnterText(
                            TextEntry("Words for ${page.title}", page.words.joinToString(", ")) {
                                if (HomePages.parseWords(it).isEmpty()) throw EntryProblem("Type at least one word.")
                                model.setPageWords(page.slot, HomePages.parseWords(it))
                            },
                        ),
                    )
                }
                if (!IPTV_ONLY && page.topics.isNotEmpty()) {
                    row("teams:${page.slot}", "Teams on ${page.title}", "Whose games the banners at the top show", page.banners.joinToString(", ") { it.title(page.club) }.ifEmpty { "None" }) {
                        navigator.push(Screen.BannerTeams(page.slot))
                    }
                }
                if (!IPTV_ONLY && page.topics.isNotEmpty() && page.banners.any { it.kind == BannerTeam.RIOS }) {
                    row("club:${page.slot}", "Richard Ríos's Club", "His banner shows this club's games. Change it when he moves", page.club) {
                        navigator.push(Screen.EnterText(TextEntry("His club", page.club) { model.setPageClub(page.slot, it) }))
                    }
                }
                row("rename:${page.slot}", "Rename ${page.title}") {
                    navigator.push(Screen.EnterText(TextEntry("Page name", page.title) { model.renamePage(page.slot, it) }))
                }
                row("remove:${page.slot}", "Remove ${page.title}") {
                    model.removePage(page.slot)
                    note = "${page.title} removed."
                }
            }
            if (profile.pages.size < HomePages.MAX_PAGES) {
                if (profile.pages.none { it.title == "Colombia" }) {
                    row("add:colombia", "Add Colombia Page", "Colombian and Latin movies, shows and live TV from your source") {
                        model.addColombiaPage()
                        note = "Colombia added to the top bar."
                    }
                }
                if (!IPTV_ONLY && profile.pages.none { it.isKaraoke }) {
                    row("add:karaoke", "Add Karaoke Page", "A song queue guests fill from their phones, with turns for each singer") {
                        model.addKaraokePage()
                        note = "Karaoke added. It shows next to Fantasy in the top bar."
                    }
                }
                row("add:own", "Add a Page of Your Own", "A name, then words to find in category names") {
                    var typed = ""
                    navigator.push(
                        Screen.EnterText(
                            TextEntry(
                                "Page name",
                                "",
                                after = {
                                    navigator.push(
                                        Screen.EnterText(
                                            TextEntry("Words to find, separated by commas", "") {
                                                if (HomePages.parseWords(it).isEmpty()) throw EntryProblem("Type at least one word.")
                                                model.addPage(typed, HomePages.parseWords(it))
                                            },
                                        ),
                                    )
                                },
                            ) { typed = it },
                        ),
                    )
                }
            }
        }
    }
}
