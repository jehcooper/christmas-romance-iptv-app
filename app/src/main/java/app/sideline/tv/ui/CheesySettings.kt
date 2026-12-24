package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Cheesy
import app.sideline.tv.data.CrashLog
import app.sideline.tv.data.Discover
import app.sideline.tv.data.FullGuide
import app.sideline.tv.data.Movie
import app.sideline.tv.data.MovieInfoService
import app.sideline.tv.data.TmdbApi
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun fmt(ms: Long) = if (ms <= 0) "never" else java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(ms))

/** The Cheesy Movies parts of Settings: matching, rules, PIN, diagnostics and Send Report. Shown first. */
fun LazyListScope.cheesySettings() {
    item(key = "cheesy-match") { MatchingSection() }
    item(key = "cheesy-rules") { RulesSection() }
    item(key = "cheesy-deco") { DecoSection() }
    item(key = "cheesy-pin") { PinSection() }
    item(key = "cheesy-diag") { DiagnosticsSection() }
}

@Composable
private fun MatchingSection() {
    val st by Cheesy.status.collectAsState()
    val unsure by Cheesy.unsure.collectAsState()
    val hidden by Cheesy.hidden.collectAsState()
    val rejected by Cheesy.rejected.collectAsState()
    var showUnsure by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var pickFor by remember { mutableStateOf<String?>(null) }   // "add" or "why"
    Column {
        SectionTitle("Christmas & Romance movies")
        Text("A list of every Christmas movie and every feel-good romance on TMDB is kept on this stick and refreshed every 2 weeks. " +
            "Your on-demand movies and the TV guide are checked against it.", color = C.Muted, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        val lines = listOf(
            "Movie list: ${st.db}" + (if (st.dbBuilt > 0) " · ${st.dbChristmas} Christmas, ${st.dbRomance} romance · built ${fmt(st.dbBuilt)}" else ""),
            "Your library: ${st.libChecked} movies checked · ${st.libChristmas} Christmas · ${st.libRomance} romance · ${st.libUnsure} unsure",
            "Live TV: ${st.channelsUsCaUk} of ${st.channelsScanned} channels are US / Canada / UK · ${st.airings} Christmas & romance films in the next 48 hours",
            "Last checked: ${fmt(st.lastMatch)}",
        )
        lines.forEach { Text(it, color = C.Text, fontSize = 14.sp) }
        st.progress?.let { Text("Working: $it", color = C.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
        st.error?.let { Text(it, color = C.Gold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
            Chip("⟳ Rebuild the movie list now", false, onClick = {
                Confirm.ask("Rebuild the movie list?", "Downloads every Christmas and romance movie from TMDB again. Takes a few minutes; the app keeps working.", "Rebuild") { Cheesy.rebuild() }
            })
            Chip("Check unsure matches (${unsure.size})", unsure.isNotEmpty(), onClick = { showUnsure = true })
            Chip("Hidden movies (${hidden.size + rejected.size})", false, onClick = { showHidden = true })
            Chip("+ Add a movie by hand", false, onClick = { pickFor = "add" })
            Chip("Why is this movie here?", false, onClick = { pickFor = "why" })
        }
    }
    if (showUnsure) UnsureDialog { showUnsure = false }
    if (showHidden) HiddenDialog { showHidden = false }
    pickFor?.let { mode -> LibraryPicker(if (mode == "add") "Add a movie by hand" else "Why is this movie here?", mode) { pickFor = null } }
}

@Composable
private fun RulesSection() {
    val thr by Cheesy.thrillers.collectAsState()
    val horror by Cheesy.xmasHorror.collectAsState()
    val only by Cheesy.onlyUsCaUk.collectAsState()
    val pct by Cheesy.watchedPct.collectAsState()
    Column {
        SectionTitle("Rules")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip(if (thr) "Lifetime-style thrillers: shown in Romance" else "Lifetime-style thrillers: left out", thr, onClick = {
                Confirm.ask(if (thr) "Leave thrillers out of Romance?" else "Show thrillers in Romance?", "The movie list is downloaded again (a few minutes).", "Yes") { Cheesy.setThrillers(!thr) }
            })
            Chip(if (horror) "Christmas horror: shown" else "Christmas horror: left out", horror, onClick = {
                Confirm.ask(if (horror) "Leave Christmas horror out?" else "Show Christmas horror films?", "The movie list is downloaded again (a few minutes).", "Yes") { Cheesy.setXmasHorror(!horror) }
            })
            Chip(if (only) "Live TV: US, Canada & UK channels only" else "Live TV: every channel", only, onClick = { Cheesy.setOnlyUsCaUk(!only) })
        }
        Text("Turn \"US, Canada & UK only\" off if your provider doesn't label channel countries (then Live TV above shows 0 channels).",
            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        Text("A film on live TV counts as watched after this much of its real running time:", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf(60, 70, 75, 80, 90).forEach { v -> Chip("$v%", v == pct, onClick = { Cheesy.setWatchedPct(v) }, compact = true) }
        }
    }
}

@Composable
private fun DecoSection() {
    val level by app.sideline.tv.data.Smooth.deco.collectAsState()
    Column {
        SectionTitle("Decorations")
        Text("The falling snow, hearts and twinkling lights. Gentle is lighter on the TV stick; Off is the smoothest.", color = C.Muted, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            app.sideline.tv.data.Smooth.Deco.entries.forEach { d ->
                Chip(d.label, d == level, onClick = { app.sideline.tv.data.Smooth.setDeco(d) }, compact = true)
            }
        }
    }
}

@Composable
private fun PinSection() {
    val pin by Cheesy.pin.collectAsState()
    var setting by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Column {
        SectionTitle("Settings PIN")
        Text(if (pin.isBlank()) "No PIN yet: anyone can open Settings. Set one so nothing is changed by accident."
            else "Settings ask for the PIN each time.", color = C.Muted, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            Chip(if (pin.isBlank()) "Set a PIN" else "Change the PIN", pin.isBlank(), onClick = { setting = true })
            if (pin.isNotBlank()) Chip("Remove the PIN", false, onClick = {
                Confirm.ask("Remove the PIN?", "Anyone will be able to open Settings.", "Remove", destructive = true) { Cheesy.setPin(""); msg = "PIN removed." }
            })
        }
        if (msg.isNotBlank()) Text(msg, color = C.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    }
    if (setting) SearchDialog("", "New Settings PIN (4 to 8 digits)", onSearch = { v ->
        setting = false
        if (v.length in 4..8 && v.all { it.isDigit() }) { Cheesy.setPin(v); msg = "PIN saved. Write it down somewhere safe." }
        else msg = "The PIN must be 4 to 8 digits. Nothing was changed."
    }, onDismiss = { setting = false }, placeholder = "Digits only", actionLabel = "Save", secret = true)
}

@Composable
private fun DiagnosticsSection() {
    val ctx = LocalContext.current
    val st by Cheesy.status.collectAsState()
    val guide by FullGuide.status.collectAsState()
    val accounts by SidelineApp.prefs.accounts.collectAsState()
    val acc by SidelineApp.repo.accountStatus.collectAsState()
    val token by SidelineApp.prefs.traktToken.collectAsState()
    val user by SidelineApp.prefs.traktUser.collectAsState()
    val tmdbErr by app.sideline.tv.data.Tmdb.lastError.collectAsState()
    val problems by CrashLog.entries.collectAsState()
    var report by remember { mutableStateOf<String?>(null) }
    Column {
        SectionTitle("Diagnostics")
        fun ok(b: Boolean) = if (b) "✓" else "✗"
        val rows = buildList {
            accounts.forEach { a ->
                val s = acc[a.id]
                add("${ok(s?.ok == true)} Subscription \"${a.name}\": " + (s?.message ?: "not checked yet") +
                    (s?.expires?.let { " · expires $it" } ?: "") + (s?.maxConnections?.let { " · ${s.activeConnections ?: 0} of $it connections in use" } ?: ""))
            }
            if (accounts.isEmpty()) add("✗ No subscriptions added yet (IPTV accounts, below)")
            add("${ok(app.sideline.tv.data.Tmdb.configured && tmdbErr == null)} TMDB: " + when {
                !app.sideline.tv.data.Tmdb.configured -> "no key yet"; tmdbErr != null -> tmdbErr!!; else -> "working" })
            add("${ok(token.isNotBlank())} Trakt: " + if (token.isNotBlank()) "connected" + (if (user.isNotBlank()) " as $user" else "") else "not connected")
            add("${ok(FullGuide.loaded)} TV guide: $guide")
            add("${ok(st.dbBuilt > 0 && st.error == null)} Movie list: ${st.db}" + (st.error?.let { " · $it" } ?: ""))
            add("${ok(!app.sideline.tv.data.CheesyTags.status.value.startsWith("Couldn"))} Find a Movie: ${app.sideline.tv.data.CheesyTags.status.value}")
            add("${ok(problems.none { it.kind.startsWith("Crash") })} Problem log: ${problems.size} recorded")
            add("• Smoothness while using the remote: " + (app.sideline.tv.data.Smooth.summary() ?: "not measured yet (move around the rows for a minute, then come back)"))
        }
        rows.forEach { Text(it, color = if (it.startsWith("✗")) C.Gold else C.Text, fontSize = 14.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
            Chip("Send Report", true, onClick = { report = buildReport(ctx) })
            Chip("⟳ Reload channels & movies", false, onClick = { SidelineApp.repo.refresh() })
            Chip("Reset smoothness meter", false, onClick = { app.sideline.tv.data.Smooth.resetMeter(); report = null })
        }
        Text("Send Report shows a code to scan with a phone; the phone can then text or email the report to whoever helps with the TV.",
            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
    report?.let { r -> ReportDialog(r) { report = null } }
}

/** Everything someone needs to help, in plain text (short enough for one QR code). */
fun buildReport(ctx: android.content.Context): String {
    val st = Cheesy.status.value
    val prefs = SidelineApp.prefs
    val acc = SidelineApp.repo.accountStatus.value
    return buildString {
        append("Cheesy Movies report ${fmt(System.currentTimeMillis())}\n")
        append("Build ${buildNumber(ctx)} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n")
        prefs.accounts.value.forEach { a ->
            val s = acc[a.id]
            append("Sub ${a.name}: ${if (s?.ok == true) "OK" else "PROBLEM"} ${s?.message ?: "?"}" + (s?.expires?.let { ", exp $it" } ?: "") +
                (s?.maxConnections?.let { ", conn ${s.activeConnections ?: 0}/$it" } ?: "") + "\n")
        }
        append("Channels ${st.channelsScanned} (US/CA/UK ${st.channelsUsCaUk}) · Guide: ${FullGuide.status.value}\n")
        append("Library ${st.libChecked} · Xmas ${st.libChristmas} · Rom ${st.libRomance} · Unsure ${st.libUnsure} · On TV ${st.airings}\n")
        append("List: ${st.db}, ${st.dbChristmas}/${st.dbRomance}, built ${fmt(st.dbBuilt)}" + (st.error?.let { " · ERR $it" } ?: "") + "\n")
        append("Find: ${app.sideline.tv.data.CheesyTags.status.value}\n")
        append("Smooth: ${app.sideline.tv.data.Smooth.summary() ?: "-"} · Deco ${app.sideline.tv.data.Smooth.deco.value.label}\n")
        append("TMDB: " + (if (!app.sideline.tv.data.Tmdb.configured) "no key" else app.sideline.tv.data.Tmdb.lastError.value ?: "OK") + "\n")
        append("Trakt: " + (if (prefs.traktToken.value.isBlank()) "not connected" else "connected ${prefs.traktUser.value}") + "\n")
        val p = CrashLog.entries.value
        append("Problems: ${p.size}\n")
        p.take(4).forEach { e -> append("- ${fmt(e.time)} b${e.build} ${e.kind} @ ${e.where}: ${e.text.lineSequence().firstOrNull()?.take(120) ?: ""}\n") }
    }.take(1800)
}

@Composable
private fun ReportDialog(text: String, onDone: () -> Unit) {
    val ok = remember { FocusRequester() }
    SafeEffect(Unit) { delay(250); try { ok.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(20.dp)).background(C.Surface).padding(28.dp)) {
                QrCode(text, Modifier.size(380.dp))
                Spacer(Modifier.width(28.dp))
                Column(Modifier.width(460.dp)) {
                    Text("Send Report", color = C.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
                    Text("1. Open the camera on your phone and point it at the square.\n2. Tap the text that appears.\n3. Copy it, and send it by text message or email.",
                        color = C.Text, fontSize = 17.sp, lineHeight = 26.sp, modifier = Modifier.padding(top = 10.dp))
                    Text(text.lines().take(7).joinToString("\n"), color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
                    Chip("Done", true, onClick = onDone, modifier = Modifier.padding(top = 16.dp).focusRequester(ok))
                }
            }
        }
    }
}

@Composable
private fun UnsureDialog(onDone: () -> Unit) {
    val unsure by Cheesy.unsure.collectAsState()
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f))) {
            LazyColumn(contentPadding = PaddingValues(48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("Check unsure matches", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("Your provider gave no year for these, so the app couldn't be sure it picked the right film. Yes keeps it; No leaves that movie out.",
                        color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    if (unsure.isEmpty()) Chip("All checked · Back", true, onClick = onDone, modifier = Modifier.focusRequester(first))
                }
                items(unsure, key = { it.movie.key }) { lf ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = lf.film.poster, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(60.dp).height(90.dp).clip(RoundedCornerShape(6.dp)).background(C.Surface2))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Yours: ${lf.movie.name}", color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Matched to: ${lf.film.title} (${lf.film.year ?: "?"}) · " + listOfNotNull(if (lf.film.xmas) "Christmas" else null, if (lf.film.romance) "Romance" else null).joinToString(" + "),
                                color = C.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(lf.film.overview, color = C.Faint, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Chip("Yes, keep", true, onClick = { Cheesy.approve(lf.movie.key) }, modifier = if (lf === unsure.first()) Modifier.focusRequester(first) else Modifier)
                        Spacer(Modifier.width(10.dp))
                        Chip("No, leave out", false, onClick = { Cheesy.reject(lf.movie.key) })
                    }
                }
            }
        }
    }
}

@Composable
private fun HiddenDialog(onDone: () -> Unit) {
    val hidden by Cheesy.hidden.collectAsState()
    val rejected by Cheesy.rejected.collectAsState()
    val movies by SidelineApp.repo.movies.collectAsState()
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f))) {
            LazyColumn(contentPadding = PaddingValues(48.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Hidden movies", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("Select one to show it again. Back when done.", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    if (hidden.isEmpty() && rejected.isEmpty()) Chip("Nothing hidden · Back", true, onClick = onDone, modifier = Modifier.focusRequester(first))
                }
                items(hidden.toList(), key = { "h$it" }) { id ->
                    val f = Cheesy.film(id)
                    Chip("Show again: " + (f?.let { "${it.title} (${it.year ?: "?"})" } ?: "film $id"), false, onClick = { Cheesy.unhide(id) },
                        modifier = if (id == hidden.first()) Modifier.focusRequester(first) else Modifier)
                }
                items(rejected.toList(), key = { "r$it" }) { key ->
                    val m = movies.firstOrNull { it.key == key }
                    Chip("Count again: " + (m?.name ?: key), false, onClick = { Cheesy.unreject(key) },
                        modifier = if (hidden.isEmpty() && key == rejected.first()) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
    }
}

/** Type part of a title, pick one of your on-demand movies, then add it (or see why it is or isn't counted). */
@Composable
private fun LibraryPicker(title: String, mode: String, onDone: () -> Unit) {
    var query by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Movie?>(null) }
    var msg by remember { mutableStateOf("") }
    val scope = rememberSafeScope()
    val movies by SidelineApp.repo.movies.collectAsState()
    val q = query
    if (q == null) { SearchDialog("", title, onSearch = { query = it }, onDismiss = onDone, placeholder = "Part of the movie's title"); return }
    val hits = remember(q, movies) { val n = Discover.norm(q); movies.filter { Discover.norm(it.name).contains(n) }.distinctBy { it.name }.take(40) }
    val first = remember { FocusRequester() }
    SafeEffect(picked, hits.size) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.97f))) {
            val p = picked
            if (p != null && mode == "why") {
                Column(Modifier.padding(48.dp).width(900.dp)) {
                    Text("Why is this movie here?", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text(Cheesy.explain(p), color = C.Text, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 16.dp)) {
                        Chip("Back to the list", true, onClick = { picked = null }, modifier = Modifier.focusRequester(first))
                        Chip("Done", false, onClick = onDone)
                    }
                }
            } else if (p != null) {
                Column(Modifier.padding(48.dp).width(900.dp)) {
                    Text("Add \"${p.name}\" to…", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 16.dp)) {
                        listOf(Cheesy.Kind.CHRISTMAS to "Christmas", Cheesy.Kind.ROMANCE to "Romance").forEachIndexed { i, (k, label) ->
                            Chip(label, i == 0, onClick = {
                                msg = "Looking it up on TMDB…"
                                scope.launch {
                                    val (clean, y) = MovieInfoService.cleanTitle(p.name)
                                    val id = p.tmdb ?: TmdbApi.findId(clean, p.year?.toString() ?: y, false)
                                    if (id == null) msg = "Couldn't find it on TMDB, so it can't be added. Check the TMDB key, or try again later."
                                    else { Cheesy.addByHand(p.key, k, id); msg = "Added to $label." }
                                }
                            }, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier)
                        }
                        Chip("Back to the list", false, onClick = { picked = null; msg = "" })
                    }
                    if (msg.isNotBlank()) Text(msg, color = C.Accent, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
                }
            } else LazyColumn(contentPadding = PaddingValues(48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(title, color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text(if (hits.isEmpty()) "None of your on-demand movies has \"$q\" in its title." else "Your on-demand movies with \"$q\" in the title:",
                        color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Chip("Search again", hits.isEmpty(), onClick = { query = null }, modifier = if (hits.isEmpty()) Modifier.focusRequester(first) else Modifier)
                        Chip("Done", false, onClick = onDone)
                    }
                }
                items(hits, key = { it.key }) { m ->
                    val lf = Cheesy.libFilmForMovie(m)
                    Chip(m.name + (m.year?.let { " ($it)" } ?: "") + (lf?.let { "  ·  counted: " + listOfNotNull(if (it.film.xmas) "Christmas" else null, if (it.film.romance) "Romance" else null).joinToString(" + ") } ?: ""),
                        false, onClick = { picked = m }, modifier = if (m === hits.first()) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
    }
}
