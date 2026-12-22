package app.sideline.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Channel
import app.sideline.tv.data.Cheesy
import app.sideline.tv.data.CheesyWatch
import app.sideline.tv.data.Discover
import app.sideline.tv.data.EpgItem
import app.sideline.tv.data.Reminder
import app.sideline.tv.data.TmdbApi
import app.sideline.tv.ui.C
import app.sideline.tv.ui.CheesyRateDialog
import app.sideline.tv.ui.Chip
import app.sideline.tv.ui.FocusCard
import app.sideline.tv.ui.LocalPosterFill
import app.sideline.tv.ui.Pill
import app.sideline.tv.ui.PosterCard
import app.sideline.tv.ui.SafeEffect
import app.sideline.tv.ui.Serif
import app.sideline.tv.ui.TvDialog
import app.sideline.tv.ui.TvRow
import app.sideline.tv.ui.dayTimeIfNotToday
import app.sideline.tv.ui.focusRequester
import app.sideline.tv.ui.fracIn
import app.sideline.tv.ui.produceSafe
import app.sideline.tv.ui.ratingText
import app.sideline.tv.ui.rememberSafeScope
import app.sideline.tv.ui.timeOf
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * OK on live TV: what's on, like a movie's page. Poster, times, story, then ▼ for the cast.
 * Pressing an actor lists their Christmas and Romance movies you can watch (on demand or on TV).
 */
@Composable
fun LiveInfoPage(c: Channel, epg: List<EpgItem>, onClose: () -> Unit, onChannels: () -> Unit, onTune: (Channel) -> Unit) {
    val ctx = LocalContext.current
    val nowS = System.currentTimeMillis() / 1000
    val now = epg.firstOrNull { nowS in it.start until it.end }
    val next = now?.let { n -> epg.firstOrNull { it.start >= n.end } }
    val film = remember(now?.title) { now?.let { Cheesy.matchTitle(it.title, it.year) } }
    val d by produceSafe<TmdbApi.Details?>(null, film?.id) { value = film?.id?.let { TmdbApi.details(it, false) } }
    var person by remember { mutableStateOf<TmdbApi.Person?>(null) }
    var rating by remember { mutableStateOf(false) }
    val token by SidelineApp.prefs.traktToken.collectAsState()
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberSafeScope()
    SafeEffect(person) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }

    TvDialog({ if (person != null) person = null else onClose() }, dim = false) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xE60B2219), 1f to Color(0xF50B2219)))) {
            val p = person
            if (p != null) PersonMovies(p, first, onBack = { person = null }, onClose = onClose, onTune = onTune)
            else LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = 64.dp, end = 56.dp, top = 44.dp, bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)) {
                item(key = "top") {
                    Row {
                        AsyncImage(model = film?.poster ?: d?.poster ?: c.logo, contentDescription = null,
                            contentScale = if (film != null) ContentScale.Crop else ContentScale.Fit,
                            modifier = Modifier.width(220.dp).height(330.dp).clip(RoundedCornerShape(14.dp)).background(C.Surface))
                        Spacer(Modifier.width(32.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Pill("LIVE", C.Live, Color.White)
                                Spacer(Modifier.width(10.dp))
                                Text(c.name, color = C.Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(film?.title ?: now?.title ?: c.name, color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = Serif,
                                lineHeight = 46.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                            val meta = listOfNotNull(
                                d?.certification?.takeIf { it.isNotBlank() },
                                d?.genres?.take(2)?.joinToString(", ") { it.second }?.takeIf { it.isNotBlank() },
                                (d?.year ?: film?.year?.toString())?.takeIf { it.isNotBlank() },
                                d?.score?.let { "★ %.1f".format(it) },
                                d?.runtime?.let { "${it / 60}h ${it % 60}m" },
                            )
                            if (meta.isNotEmpty()) Text(meta.joinToString("  ·  "), color = C.Muted, fontSize = 18.sp, modifier = Modifier.padding(top = 6.dp))
                            if (now != null) {
                                val left = ((now.end - nowS) / 60).coerceAtLeast(0)
                                Text("${timeOf(now.start * 1000)} – ${timeOf(now.end * 1000)}   ·   ${if (left >= 60) "${left / 60} hr ${left % 60} min" else "$left min"} left",
                                    color = C.Text, fontSize = 18.sp, modifier = Modifier.padding(top = 12.dp))
                                val frac = ((nowS - now.start).toFloat() / (now.end - now.start).coerceAtLeast(1)).fracIn(0f, 1f)
                                Box(Modifier.padding(top = 8.dp).width(560.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Text.copy(alpha = 0.18f))) {
                                    Box(Modifier.fillMaxWidth(frac).height(6.dp).background(C.Accent))
                                }
                            }
                            val story = d?.overview?.takeIf { it.isNotBlank() } ?: film?.overview?.takeIf { it.isNotBlank() } ?: now?.description?.takeIf { it.isNotBlank() }
                            if (story != null) Text(story, color = C.Text, fontSize = 19.sp, lineHeight = 27.sp, maxLines = 5, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 14.dp).width(900.dp))
                            if (next != null) Text("Next  ${timeOf(next.start * 1000)}   ${next.title}", color = C.Muted, fontSize = 17.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(top = 18.dp).onFocusChanged { if (it.hasFocus) scope.launch { delay(100); list.animateScrollToItem(0) } }) {
                                Chip("▶  Keep watching", true, onClick = onClose, modifier = Modifier.focusRequester(first))
                                Chip("☰  Christmas & Romance channels", false, onClick = onChannels)
                                if (film != null && token.isNotBlank()) {
                                    val ratings by app.sideline.tv.data.Trakt.ratings.collectAsState()
                                    val n = CheesyWatch.ornaments(ratings["movie:${film.id}"])
                                    val k = if (film.xmas) Cheesy.Kind.CHRISTMAS else Cheesy.Kind.ROMANCE
                                    Chip(if (n > 0) "Your rating  " + ratingText(k, n) else "☆  Rate it", n > 0, onClick = { rating = true })
                                }
                            }
                        }
                    }
                }
                val cast = d?.cast.orEmpty()
                if (cast.isNotEmpty()) item(key = "cast") {
                    Column {
                        Text("Cast  ·  OK shows their movies you can watch", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 6.dp))
                        TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(start = 6.dp, top = 10.dp, end = 6.dp, bottom = 10.dp)) {
                            items(cast.take(20), key = { it.id }) { a ->
                                FocusCard(onClick = { person = a }, modifier = Modifier.width(160.dp).height(232.dp)) { _ ->
                                    Column(Modifier.fillMaxSize().background(C.Surface).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        AsyncImage(model = a.photo, contentDescription = null, contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(110.dp).clip(CircleShape).background(C.Surface2))
                                        Text(a.name, color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
                                            lineHeight = 21.sp, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                                        Text(a.role, color = C.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                if (film == null && now != null) item(key = "nofilm") {
                    Text("This programme isn't one of the Christmas or Romance movies the app knows, so there's no cast to show.",
                        color = C.Muted, fontSize = 16.sp)
                }
            }
        }
    }
    if (rating && film != null) CheesyRateDialog(film.id, if (film.xmas) Cheesy.Kind.CHRISTMAS else Cheesy.Kind.ROMANCE) { rating = false }
}

/** An actor's Christmas and Romance movies you can watch, from inside the player. */
@Composable
private fun PersonMovies(p: TmdbApi.Person, first: FocusRequester, onBack: () -> Unit, onClose: () -> Unit, onTune: (Channel) -> Unit) {
    val ctx = LocalContext.current
    val films by produceSafe<List<Discover.Title>?>(null, p.id) {
        value = TmdbApi.personCredits(p.id).filter { !it.isTv && Cheesy.watchable(it.tmdbId) }
    }
    var msg by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(start = 64.dp, end = 56.dp, top = 44.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = p.photo, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(84.dp).clip(CircleShape).background(C.Surface2))
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = C.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
                Text(films?.let { "${it.size} Christmas and Romance movie${if (it.size == 1) "" else "s"} you can watch" } ?: "Looking…",
                    color = C.Muted, fontSize = 17.sp)
            }
            Chip("← Back", false, onClick = onBack, modifier = if (films.isNullOrEmpty()) Modifier.focusRequester(first) else Modifier)
        }
        if (msg.isNotBlank()) Text(msg, color = C.Gold, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
        val l = films
        when {
            l == null -> CircularProgressIndicator(color = C.Accent, modifier = Modifier.padding(30.dp).size(28.dp))
            l.isEmpty() -> Text("None of their Christmas or Romance movies is available right now.", color = C.Muted, fontSize = 18.sp, modifier = Modifier.padding(top = 24.dp))
            else -> androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) {
                LazyVerticalGrid(GridCells.Fixed(7), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(top = 20.dp, bottom = 60.dp)) {
                    items(l.size, key = { l[it].tmdbId }) { i ->
                        val t = l[i]
                        val lib = Cheesy.libFilm(t.tmdbId)
                        val air = if (lib == null) Cheesy.airingsFor(t.tmdbId).firstOrNull() else null
                        PosterCard(t.title, t.poster, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                            badge = when { lib != null -> "▶"; air?.isNow == true -> "ON TV NOW"; air != null -> "TV " + dayTimeIfNotToday(air.item.start * 1000); else -> null },
                            badgeColor = C.Live, badgeTextColor = Color.White,
                            meta = listOfNotNull(t.year.takeIf { it.isNotBlank() }, if (lib != null) "on demand" else air?.channel?.name).joinToString(" · "),
                            onClick = {
                                when {
                                    lib != null -> { onClose(); Play.movie(ctx, lib.movie) }
                                    air != null && air.isNow -> { onClose(); onTune(air.channel) }
                                    air != null -> {
                                        SidelineApp.reminders.add(Reminder(air.channel.key, air.channel.name, t.title, air.item.start))
                                        msg = "Reminder set: ${t.title}, ${dayTimeIfNotToday(air.item.start * 1000)} on ${air.channel.name}."
                                    }
                                }
                            })
                    }
                }
            }
        }
    }
}
