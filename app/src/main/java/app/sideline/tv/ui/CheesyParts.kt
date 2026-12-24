package app.sideline.tv.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.R
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Cheesy
import app.sideline.tv.data.CheesyWatch
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** The colours and words of one section. Christmas: evergreen, cranberry and gold. Romance: rose, blush pink and gold. */
data class Look(
    val kind: Cheesy.Kind, val bg: Color, val card: Color, val card2: Color, val accent: Color, val red: Color,
    val text: Color, val muted: Color, val name: String,
)

val XmasLook = Look(Cheesy.Kind.CHRISTMAS, Color(0xFF0E2B20), Color(0xFF173D2E), Color(0xFF235440), Color(0xFFE8C46A), Color(0xFFB3262E),
    Color(0xFFFFF6E5), Color(0xFFE3DACA), "Christmas")
val RomanceLook = Look(Cheesy.Kind.ROMANCE, Color(0xFF2B1320), Color(0xFF3F1D2F), Color(0xFF572A41), Color(0xFFF4A9C0), Color(0xFFD94A72),
    Color(0xFFFFF1F4), Color(0xFFEBD3DA), "Romance")

fun lookFor(k: Cheesy.Kind) = if (k == Cheesy.Kind.CHRISTMAS) XmasLook else RomanceLook

/** Serif for titles (Playfair Display, already in the app). */
val Serif = FontFamily(
    androidx.compose.ui.text.font.Font(R.font.playfair_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(R.font.playfair_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(R.font.playfair_bold, FontWeight.Bold),
)

// ---------------- Decorations ----------------

/** Gently falling snow (Christmas) or slowly rising hearts (Romance), behind everything. */
@Composable
fun Decorations(look: Look, modifier: Modifier = Modifier) {
    val level by app.sideline.tv.data.Smooth.deco.collectAsState()
    if (level == app.sideline.tv.data.Smooth.Deco.OFF) return
    val gentle = level == app.sideline.tv.data.Smooth.Deco.GENTLE
    // Our own clock instead of an every-frame animation: Gentle moves 20 times a second, Full 30,
    // and nothing moves (so nothing is redrawn) while the remote is being pressed.
    val phase = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    SafeEffect(level) {
        val step = if (gentle) 50L else 33L
        var last = System.nanoTime()
        while (true) {
            delay(step)
            val now = System.nanoTime()
            if (!app.sideline.tv.data.Smooth.busy) phase.floatValue = (phase.floatValue + (now - last) / 1e9f / 24f) % 1f
            last = now
        }
    }
    val xmas = look.kind == Cheesy.Kind.CHRISTMAS
    val count = if (xmas) (if (gentle) 18 else 34) else (if (gentle) 8 else 14)
    val flakes = remember(count) { List(count) { i -> Triple(rnd(i, 1), rnd(i, 2), rnd(i, 3)) } }
    Canvas(modifier.fillMaxSize().graphicsLayer()) {
        val p = phase.floatValue
        flakes.forEachIndexed { i, (x0, y0, s) ->
            val speed = 0.6f + s * 0.8f
            if (xmas) {
                val y = ((y0 + p * speed) % 1f) * size.height
                val x = x0 * size.width + kotlin.math.sin((p * 6.283f * 2 + i).toDouble()).toFloat() * 14f
                drawCircle(Color.White.copy(alpha = 0.55f + s * 0.3f), radius = 2.5f + s * 4f, center = Offset(x, y))
            } else {
                val y = (1f - ((y0 + p * speed * 0.6f) % 1f)) * size.height
                val x = x0 * size.width + kotlin.math.sin((p * 6.283f + i).toDouble()).toFloat() * 20f
                heart(Offset(x, y), 16f + s * 22f, look.accent.copy(alpha = 0.16f + s * 0.14f))
            }
        }
    }
}

private fun rnd(i: Int, s: Int): Float { val x = kotlin.math.sin(i * 12.9898 + s * 78.233) * 43758.5453; return (x - kotlin.math.floor(x)).toFloat() }

fun DrawScope.heart(c: Offset, w: Float, color: Color, stroke: Float = 0f) {
    val h = w * 0.9f
    val p = Path().apply {
        moveTo(c.x, c.y + h * 0.45f)
        cubicTo(c.x - w * 0.9f, c.y - h * 0.05f, c.x - w * 0.45f, c.y - h * 0.75f, c.x, c.y - h * 0.25f)
        cubicTo(c.x + w * 0.45f, c.y - h * 0.75f, c.x + w * 0.9f, c.y - h * 0.05f, c.x, c.y + h * 0.45f)
        close()
    }
    if (stroke > 0f) drawPath(p, color, style = Stroke(stroke)) else drawPath(p, color)
}

fun DrawScope.ornament(c: Offset, r: Float, fill: Color?, ring: Color) {
    drawRect(Color(0xFFC9A24A), topLeft = Offset(c.x - r * 0.28f, c.y - r * 1.32f), size = Size(r * 0.56f, r * 0.42f))
    if (fill != null) drawCircle(fill, r, c)
    drawCircle(ring, r, c, style = Stroke(r * 0.12f))
    if (fill != null) drawArc(ring, 20f, 140f, false, topLeft = Offset(c.x - r * 0.7f, c.y - r * 0.55f), size = Size(r * 1.4f, r * 0.9f), style = Stroke(r * 0.1f))
}

/** String of twinkling lights (Christmas) or little hearts (Romance) along the top. */
@Composable
fun Garland(look: Look, modifier: Modifier = Modifier) {
    val level by app.sideline.tv.data.Smooth.deco.collectAsState()
    if (level == app.sideline.tv.data.Smooth.Deco.OFF) return
    // Full: the lights twinkle (10 times a second, paused while the remote is pressed). Gentle: they stay lit.
    val twState = remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    if (level == app.sideline.tv.data.Smooth.Deco.FULL) SafeEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            delay(100)
            if (!app.sideline.tv.data.Smooth.busy) {
                val x = ((System.currentTimeMillis() - start) % 4800L) / 2400f
                twState.floatValue = if (x <= 1f) x else 2f - x
            }
        }
    }
    val colors = remember { listOf(Color(0xFFE8473F), Color(0xFFF2C14E), Color(0xFF4FB477), Color(0xFF5AA9E6), Color(0xFFF2F2EA)) }
    Canvas(modifier.fillMaxWidth().height(22.dp).graphicsLayer()) {
        val tw = twState.floatValue
        drawLine(Color(0xFF2F4A3B).copy(alpha = if (look.kind == Cheesy.Kind.CHRISTMAS) 1f else 0f), Offset(0f, 3f), Offset(size.width, 3f), 3f)
        val n = 48
        for (i in 0 until n) {
            val x = (i + 0.5f) * size.width / n
            val a = if (i % 2 == 0) 0.55f + 0.45f * tw else 1f - 0.45f * tw
            if (look.kind == Cheesy.Kind.CHRISTMAS) {
                drawOval(colors[i % 5].copy(alpha = a), topLeft = Offset(x - 6f, 6f), size = Size(12f, 17f))
            } else heart(Offset(x, 12f), 13f, (if (i % 3 == 0) look.accent2() else look.accent).copy(alpha = a * 0.9f))
        }
    }
}

private fun Look.accent2() = Color(0xFFE8C46A)

@Composable
fun KindIcon(kind: Cheesy.Kind, size: Int = 30, color: Color = Color.Unspecified) {
    Canvas(Modifier.size(size.dp)) {
        if (kind == Cheesy.Kind.CHRISTMAS) {
            val w = this.size.width; val h = this.size.height
            val p = Path().apply { moveTo(w / 2, h * 0.05f); lineTo(w * 0.92f, h * 0.8f); lineTo(w * 0.08f, h * 0.8f); close() }
            drawPath(p, if (color == Color.Unspecified) Color(0xFF3F8F5E) else color)
            drawRect(Color(0xFF7A5A1F), topLeft = Offset(w * 0.42f, h * 0.8f), size = Size(w * 0.16f, h * 0.18f))
            drawCircle(Color(0xFFE8C46A), w * 0.08f, Offset(w / 2, h * 0.08f))
        } else heart(Offset(this.size.width / 2, this.size.height / 2), this.size.width * 0.62f, if (color == Color.Unspecified) Color(0xFFF4A9C0) else color)
    }
}

/** 1–5 ornaments (Christmas) or hearts (Romance) as text, for under posters. */
fun ratingText(kind: Cheesy.Kind, n: Int): String = if (n <= 0) "" else (if (kind == Cheesy.Kind.CHRISTMAS) "🎄" else "❤").repeat(n)

// ---------------- Rows and cards ----------------

@Composable
fun CheesyRowTitle(text: String, look: Look, note: String? = null) {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)) {
        Text(text, color = look.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
        if (note != null) Text("  ·  $note", color = look.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
    }
}

/** Opens a film's page; the remote's ≡ (Menu) button offers to hide it. */
fun openFilm(f: Cheesy.Film) {
    Pages.open(Page.Title(f.toTitle(), movie = Cheesy.libFilm(f.id)?.movie))
}

fun askHide(f: Cheesy.Film) {
    Confirm.ask("Hide \"${f.title}\"?", "It won't show anywhere in the app. You can bring it back in Settings → Hidden movies.", "Hide", destructive = true) {
        Cheesy.hide(f.id)
    }
}

@Composable
fun FilmPoster(f: Cheesy.Film, look: Look, modifier: Modifier = Modifier, badge: String? = null, meta: String? = null, ornaments: Int? = null) {
    val r = ornaments ?: run {
        val ratings by app.sideline.tv.data.Trakt.ratings.collectAsState()
        CheesyWatch.ornaments(ratings["movie:${f.id}"])
    }
    PosterCard(
        f.title, f.poster, onClick = { openFilm(f) }, modifier = modifier,
        badge = badge, badgeColor = look.red, badgeTextColor = Color.White,
        onFocus = { Backdrop.url.value = f.backdrop },
        onMenu = { askHide(f) },
        meta = meta ?: listOfNotNull(f.year?.toString(), ratingText(look.kind, r).takeIf { it.isNotEmpty() }).joinToString(" · "),
    )
}

/** On TV right now: poster, LIVE + channel, title, time left. OK opens the film's page (Watch now is there). */
@Composable
fun AiringNowCard(a: Cheesy.Airing, look: Look) {
    FocusCard(onClick = { openFilm(a.film) }, onFocus = { Backdrop.url.value = a.film.backdrop }, onMenu = { askHide(a.film) },
        modifier = Modifier.width(380.dp).height(158.dp)) { _ ->
        Row(Modifier.fillMaxSize().background(look.card.copy(alpha = 0.92f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = a.film.poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(92.dp).height(138.dp).clip(RoundedCornerShape(8.dp)).background(look.card2))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.background(look.red, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(a.channel.name, color = look.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(a.film.title, color = look.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = Serif, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, lineHeight = 23.sp)
                val nowS = System.currentTimeMillis() / 1000
                val left = ((a.item.end - nowS) / 60).coerceAtLeast(0)
                Text("${if (left >= 60) "${left / 60} hr ${left % 60} min" else "$left min"} left", color = look.muted, fontSize = 14.sp)
                val frac = ((nowS - a.item.start).toFloat() / (a.item.end - a.item.start).coerceAtLeast(1)).fracIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(look.text.copy(alpha = 0.18f))) {
                    Box(Modifier.fillMaxWidth(frac).height(6.dp).background(look.accent))
                }
            }
        }
    }
}

/** Coming up tonight: poster, start time, title, channel, and a bell when a reminder is set. */
@Composable
fun AiringNextCard(a: Cheesy.Airing, look: Look) {
    val reminders by SidelineApp.reminders.list.collectAsState()
    val on = reminders.any { it.channelKey == a.channel.key && it.start == a.item.start }
    FocusCard(onClick = { openFilm(a.film) }, onFocus = { Backdrop.url.value = a.film.backdrop }, onMenu = { askHide(a.film) },
        modifier = Modifier.width(340.dp).height(128.dp)) { _ ->
        Row(Modifier.fillMaxSize().background(look.card.copy(alpha = 0.92f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = a.film.poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(72.dp).height(108.dp).clip(RoundedCornerShape(7.dp)).background(look.card2))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(dayTimeIfNotToday(a.item.start * 1000), color = look.accent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(a.film.title, color = look.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = Serif, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
                Text(a.channel.name, color = look.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (on) Text("🔔", fontSize = 22.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

fun dayTimeIfNotToday(ms: Long): String {
    val cal = java.util.Calendar.getInstance()
    val today = cal.get(java.util.Calendar.DAY_OF_YEAR)
    cal.timeInMillis = ms
    return if (cal.get(java.util.Calendar.DAY_OF_YEAR) == today) timeOf(ms) else dayTimeOf(ms)
}

// ---------------- Rating ----------------

private val ORN_LABELS = listOf("Not for me", "It was OK", "Good", "Really good", "Loved it!")

/** Five big ornaments (or hearts) to pick from. */
@Composable
fun RatingPicker(kind: Cheesy.Kind, current: Int, onPick: (Int) -> Unit, firstFocus: FocusRequester) {
    val look = lookFor(kind)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        (1..5).forEach { n ->
            FocusCard(onClick = { onPick(n) }, shape = RoundedCornerShape(16.dp), scaleOnFocus = 1.08f,
                modifier = Modifier.width(112.dp).height(128.dp).then(if (n == (if (current > 0) current else 4)) Modifier.focusRequester(firstFocus) else Modifier)) { f ->
                Column(Modifier.fillMaxSize().background(if (f) look.accent.copy(alpha = 0.18f) else Color.Transparent).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Canvas(Modifier.size(54.dp)) {
                        val c = Offset(size.width / 2, size.height * 0.58f)
                        if (kind == Cheesy.Kind.CHRISTMAS) ornament(c, size.width * 0.36f, if (n <= current || f) look.red else null, look.accent)
                        else if (n <= current || f) heart(Offset(size.width / 2, size.height / 2), size.width * 0.7f, look.red)
                        else heart(Offset(size.width / 2, size.height / 2), size.width * 0.7f, look.accent, stroke = 4f)
                    }
                    Text(ORN_LABELS[n - 1], color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        maxLines = 2, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

/** "Did you enjoy it?" right after a film ends (shown on the main screen once the player closes). */
@Composable
fun CheesyRateHost() {
    val ask by CheesyWatch.ask.collectAsState()
    val a = ask ?: return
    val kind = if (a.film.xmas) Cheesy.Kind.CHRISTMAS else Cheesy.Kind.ROMANCE
    val look = lookFor(kind)
    val first = remember(a) { FocusRequester() }
    SafeEffect(a) { delay(300); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog({ CheesyWatch.dismissAsk() }) {
        Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(24.dp)).background(look.bg).border(3.dp, look.accent, RoundedCornerShape(24.dp)).padding(32.dp)) {
                AsyncImage(model = a.film.poster, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(150.dp).height(225.dp).clip(RoundedCornerShape(12.dp)).background(look.card2))
                Spacer(Modifier.width(28.dp))
                Column {
                    Text(a.note, color = look.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(a.film.title, color = look.muted, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
                    Text("Did you enjoy it?", color = look.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = Serif,
                        modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                    RatingPicker(kind, CheesyWatch.rating(a.film.id), onPick = { CheesyWatch.rate(a.film.id, it); CheesyWatch.dismissAsk() }, firstFocus = first)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 18.dp)) {
                        Chip("Skip for now", false, onClick = { CheesyWatch.dismissAsk() })
                        Chip("I didn't watch this – don't count it", false, onClick = { CheesyWatch.remove(a.film.id); CheesyWatch.dismissAsk() })
                    }
                }
            }
        }
    }
}

/** The same picker from a film's page. */
@Composable
fun CheesyRateDialog(id: String, kind: Cheesy.Kind, onDone: () -> Unit) {
    val look = lookFor(kind)
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDone) {
        Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.clip(RoundedCornerShape(24.dp)).background(look.bg).border(3.dp, look.accent, RoundedCornerShape(24.dp)).padding(32.dp)) {
                Text("Your rating", color = look.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = Serif, modifier = Modifier.padding(bottom = 14.dp))
                RatingPicker(kind, CheesyWatch.rating(id), onPick = { CheesyWatch.rate(id, it); onDone() }, firstFocus = first)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 18.dp)) {
                    Chip("Cancel", false, onClick = onDone)
                    if (CheesyWatch.rating(id) > 0) Chip("Remove my rating", false, onClick = { app.sideline.tv.data.Trakt.unrate(false, id); onDone() })
                }
            }
        }
    }
}

@Composable
fun CheesyMessage(look: Look, title: String, body: String) {
    Column(Modifier.padding(start = 8.dp, top = 30.dp).width(760.dp).clip(RoundedCornerShape(18.dp)).background(look.card).padding(26.dp)) {
        Text(title, color = look.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = Serif)
        Text(body, color = look.muted, fontSize = 17.sp, lineHeight = 25.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

