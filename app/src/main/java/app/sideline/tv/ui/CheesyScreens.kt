package app.sideline.tv.ui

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
    SafeEffect(wanted) { delay(450); bd = wanted }
    Box(Modifier.fillMaxSize().background(look.bg)) {
        androidx.compose.animation.Crossfade(bd, label = "bd", animationSpec = androidx.compose.animation.core.tween(350)) { url ->
            if (url != null) Box(Modifier.fillMaxSize()) {
                AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to look.bg, 0.35f to look.bg.copy(alpha = 0.75f), 1f to look.bg.copy(alpha = 0.2f))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to look.bg.copy(alpha = 0.55f), 0.75f to look.bg)))
            }
        }
        Decorations(look)
        Garland(look, Modifier.padding(start = 0.dp))   // behind the rows, so titles are never covered
        content()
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
    val mine by CheesyWatch.mine.collectAsState()
    val progress by SidelineApp.progress.entries.collectAsState()
    val watched by Trakt.watchedMovies.collectAsState()
    var tick by remember { mutableStateOf(0) }
    SafeEffect(Unit) { while (true) { delay(60_000); tick++ } }
    SafeEffect(k) { Backdrop.url.value = null }

    val films = remember(lib, version, k) { lib.filter { it.film.isKind(k) }.map { it.film } }
    val (onNow, next) = remember(airings, k, tick) {
        val nowS = System.currentTimeMillis() / 1000
        airings.filter { it.film.isKind(k) && nowS in it.item.start until it.item.end }.distinctBy { it.film.id } to
            airings.filter { it.film.isKind(k) && it.item.start > nowS && it.item.start < nowS + 12 * 3600 }.distinctBy { it.film.id }
    }
    val cont = remember(progress, version, k) {
        progress.filter { it.kind == "movie" }.mapNotNull { p -> Cheesy.libFilmForMovie(p.toMovie())?.takeIf { it.film.isKind(k) }?.let { it to p } }
    }
    val r = recs[k]
    val again = remember(mine, version, k) { mine[k].orEmpty().filter { it.ornaments >= 5 && Cheesy.watchable(it.film.id) }.map { it.film }.distinctBy { it.id } }
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val month = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)
    val unwatched = remember(films, watched) { films.filter { it.id !in watched } }
    fun byPop(l: List<Cheesy.Film>) = l.sortedByDescending { it.popularity }

    val rows: List<Triple<String, String?, List<Cheesy.Film>>> = remember(films, watched, version, k) {
        if (k == Cheesy.Kind.CHRISTMAS) listOf(
            Triple("Made-for-TV Christmas", "Hallmark, Lifetime & more", byPop(films.filter { Cheesy.G_TVMOVIE in it.genres })),
            Triple("Christmas Romance", null, byPop(films.filter { Cheesy.G_ROMANCE in it.genres })),
            Triple("Small-Town Christmas", null, byPop(films.filter { it.has('S') })),
            Triple("Royal Christmas", "princes, princesses & castles", byPop(films.filter { it.has('R') })),
            Triple("Christmas Weddings", null, byPop(films.filter { it.has('W') })),
            Triple("Funny Christmas", null, byPop(films.filter { Cheesy.G_COMEDY in it.genres })),
            Triple("Family & Animated", null, byPop(films.filter { Cheesy.G_FAMILY in it.genres || Cheesy.G_ANIMATION in it.genres })),
            Triple("Classic Christmas", "before 1990", byPop(films.filter { (it.year ?: 3000) < 1990 })),
            Triple("New This Year", null, films.filter { (it.year ?: 0) >= year - 1 }.sortedWith(compareByDescending<Cheesy.Film> { it.year }.thenByDescending { it.popularity })),
            Triple("Most Popular", null, byPop(films)),
            Triple("All Christmas Movies A–Z", "${films.size} movies", films.sortedBy { Discover.norm(it.title) }),
        ) else listOf(
            Triple("Christmas Romances", "it's the season", if (month == 10 || month == 11) byPop(films.filter { it.xmas }) else emptyList()),
            Triple("Valentine's Day", if (month == 1) "it's the season" else null, if (month == 1) byPop(films.filter { it.has('V') }) else emptyList()),
            Triple("Made-for-TV Romance", "Hallmark, Lifetime, Great American Family & more", byPop(films.filter { Cheesy.G_TVMOVIE in it.genres })),
            Triple("Small-Town Romance", null, byPop(films.filter { it.has('S') })),
            Triple("Royal Romance", "princes, princesses & castles", byPop(films.filter { it.has('R') })),
            Triple("Wedding Movies", null, byPop(films.filter { it.has('W') })),
            Triple("Rom-Coms", null, byPop(films.filter { Cheesy.G_COMEDY in it.genres })),
            Triple("Family-Friendly Romance", null, byPop(films.filter { Cheesy.G_FAMILY in it.genres })),
            Triple("Classic Rom-Coms", "before 2000", byPop(films.filter { (it.year ?: 3000) < 2000 && Cheesy.G_COMEDY in it.genres })),
            Triple("Valentine's Day Movies", null, if (month != 1) byPop(films.filter { it.has('V') }) else emptyList()),
            Triple("New This Year", null, films.filter { (it.year ?: 0) >= year - 1 }.sortedWith(compareByDescending<Cheesy.Film> { it.year }.thenByDescending { it.popularity })),
            Triple("Most Popular", null, byPop(films)),
            Triple("All Romance Movies A–Z", "${films.size} movies", films.sortedBy { Discover.norm(it.title) }),
        )
    }

    val pickedMap by Cheesy.picked.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    val types = remember(k) { movieTypes(k) }
    val pickedType = types.firstOrNull { it.id == pickedMap[k] }
    if (choosing) TypePicker(look, types, films, pickedType?.id, onPick = { Cheesy.setPicked(k, it); choosing = false }) { choosing = false }

    CheesyBackground(look) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 40.dp, end = 32.dp, top = 22.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "head") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Header(look, look.name, "Kim & Jane's Cheesy Movie Database") }
                    Chip(if (pickedType == null) "🎛  Choose a type of movie" else "🎛  ${pickedType.label} · change", pickedType == null,
                        onClick = { choosing = true }, modifier = Modifier.padding(end = 16.dp))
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
            } else if (films.isEmpty() && onNow.isEmpty() && next.isEmpty()) item(key = "empty") {
                CheesyMessage(look, if (status.progress != null || status.dbChristmas == 0) "Getting everything ready…" else "Nothing here yet",
                    if (status.progress != null || status.dbChristmas == 0)
                        "The first time, the app looks through every ${look.name.lowercase()} movie it knows and checks which ones you have. This can take a while. You can keep watching in the meantime."
                    else status.error ?: "No ${look.name.lowercase()} movies were found in your library or on TV right now.")
            }
            if (pickedType != null) item(key = "picked-" + pickedType.id) {
                val list = remember(films, pickedType) { byPop(films.filter(pickedType.test)) }
                if (list.isEmpty()) CheesyMessage(look, pickedType.label, "None of your ${look.name.lowercase()} movies has this tag yet.")
                else FilmRow(pickedType.label, look, list, note = "your pick · ${list.size} movies")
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
            if (r == null && unwatched.isNotEmpty()) item(key = "pop") { FilmRow("You Haven't Seen These Yet", look, byPop(unwatched).take(40)) }
            rows.forEach { (title, note, list) ->
                if (list.isNotEmpty()) item(key = "row-$title") { FilmRow(title, look, list.take(if (title.startsWith("All ")) 400 else 60), note) }
            }
        }
    }
}

@Composable
fun FilmRow(title: String, look: Look, list: List<Cheesy.Film>, note: String? = null) {
    Column {
        CheesyRowTitle(title, look, note)
        TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 10.dp)) {
            items(list.distinctBy { it.id }, key = { it.id }) { f ->
                val a = if (Cheesy.libFilm(f.id) == null) Cheesy.airingsFor(f.id).firstOrNull() else null
                FilmPoster(f, look, badge = a?.let { if (it.isNow) "ON TV NOW" else "TV " + dayTimeIfNotToday(it.item.start * 1000) })
            }
        }
    }
}

// ---------------- My Christmas / Romance Movies ----------------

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
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(look.red.copy(alpha = 0.85f))
                        .padding(horizontal = 28.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                        Text("$word ${tally.year}", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
                        Stat("${tally.count}", "movies watched")
                        Stat(hours?.let { "$it hrs" } ?: "…", "of ${if (k == Cheesy.Kind.CHRISTMAS) "Christmas cheer" else "romance"}")
                        tally.favourite?.let { Stat(it.film.title, "favourite this year", small = true) }
                        Text("Rated ${tally.rated}" + (if (tally.tvMovies > 0) " · TV movies: ${tally.tvMovies}" else "") +
                            (if (tally.classics > 0) " · Classics: ${tally.classics}" else ""), color = Color.White.copy(alpha = 0.9f), fontSize = 15.sp)
                    }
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
            overflow = TextOverflow.Ellipsis, fontFamily = if (small) Serif else null, modifier = if (small) Modifier.width(260.dp) else Modifier)
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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


// ---------------- "Choose a type of movie" ----------------

data class MovieType(val id: String, val label: String, val test: (Cheesy.Film) -> Boolean)

fun movieTypes(k: Cheesy.Kind): List<MovieType> {
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val classic = if (k == Cheesy.Kind.CHRISTMAS) 1990 else 2000
    val genres = listOf(
        MovieType("g-comedy", "Comedies") { Cheesy.G_COMEDY in it.genres },
        MovieType("g-family", "Family & Animated") { Cheesy.G_FAMILY in it.genres || Cheesy.G_ANIMATION in it.genres },
        MovieType("g-tv", "Made-for-TV") { Cheesy.G_TVMOVIE in it.genres },
        MovieType("g-classic", "Classics (before $classic)") { (it.year ?: 3000) < classic },
        MovieType("g-music", "Musicals") { 10402 in it.genres },
        MovieType("g-drama", "Heartfelt Dramas") { Cheesy.G_DRAMA in it.genres },
        MovieType("g-new", "New This Year") { (it.year ?: 0) >= year - 1 },
        MovieType("g-rated", "Highest Rated") { (it.score ?: 0.0) >= 7.0 },
    )
    val tags = Cheesy.THEME_NAMES.map { (c, name) -> MovieType("t-$c", name) { f -> f.has(c) } }
    return genres + tags
}

/** A grid of big buttons; picking one shows that row near the top (one at a time). */
@Composable
private fun TypePicker(look: Look, types: List<MovieType>, films: List<Cheesy.Film>, current: String?, onPick: (String) -> Unit, onDone: () -> Unit) {
    val counts = remember(films, types) { types.associate { t -> t.id to films.count(t.test) } }
    val shown = types.filter { (counts[it.id] ?: 0) >= 3 }
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    SafeEffect(Unit) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(look.bg.copy(alpha = 0.97f)).padding(56.dp)) {
            Column {
                Text("Choose a type of movie", color = look.text, fontSize = 32.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
                Text("Your pick shows as a row near the top of ${look.name}. Pick another any time to change it.", color = look.muted, fontSize = 17.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    shown.forEachIndexed { i, t ->
                        Chip("${t.label}  ·  ${counts[t.id]}", t.id == current, onClick = { onPick(t.id) },
                            modifier = if ((current == null && i == 0) || t.id == current) Modifier.focusRequester(first) else Modifier)
                    }
                    if (current != null) Chip("✕  No extra row", false, onClick = { onPick("") })
                }
                if (shown.isEmpty()) Text("Still getting the movie list ready. Try again in a few minutes.", color = look.muted, fontSize = 17.sp)
            }
        }
    }
}
