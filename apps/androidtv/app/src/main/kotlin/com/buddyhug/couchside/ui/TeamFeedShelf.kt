package com.buddyhug.couchside.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.fantasy.VodExtras
import com.buddyhug.couchside.core.sports.TeamFeed
import com.buddyhug.couchside.model.PageFeed
import java.time.Instant

internal fun feedKey(feed: PageFeed, item: TeamFeed.Item) = "feed:${feed.about}:${item.url}"

/** The latest headlines and clips about one team. OK opens a story, or plays a clip in the YouTube app. */
@Composable
internal fun TeamFeedShelf(feed: PageFeed, navigator: Navigator, focus: FocusMemory) {
    val context = LocalContext.current
    TileShelf("${feed.title} · news and clips", feed.items, { feedKey(feed, it) }, focus) { item, modifier ->
        FeedCard(item, modifier) {
            val clip = item.clip
            if (clip != null) openYouTube(context, clip, "Install the YouTube app on this TV to watch clips.") else navigator.push(Screen.Story(item))
        }
    }
}

@Composable
private fun FeedCard(item: TeamFeed.Item, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.width(232.dp).height(212.dp), shape = RoundedCornerShape(14.dp), clips = true) {
        Column {
            Box(Modifier.fillMaxWidth().height(118.dp).background(Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
                // Under the picture, for a story that has none.
                Text(
                    item.source,
                    color = RowInk.mute,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                if (item.image != null) AsyncImage(model = item.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (item.clip != null) {
                    Box(Modifier.size(40.dp).background(Color(0xB3000000), CircleShape), contentAlignment = Alignment.Center) { LineIcon(PLAY_MARK, 24.dp, Color.White) }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, color = RowInk.text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(item.byline(Instant.now()), color = RowInk.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A headline up close: what its feed says of it, and a code to read the whole story on a phone. */
@Composable
internal fun StoryScreen(item: TeamFeed.Item) {
    Row(Modifier.fillMaxSize().padding(horizontal = SIDE, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (item.image != null) {
                AsyncImage(
                    model = item.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(18.dp)),
                )
            }
            Text(item.title, color = Palette.text, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text(item.byline(Instant.now()), color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            item.summary?.let { Text(it, color = Palette.mute, fontSize = 17.sp, lineHeight = 24.sp, maxLines = 5, overflow = TextOverflow.Ellipsis) }
        }
        Column(Modifier.width(230.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            QrCode(item.url, Modifier.size(210.dp))
            Text("Scan to read it on your phone", color = Palette.mute, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Hands a video to the TV's YouTube app, or says [missing] when there's none. */
internal fun openYouTube(context: Context, id: String, missing: String) {
    val opened = listOf(VodExtras.appUri(id), VodExtras.watchUrl(id)).any { uri ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
    if (!opened) Toast.makeText(context, missing, Toast.LENGTH_LONG).show()
}

private const val PLAY_MARK = "M8 5.5v13l10.5-6.5z"
