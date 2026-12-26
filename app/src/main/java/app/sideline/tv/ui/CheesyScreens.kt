package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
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
import app.sideline.tv.data.Cheesy
import app.sideline.tv.data.CheesyWatch
import app.sideline.tv.data.Discover
import app.sideline.tv.data.TmdbApi
import app.sideline.tv.data.Trakt
import app.sideline.tv.player.Play
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** Background shared by every Cheesy screen: the section colour, the highlighted film's picture, snow or hearts, and the garland. */
@Composable
fun CheesyBackground(look: Look, content: @Composable () -> Unit) {
    // The big picture follows the highlighted film only once the remote rests on it (no decoding on every step).
    val wanted by Backdrop.url
    var bd by remember { mutableStateOf<String?>(null) }
    // Changes only once the remote has rested for a moment, so moving along a row never waits on a big picture.
    SafeEffect(wanted) {
        delay(650)
        while (app.sideline.tv.data.Smooth.busy) delay(150)
        bd = wanted
    }
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().background(look.bg)) {
        androidx.compose.animation.Crossfade(bd, label = "bd", animationSpec = androidx.compose.animation.core.tween(300),
            modifier = Modifier.graphicsLayer()) { url ->
            if (url != null) Box(Modifier.fillMaxSize()) {
                // Decoded at 1280×720: sharp enough under the shading, a quarter of the memory of full size.
                val req = remember(url) { coil.request.ImageRequest.Builder(ctx).data(url).size(1280, 720).build() }
                AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                // One shading pass for both directions (was two full-screen layers).
                Box(Modifier.fillMaxSize().drawBehind {
                    drawRect(Brush.horizontalGradient(0f to look.bg, 0.35f to look.bg.copy(alpha = 0.75f), 1f to look.bg.copy(alpha = 0.2f)))
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.45f to look.bg.copy(alpha = 0.55f), 0.75f to look.bg, startY = 0f, endY = size.height))
                })
            }
        }
        Decorations(look)
        Garland(look, Modifier.padding(start = 0.dp))   // behind the rows, so titles are never covered
        Box(Modifier.fillMaxSize().graphicsLayer()) { content() }
    }
}

@Composable
private fun Header(look: Look, title: String, sub: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) {
        KindIcon(look.kind, 40)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = look.text, fontSize = 38.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
            if (sub != null) Text(sub, color = look.muted, fontSize = 15.sp)
        }
    }
}

/** The Christmas or Romance home screen. */
@Composable
fun CheesyHome(look: Look) {
    val ctx = LocalContext.current
    val k = look.kind
    val status by Cheesy.status.collectAsState()
    val version by Cheesy.version.collectAsState()
    val lib by Cheesy.library.collectAsState()
    val airings by Cheesy.airings.collectAsState()
    val romanceCh by Cheesy.romanceChannels.collectAsState()
    val recs by CheesyWatch.recs.collectAsState()
    val progress by SidelineApp.progress.entries.collectAsState()
    var tick by remember { mutableStateOf(0) }
    SafeEffect(Unit) { while (true) { delay(60_000); tick++ } }
    SafeEffect(k) { Backdrop.url.value = null }

    // The rows are built in the background and kept ready (see CheesyRows), so this only draws them.
    val homes by app.sideline.tv.data.CheesyRows.homes.collectAsState()
    val home = homes[k]
    val (onNow, next) = remember(airings, k, tick) {
        val nowS = System.currentTimeMillis() / 1000
        airings.filter { it.film.isKind(k) && nowS in it.item.start until it.item.end }.distinctBy { it.film.id } to
            airings.filter { it.film.isKind(k) && it.item.start > nowS && it.item.start < nowS + 12 * 3600 }.distinctBy { it.film.id }
    }
    val cont = remember(progress, version, k) {
        progress.filter { it.kind == "movie" }.mapNotNull { p -> Cheesy.libFilmForMovie(p.toMovie())?.takeIf { it.film.isKind(k) }?.let { it to p } }
    }
    val r = recs[k]
    val again = home?.again.orEmpty()
    val unwatched = home?.notSeen.orEmpty()
    val rows = home?.rows.orEmpty()
    val filmCount = home?.count ?: lib.count { it.film.isKind(k) }

    var finding by rememberSaveable(k) { mutableStateOf(false) }
    if (finding) { FindMovie(look) { finding = false }; return }

    CheesyBackground(look) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 40.dp, end = 32.dp, top = 22.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "head") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Header(look, look.name, "Kim & Jane's Cheesy Movie Database") }
                    Chip("🔎  Find a Movie", true, onClick = { finding = true }, modifier = Modifier.padding(end = 16.dp))
                }
                status.progress?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 62.dp, top = 6.dp)) {
                        CircularProgressIndicator(color = look.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Getting your movies ready · $it", color = look.muted, fontSize = 14.sp)
                    }
                }
            }
            if (!app.sideline.tv.data.Tmdb.configured) item(key = "nokey") {
                CheesyMessage(look, "Almost ready", "This needs a TMDB key to know which movies are ${look.name.lowercase()} movies. It's added in Settings → Movie & series info.")
            } else if (filmCount == 0 && onNow.isEmpty() && next.isEmpty()) item(key = "empty") {
                CheesyMessage(look, if (status.progress != null || status.dbChristmas == 0) "Getting everything ready…" else "Nothing here yet",
                    if (status.progress != null || status.dbChristmas == 0)
                        "The first time, the app looks through every ${look.name.lowercase()} movie it knows and checks which ones you have. This can take a while. You can keep watching in the meantime."
                    else status.error ?: "No ${look.name.lowercase()} movies were found in your library or on TV right now.")
            }
            if (k == Cheesy.Kind.ROMANCE && romanceCh.isNotEmpty()) item(key = "rch") {
                Column {
                    CheesyRowTitle("Romance Channels", look, "on now")
                    TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                        items(romanceCh, key = { "rc" + it.key }) { c -> OnNowCard(c) { Play.channel(ctx, c, romanceCh) } }
                    }
                }
            }
            if (onNow.isNotEmpty()) item(key = "now") {
                Column {
                    CheesyRowTitle("On TV Right Now", look)
                    TvRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                        items(onNow, key = { "n" + it.key }) { a -> AiringNowCard(a, look) }
                    }
                }
            }
            if (next.isNotEmpty()) item(key = "next") {
                Column {
                    CheesyRowTitle("Coming Up Tonight", look, "next 12 hours")
                    TvRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                        items(next, key = { "x" + it.key }) { a -> AiringNextCard(a, look) }
                    }
                }
            }
            if (cont.isNotEmpty()) item(key = "cont") {
                Column {
                    CheesyRowTitle("Continue Watching", look)
                    TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                        items(cont, key = { "c" + it.second.key }) { (lf, p) ->
                            val left = ((p.duration - p.position) / 60_000).coerceAtLeast(1)
                            PosterCard(lf.film.title, lf.film.poster, onClick = { Play.resume(ctx, p) },
                                onFocus = { Backdrop.url.value = lf.film.backdrop },
                                onMenu = { openFilm(lf.film) },
                                badge = "${(p.fraction * 100).toInt()}%", badgeColor = look.red, badgeTextColor = Color.White,
                                meta = "${if (left >= 60) "${left / 60} hr ${left % 60} min" else "$left min"} left")
                        }
                    }
                }
            }
            r?.topPicks?.takeIf { it.isNotEmpty() }?.let { picks ->
                item(key = "top") { FilmRow("Top Picks for You", look, picks, note = "based on your ratings") }
            }
            r?.because?.forEach { (seed, l) ->
                item(key = "bc" + seed.id) { FilmRow("Because You Loved ${seed.title}", look, l) }
            }
            if (again.isNotEmpty()) item(key = "again") { FilmRow("Watch Again", look, again, note = "your 5-${if (k == Cheesy.Kind.CHRISTMAS) "ornament" else "heart"} favourites") }
            if (r == null && unwatched.isNotEmpty()) item(key = "pop") { FilmRow("You Haven't Seen These Yet", look, unwatched) }
            rows.forEach { row -> item(key = "row-${row.title}") { FilmRow(row.title, look, row.films, row.note) } }
        }
    }
}

@Composable
fun FilmRow(title: String, look: Look, list: List<Cheesy.Film>, note: String? = null) {
    Column {
        CheesyRowTitle(title, look, note)
        // One watcher for the whole row (not one per poster), and the list is only de-duplicated once.
        val ratings by Trakt.ratings.collectAsState()
        val shown = remember(list) { list.distinctBy { it.id } }
        // Fetch the posters further along this row in the background, so they're there when you arrive.
        val ctx = LocalContext.current
        SafeEffect(shown) {
            delay(1_200)
            val loader = coil.Coil.imageLoader(ctx)
            shown.drop(6).take(14).forEach { f ->
                f.poster?.let { url ->
                    loader.enqueue(coil.request.ImageRequest.Builder(ctx).data(url)
                        .memoryCachePolicy(coil.request.CachePolicy.DISABLED).build())
                }
            }
        }
        TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
            items(shown, key = { it.id }, contentType = { "poster" }) { f ->
                val a = if (Cheesy.libFilm(f.id) == null) Cheesy.airingsFor(f.id).firstOrNull() else null
                FilmPoster(f, look, badge = a?.let { if (it.isNow) "ON TV NOW" else "TV " + dayTimeIfNotToday(it.item.start * 1000) },
                    ornaments = CheesyWatch.ornaments(ratings["movie:${f.id}"]))
            }
        }
    }
}

// ---------------- My Christmas / Romance Movies ----------------

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CheesyMine(look: Look) {
    val k = look.kind
    val mine by CheesyWatch.mine.collectAsState()
    val token by SidelineApp.prefs.traktToken.collectAsState()
    var sort by rememberSaveable { mutableStateOf(0) }
    val list = mine[k].orEmpty().let { l ->
        when (sort) {
            1 -> l.sortedWith(compareByDescending<CheesyWatch.Watched> { it.ornaments }.thenByDescending { it.at })
            2 -> l.sortedBy { Discover.norm(it.film.title) }
            else -> l
        }
    }
    val tally = remember(mine, k) { CheesyWatch.tally(k) }
    val hours by produceSafe<Int?>(null, mine, k) { value = CheesyWatch.hoursThisYear(k) }
    SafeEffect(k) { Backdrop.url.value = null }
    val word = if (k == Cheesy.Kind.CHRISTMAS) "Christmas" else "Romance"

    CheesyBackground(look) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) {
            LazyVerticalGrid(
                GridCells.Fixed(7), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(start = 40.dp, end = 32.dp, top = 22.dp, bottom = 80.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { Header(look, "My $word Movies", "Everything you've watched, with your ratings") }
                if (token.isBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                    CheesyMessage(look, "Not connected yet", "Your watched list and ratings are kept on Trakt. Trakt is connected in Settings → Trakt.")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(start = 8.dp)) {
                        Text("Sort by", color = look.muted, fontSize = 16.sp)
                        Chip("Recently Watched", sort == 0, onClick = { sort = 0 })
                        Chip("Highest Rated", sort == 1, onClick = { sort = 1 })
                        Chip("A–Z", sort == 2, onClick = { sort = 2 })
                        Text("OK opens a movie · ≡ Menu removes it from this list", color = look.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp))
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    // The year's tally: a compact card. Items wrap onto a second line instead of squeezing,
                    // so no text can ever be crushed into a thin column.
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
                        .background(look.red.copy(alpha = 0.55f)).padding(horizontal = 28.dp, vertical = 16.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(44.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("$word ${tally.year}", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = Serif,
                                maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically))
                            Stat("${tally.count}", "movies watched")
                            Stat("${tally.rated}", "rated")
                            Stat(hours?.let { "$it hrs" } ?: "…", "of ${if (k == Cheesy.Kind.CHRISTMAS) "Christmas cheer" else "romance"}")
                            tally.favourite?.let { Stat(it.film.title, "favourite this year", small = true) }
                        }
                        val extra = listOfNotNull(
                            tally.tvMovies.takeIf { it > 0 }?.let { "TV movies: $it" },
                            tally.classics.takeIf { it > 0 }?.let { "Classics: $it" },
                        ).joinToString("  ·  ")
                        if (extra.isNotEmpty()) Text(extra, color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                if (list.isEmpty() && token.isNotBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                    CheesyMessage(look, "Nothing watched yet", "Movies you watch here (on demand, or most of one on live TV) appear here, with your rating.")
                }
                items(list, key = { "w" + it.film.id }) { w ->
                    val date = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date(w.at))
                    PosterCard(w.film.title, w.film.poster, onClick = { openFilm(w.film) },
                        onFocus = { Backdrop.url.value = w.film.backdrop },
                        onMenu = { askRemove(w.film, word) },
                        meta = date + "  " + (ratingText(k, w.ornaments).ifEmpty { "· not rated" }))
                }
            }
        }
    }
}

fun askRemove(f: Cheesy.Film, word: String = "") {
    Confirm.ask("Remove from my watched movies?", "\"${f.title}\" leaves " + (if (word.isBlank()) "your watched list" else "My $word Movies") +
        ", and its rating goes too.", "Yes, remove", destructive = true) { CheesyWatch.remove(f.id) }
}

@Composable
private fun Stat(big: String, label: String, small: Boolean = false) {
    Column {
        Text(big, color = Color(0xFFF6D98B), fontSize = if (small) 22.sp else 32.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontFamily = if (small) Serif else null, modifier = Modifier.widthIn(max = if (small) 360.dp else 220.dp))
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ---------------- Search ----------------

/** Search by title, actor or director: only Christmas and Romance movies you can watch. */
@Composable
fun CheesySearch() {
    val look = XmasLook
    var query by rememberSaveable { mutableStateOf("") }
    var typing by remember { mutableStateOf(query.isBlank()) }
    val version by Cheesy.version.collectAsState()
    val results by produceSafe<Pair<List<Cheesy.Film>, List<TmdbApi.PersonHit>>?>(null, query, version) {
        if (query.length < 2) { value = emptyList<Cheesy.Film>() to emptyList(); return@produceSafe }
        value = null
        val q = Discover.norm(query)
        val pool = (Cheesy.library.value.map { it.film } + Cheesy.airings.value.map { it.film }).distinctBy { it.id }
        val local = pool.filter { Discover.norm(it.title).contains(q) }.sortedByDescending { it.popularity }
        val (titles, people) = try { TmdbApi.search(query) } catch (e: Exception) { emptyList<Discover.Title>() to emptyList() }
        val more = titles.filter { !it.isTv && Cheesy.watchable(it.tmdbId) }.mapNotNull { t -> pool.firstOrNull { it.id == t.tmdbId } }
        value = (local + more).distinctBy { it.id } to people.filter { it.dept.isBlank() || it.dept == "Acting" || it.dept == "Directing" || it.dept == "Writing" }.take(12)
    }
    if (typing) SearchDialog(query, "Search Christmas & Romance movies", onSearch = { query = it; typing = false }, onDismiss = { typing = false },
        placeholder = "A title, an actor or a director")
    CheesyBackground(look) {
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 32.dp, top = 22.dp)) {
            Header(look, "Search", "Only Christmas and Romance movies you can watch")
            Spacer(Modifier.height(12.dp))
            SearchButton(query, "Search by title, actor or director", onClick = { typing = true }, modifier = Modifier.padding(horizontal = 8.dp))
            Spacer(Modifier.height(12.dp))
            val res = results
            when {
                query.length < 2 -> {}
                res == null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                    CircularProgressIndicator(color = look.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp)); Text("Searching…", color = look.muted)
                }
                res.first.isEmpty() && res.second.isEmpty() -> Text("Nothing found that you can watch.", color = look.muted, fontSize = 17.sp, modifier = Modifier.padding(8.dp))
                else -> androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) {
                    LazyVerticalGrid(GridCells.Fixed(7), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 80.dp)) {
                        if (res.second.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                CheesyRowTitle("People", look, "OK shows their movies you can watch")
                                TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                                    items(res.second, key = { "p" + it.id }) { p ->
                                        FocusCard(onClick = { Pages.open(Page.Person(p.id, p.name, p.photo)) }, modifier = Modifier.width(140.dp).height(196.dp)) { _ ->
                                            Column(Modifier.fillMaxSize().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                AsyncImage(model = p.photo, contentDescription = null, contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(96.dp).clip(CircleShape).background(look.card2))
                                                Text(p.name, color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(top = 8.dp))
                                                Text(if (p.dept == "Directing") "Director" else if (p.dept == "Writing") "Writer" else "Actor", color = look.muted, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (res.first.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { CheesyRowTitle("Movies", look) }
                        items(res.first, key = { "f" + it.id }) { f ->
                            val kl = lookFor(if (f.xmas) Cheesy.Kind.CHRISTMAS else Cheesy.Kind.ROMANCE)
                            val a = if (Cheesy.libFilm(f.id) == null) Cheesy.airingsFor(f.id).firstOrNull() else null
                            FilmPoster(f, kl, badge = a?.let { if (it.isNow) "ON TV NOW" else "TV " + dayTimeIfNotToday(it.item.start * 1000) },
                                meta = listOfNotNull(if (f.xmas) "🎄 Christmas" else null, if (f.romance) "❤ Romance" else null, f.year?.toString()).joinToString(" · "))
                        }
                    }
                }
            }
        }
    }
}




// ---------------- Find a Movie ----------------

/** Your choices, per section (kept while the app is open, so Back from a movie returns to them). */
object FindState {
    val sel = androidx.compose.runtime.mutableStateMapOf<Cheesy.Kind, Set<String>>()
    val more = mutableStateOf(false)
    /** 0 most popular, 1 A–Z, 2 newest. */
    val sort = mutableStateOf(0)
}

/**
 * Pick from groups of big buttons (studio, mood, storyline, your history; more behind a button).
 * Several picks in one group = any of them; picks in different groups = all of them. The count and posters update as you go.
 */
@Composable
fun FindMovie(look: Look, onClose: () -> Unit) {
    val k = look.kind
    val idxMap by app.sideline.tv.data.CheesyTags.index.collectAsState()
    val progress by app.sideline.tv.data.CheesyTags.progress.collectAsState()
    val savedMap by app.sideline.tv.data.CheesyTags.saved.collectAsState()
    val ix = idxMap[k]
    val sortStatus by app.sideline.tv.data.CheesyTags.status.collectAsState()
    val libNow by Cheesy.library.collectAsState()
    // Opened with nothing sorted but movies in the library: sort now instead of showing an empty page.
    SafeEffect(ix?.films?.size, libNow.size) { if ((ix?.films?.isEmpty() != false) && libNow.isNotEmpty()) app.sideline.tv.data.CheesyTags.refreshNow() }
    val sel = FindState.sel[k].orEmpty()
    var more by FindState.more
    var note by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler { onClose() }
    SafeEffect(k) { Backdrop.url.value = null }
    val tags = remember { app.sideline.tv.data.CheesyTags.tags.filter { it.only == null || it.only == k } }
    val groupOf = remember(tags) { tags.associate { it.id to it.group } }

    fun membersOf(id: String): Set<String> = if (id.startsWith("ac-")) ix?.actorFilms?.get(id.removePrefix("ac-")).orEmpty() else ix?.members?.get(id).orEmpty()
    fun groupKey(id: String) = if (id.startsWith("ac-")) app.sideline.tv.data.CheesyTags.Group.ACTOR else groupOf[id]
    fun matching(choice: Set<String>, except: app.sideline.tv.data.CheesyTags.Group? = null): Set<String>? {
        var out: Set<String>? = null
        for ((g, ids) in choice.groupBy { groupKey(it) }) {
            if (g == null || g == except) continue
            val u = ids.flatMap { membersOf(it) }.toSet()
            out = out?.intersect(u) ?: u
        }
        return out
    }
    val all = ix?.films.orEmpty()
    var sort by FindState.sort
    val matched = remember(sel, ix, sort) {
        val m = matching(sel)
        val l = if (m == null) all else all.filter { it.id in m }
        when (sort) {
            1 -> l.sortedBy { Discover.norm(it.title) }
            2 -> l.sortedWith(compareByDescending<Cheesy.Film> { it.year ?: 0 }.thenByDescending { it.popularity })
            else -> l.sortedByDescending { it.popularity }
        }
    }
    // Every button's count, worked out once per choice (not again on every redraw).
    val counts = remember(sel, ix) {
        val out = HashMap<String, Int>()
        val bases = HashMap<app.sideline.tv.data.CheesyTags.Group?, Set<String>?>()
        fun base(g: app.sideline.tv.data.CheesyTags.Group?) = bases.getOrPut(g) { matching(sel, g) }
        val ids = tags.map { it.id } + ix?.actors.orEmpty().map { "ac-" + it.first.first }
        for (id in ids) {
            val b = base(groupKey(id)); val mem = membersOf(id)
            out[id] = if (b == null) mem.size else mem.count { it in b }
        }
        out
    }
    fun countFor(id: String): Int = counts[id] ?: 0
    fun toggle(id: String) { FindState.sel[k] = if (id in sel) sel - id else sel + id }
    val labelOf = remember(tags, ix) { tags.associate { it.id to it.label } + ix?.actors.orEmpty().associate { "ac-" + it.first.first to it.first.second } }

    val findRatings by Trakt.ratings.collectAsState()
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    SafeEffect(Unit) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }

    CheesyBackground(look) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) {
            LazyVerticalGrid(
                GridCells.Fixed(7), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(start = 40.dp, end = 32.dp, top = 22.dp, bottom = 90.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "head") {
                    Column {
                        Header(look, "Find a Movie", look.name + " · pick as many as you like")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(start = 8.dp, top = 12.dp)) {
                            Text("${matched.size} movie" + (if (matched.size == 1) "" else "s") + " match", color = look.accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(end = 12.dp))
                            Chip("🎲  Surprise me", matched.isNotEmpty(), onClick = {
                                val f = matched.randomOrNull()
                                if (f != null) openFilm(f) else note = "Nothing to pick from yet. " + sortStatus
                            }, modifier = Modifier.focusRequester(first))
                            if (sel.isNotEmpty()) {
                                Chip("💾  Save these choices", false, onClick = {
                                    val name = sel.mapNotNull { labelOf[it] }.joinToString(" · ").take(48)
                                    app.sideline.tv.data.CheesyTags.saveSearch(k, name, sel); note = "Saved as \"$name\"."
                                })
                                Chip("✕  Clear all", false, onClick = { FindState.sel[k] = emptySet() })
                            }
                            Chip("←  Back to ${look.name}", false, onClick = onClose)
                        }
                        if (note.isNotBlank()) Text(note, color = look.accent, fontSize = 15.sp, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
                        progress?.let { Text("Still learning about your movies (studios, cast, running times) · $it", color = look.muted, fontSize = 14.sp,
                            modifier = Modifier.padding(start = 8.dp, top = 6.dp)) }
                        if (ix == null || ix.films.isEmpty()) Text(if (libNow.isEmpty()) "Getting your movies ready…" else "Sorting your movies into groups… ($sortStatus)",
                            color = look.muted, fontSize = 17.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                val saved = savedMap[k].orEmpty()
                if (saved.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "saved") {
                    ChoiceGroup("Saved choices", look) {
                        saved.forEach { (name, ids) ->
                            Chip("★  $name", ids == sel, onClick = { FindState.sel[k] = ids })
                        }
                        saved.firstOrNull { it.second == sel }?.let { s0 -> Chip("✕  Forget \"${s0.first.take(24)}\"", false, onClick = { app.sideline.tv.data.CheesyTags.forget(k, s0.first) }) }
                    }
                }
                val groups = app.sideline.tv.data.CheesyTags.Group.entries.filter { it != app.sideline.tv.data.CheesyTags.Group.ACTOR && (it.upFront || more) }
                groups.forEach { g ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "g-" + g.name) {
                        ChoiceGroup(g.label, look) {
                            tags.filter { it.group == g }.forEach { t ->
                                val n = countFor(t.id)
                                if (n > 0 || t.id in sel) Chip(t.label + "  ·  " + n, t.id in sel, onClick = { toggle(t.id) })
                            }
                        }
                    }
                }
                if (more) {
                    val actors = ix?.actors.orEmpty()
                    if (actors.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "actors") {
                        Column {
                            CheesyRowTitle("Actors", look, "the faces you see most in your ${look.name.lowercase()} movies")
                            TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
                                items(actors, key = { "a" + it.first.first }) { (p, n) ->
                                    val id = "ac-" + p.first
                                    val on = id in sel
                                    FocusCard(onClick = { toggle(id) }, modifier = Modifier.width(150.dp).height(214.dp)) { _ ->
                                        Column(Modifier.fillMaxSize().background(if (on) look.accent else look.card).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            AsyncImage(model = p.third, contentDescription = null, contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(104.dp).clip(CircleShape).background(look.card2))
                                            Text(p.second, color = if (on) look.bg else look.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                                textAlign = TextAlign.Center, lineHeight = 20.sp, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                                            Text("${countFor(id)} movies", color = if (on) look.bg else look.muted, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "more") {
                    Row(Modifier.padding(start = 8.dp)) {
                        Chip(if (more) "▲  Fewer choices" else "▼  More ways to narrow it down (setting, era, length, quality, actors)", false, onClick = { more = !more })
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "res") {
                    Column {
                        CheesyRowTitle(if (sel.isEmpty()) "All ${look.name} movies" else "Your matches", look,
                            listOf("most popular first", "A to Z", "newest first")[sort] + (if (matched.size > 280) " · first 280 shown" else ""))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
                            listOf("Most popular", "A to Z", "Newest").forEachIndexed { i, label -> Chip(label, sort == i, onClick = { sort = i }, compact = true) }
                        }
                    }
                }
                items(matched.take(280), key = { "r" + it.id }, contentType = { "poster" }) { f ->
                    val a = if (Cheesy.libFilm(f.id) == null) Cheesy.airingsFor(f.id).firstOrNull() else null
                    FilmPoster(f, look, badge = a?.let { if (it.isNow) "ON TV NOW" else "TV " + dayTimeIfNotToday(it.item.start * 1000) },
                        ornaments = CheesyWatch.ornaments(findRatings["movie:${f.id}"]))
                }
            }
        }
    }
}

@Composable
private fun ChoiceGroup(title: String, look: Look, content: @Composable () -> Unit) {
    Column(Modifier.padding(start = 8.dp)) {
        Text(title, color = look.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Serif, modifier = Modifier.padding(bottom = 8.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}
