package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Category
import app.sideline.tv.data.Channel
import app.sideline.tv.data.EpgItem
import app.sideline.tv.data.Episode
import app.sideline.tv.data.Movie
import app.sideline.tv.data.MovieInfo
import app.sideline.tv.data.MovieInfoService
import app.sideline.tv.data.ProgressEntry
import app.sideline.tv.data.Series
import app.sideline.tv.data.isEventChannel
import app.sideline.tv.player.Play
import app.sideline.tv.ui.focusRequester
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Small pieces kept from Empire TV's Home, Live TV and Movies screens (those screens are gone).

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Audience rating chip, e.g. "PG-13", "TV-MA". */
@Composable
fun RatingBadge(text: String) {
    Text(text, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.border(1.5.dp, C.Muted, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
}

/** Favourite channel with what's on now and how far through it is. Menu (≡) = channel options. */
@Composable
fun OnNowCard(c: app.sideline.tv.data.Channel, onClick: () -> Unit) {
    val guideVersion by app.sideline.tv.data.FullGuide.version.collectAsState()
    var now by remember(c.key) { mutableStateOf<app.sideline.tv.data.EpgItem?>(null) }
    var next by remember(c.key) { mutableStateOf<app.sideline.tv.data.EpgItem?>(null) }
    SafeEffect(c.key, guideVersion) {
        val items = SidelineApp.repo.epgCached(c)
        val t = System.currentTimeMillis() / 1000
        now = items.firstOrNull { t in it.start until it.end }
        next = items.firstOrNull { it.start >= t }
    }
    FocusCard(onClick = onClick, onMenu = { ChannelMenu.open(c, inFavourites = true) },
        modifier = Modifier.width(300.dp).height(132.dp)) { _ ->
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(14.dp)) {
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                coil.compose.AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(width = 52.dp, height = 30.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                Text(c.name, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            val p = now
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text(p?.title ?: "No guide info", color = if (p != null) C.Text else C.Faint, fontSize = 14.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (p != null) {
                val frac = ((System.currentTimeMillis() / 1000 - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).fracIn(0f, 1f)
                androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(C.Surface2)) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(frac).height(3.dp).background(C.Accent))
                }
                Text("Ends ${timeOf(p.end * 1000)}" + (next?.let { "  ·  Next: ${it.title}" } ?: ""), color = C.Faint, fontSize = 12.sp,
                    maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
fun CategoryItem(
    name: String, selected: Boolean, onMenu: (() -> Unit)? = null, selectOnFocus: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    // Ordinary categories open as you move over them; special entries (guide, search) need an OK press.
    // Name on the left, count on the right; the open category is shown in the accent colour.
    val m = remember(name) { Regex("^(.*?)\\s*\\((\\d+)\\)\\s*$").find(name) }
    val label = m?.groupValues?.get(1) ?: name
    val count = m?.groupValues?.get(2)
    FocusCard(onClick = onClick, onFocus = if (selectOnFocus) onClick else null, onMenu = onMenu, modifier = modifier.fillMaxWidth(), scaleOnFocus = 1.0f, shape = RoundedCornerShape(10.dp)) { f ->
        Box(Modifier.matchParentSize().background(when { f -> C.Surface2; selected -> C.Accent.copy(alpha = 0.14f); else -> C.Bg }))
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = when { f -> C.Text; selected -> C.Accent; else -> C.Muted }, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected || f) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f))
            if (count != null) Text(count, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
        }
    }
}
