package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.profile.ViewerProfile
import com.buddyhug.couchside.model.AppModel

/** The avatar colors, in the order [ViewerProfile.color] counts them. */
private val AvatarColors = listOf(
    Color(0xFF3CF0A0), Color(0xFFF0A63C), Color(0xFF7C8CFF), Color(0xFFFF6B8B), Color(0xFF4FC3F7), Color(0xFFC792EA),
)

internal fun avatarColor(profile: ViewerProfile): Color = AvatarColors[profile.color.mod(AvatarColors.size)]

/**
 * "Who's watching?": one tile for each person, and Add profile. OK picks a profile and shows its favorites,
 * watchlist and Continue watching; holding OK renames it, picks its sources or deletes it. [onDone] runs after one is picked.
 */
@Composable
fun ProfilesScreen(model: AppModel, navigator: Navigator, onDone: () -> Unit) {
    val profiles = model.profiles
    var menuFor by remember { mutableStateOf<ViewerProfile?>(null) }
    var confirmDelete by remember { mutableStateOf<ViewerProfile?>(null) }
    val activeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { activeFocus.requestFocus() } }

    Box(Modifier.fillMaxSize().padding(horizontal = 96.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Who's watching?", color = Palette.text, fontSize = 40.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Each person gets their own favorites, watchlist and Continue watching.",
                color = Palette.mute,
                fontSize = 16.sp,
            )
            Spacer(Modifier.height(44.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Top) {
                profiles.profiles.forEach { profile ->
                    ProfileTile(
                        name = profile.name,
                        initial = profile.name.firstOrNull()?.uppercase() ?: "?",
                        color = avatarColor(profile),
                        current = profile.id == profiles.activeId,
                        modifier = if (profile.id == profiles.activeId) Modifier.focusRequester(activeFocus) else Modifier,
                        onLongClick = { menuFor = profile },
                    ) {
                        model.chooseProfile(profile.id)
                        onDone()
                    }
                }
                if (profiles.canAdd) {
                    ProfileTile(name = "Add profile", initial = "+", color = Color(0x33FFFFFF), current = false) {
                        navigator.push(Screen.EnterText(TextEntry("New profile name", "") { model.addProfile(it) }))
                    }
                }
            }
            Spacer(Modifier.height(36.dp))
            Text(if (model.savedSources.size > 1) "Hold OK on a profile to rename it, choose its sources or delete it." else "Hold OK on a profile to rename or delete it.", color = Palette.dim, fontSize = 14.sp)
        }
    }

    menuFor?.let { profile ->
        ActionMenu(
            title = profile.name,
            actions = buildList {
                add(MenuAction("Rename") {
                    menuFor = null
                    navigator.push(Screen.EnterText(TextEntry("Profile name", profile.name) { model.renameProfile(profile.id, it) }))
                })
                if (model.savedSources.size > 1) {
                    add(MenuAction("Choose sources") {
                        menuFor = null
                        navigator.push(Screen.ProfileSources(profile.id))
                    })
                }
                if (profiles.profiles.size > 1) {
                    add(MenuAction("Delete profile", Palette.hot) {
                        menuFor = null
                        confirmDelete = profile
                    })
                }
            },
            onDismiss = { menuFor = null },
        )
    }
    confirmDelete?.let { profile ->
        ActionMenu(
            title = "Delete ${profile.name} and their favorites, watchlist and Continue watching?",
            actions = listOf(
                MenuAction("Keep ${profile.name}") { confirmDelete = null },
                MenuAction("Delete", Palette.hot) {
                    confirmDelete = null
                    model.removeProfile(profile.id)
                },
            ),
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun ProfileTile(
    name: String,
    initial: String,
    color: Color,
    current: Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.width(176.dp),
        shape = RoundedCornerShape(20.dp),
        color = if (current) Palette.selected else Color.Transparent,
        grow = 1.06f,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(112.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                Text(initial, color = Color(0xFF211D18), fontSize = 52.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                name,
                color = RowInk.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
