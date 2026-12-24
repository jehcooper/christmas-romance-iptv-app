package app.sideline.tv.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Kim & Jane's Cheesy Movie Database: which movies count as Christmas and which as Romance.
 *
 * 1. A local database of every Christmas movie and every feel-good romance on TMDB is downloaded (TMDB "discover"
 *    lists, about 1,000–2,000 requests the first time) and kept on the stick for 14 days.
 *      - Christmas = TMDB keywords "christmas", "christmas eve", "santa claus"… (Christmas horror left out unless switched on).
 *      - Romance   = TMDB genre Romance AND (Comedy, TV Movie or Family), never Horror, Thriller, Crime, War or Mystery
 *                    (so sad dramas and Lifetime thrillers stay out; thrillers can be switched on in Settings).
 * 2. Your on-demand movies are matched to that database by TMDB id (when the provider sends one) or by title + year.
 * 3. The TV guide (US, Canada and UK channels) is matched the same way, so films on live TV are found too.
 * Matches with no year to check are "unsure": they show, and wait in Settings → Check unsure matches for a yes or no.
 */
object Cheesy {
    enum class Kind { CHRISTMAS, ROMANCE }

    /** One film in the database. [genres] are TMDB genre ids. */
    data class Film(
        val id: String, val title: String, val year: Int?, val poster: String?, val backdrop: String?,
        val genres: Set<Int>, val popularity: Double, val score: Double?, val overview: String,
        val xmas: Boolean, val romance: Boolean,
        /** Theme letters from TMDB keywords (see [THEMES]): S small town, R royal, W wedding, V Valentine's Day, D dogs… */
        val themes: String = "",
    ) {
        fun has(theme: Char) = theme in themes
        fun isKind(k: Kind) = if (k == Kind.CHRISTMAS) xmas else romance
        fun toTitle() = Discover.Title(id, false, title, year?.toString() ?: "", overview, poster, backdrop, score,
            genres.map { it.toString() }, popularity)
    }

    /** A film you can play on demand ([copies] = the same film from other accounts or in other qualities). */
    data class LibFilm(val film: Film, val movie: Movie, val sure: Boolean)

    /** A film on a live channel. */
    data class Airing(val film: Film, val channel: Channel, val item: EpgItem) {
        val key get() = "${channel.key}@${item.start}"
        val isNow get() = System.currentTimeMillis() / 1000 in item.start until item.end
    }

    // TMDB movie genre ids.
    const val G_ROMANCE = 10749; const val G_COMEDY = 35; const val G_TVMOVIE = 10770; const val G_FAMILY = 10751
    const val G_ANIMATION = 16; const val G_HORROR = 27; const val G_THRILLER = 53; const val G_CRIME = 80
    const val G_WAR = 10752; const val G_MYSTERY = 9648; const val G_DRAMA = 18

    private val scope = CoroutineScope(SupervisorJob() + Smooth.bg + CrashLog.handler)
    private lateinit var sp: android.content.SharedPreferences
    private lateinit var dir: File

    // ---------------- Settings (kept on the stick, in the backup too) ----------------

    /** Films you hid (never shown). */
    val hidden = MutableStateFlow<Set<String>>(emptySet())
    /** Unsure matches you said yes to (movie key). */
    val approved = MutableStateFlow<Set<String>>(emptySet())
    /** Matches you said no to (movie key): that library movie is never counted. */
    val rejected = MutableStateFlow<Set<String>>(emptySet())
    /** Library movies you added by hand: "movieKey|C" or "movieKey|R" → its TMDB id after "=". */
    val added = MutableStateFlow<Set<String>>(emptySet())
    val thrillers = MutableStateFlow(false)
    val xmasHorror = MutableStateFlow(false)
    val onlyUsCaUk = MutableStateFlow(true)
    /** Percent of a film's real running time that counts as watched on live TV. */
    val watchedPct = MutableStateFlow(75)
    val pin = MutableStateFlow("")
    /** The extra row picked with "Choose a type", per section ("" = none). */
    val picked = MutableStateFlow<Map<Kind, String>>(emptyMap())
    fun setPicked(k: Kind, type: String) {
        picked.value = picked.value + (k to type)
        sp.edit().putString("cheesyPicked" + k.name, type).apply()
    }

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("sideline", Context.MODE_PRIVATE)
        dir = ctx.filesDir.resolve("cheesy").apply { mkdirs() }
        hidden.value = sp.getStringSet("cheesyHidden", emptySet())!!.toSet()
        approved.value = sp.getStringSet("cheesyApproved", emptySet())!!.toSet()
        rejected.value = sp.getStringSet("cheesyRejected", emptySet())!!.toSet()
        added.value = sp.getStringSet("cheesyAdded", emptySet())!!.toSet()
        thrillers.value = sp.getBoolean("cheesyThrillers", false)
        xmasHorror.value = sp.getBoolean("cheesyXmasHorror", false)
        onlyUsCaUk.value = sp.getBoolean("cheesyUsCaUk", true)
        watchedPct.value = sp.getInt("cheesyWatchedPct", 75)
        pin.value = sp.getString("cheesyPin", "") ?: ""
        picked.value = Kind.entries.associateWith { sp.getString("cheesyPicked" + it.name, "") ?: "" }
    }

    private fun saveSet(key: String, flow: MutableStateFlow<Set<String>>, v: Set<String>) {
        flow.value = v; sp.edit().putStringSet(key, v).apply(); rematch()
    }
    fun hide(id: String) = saveSet("cheesyHidden", hidden, hidden.value + id)
    fun unhide(id: String) = saveSet("cheesyHidden", hidden, hidden.value - id)
    fun approve(movieKey: String) = saveSet("cheesyApproved", approved, approved.value + movieKey)
    fun reject(movieKey: String) = saveSet("cheesyRejected", rejected, rejected.value + movieKey)
    fun unreject(movieKey: String) = saveSet("cheesyRejected", rejected, rejected.value - movieKey)
    fun addByHand(movieKey: String, kind: Kind, tmdbId: String) =
        saveSet("cheesyAdded", added, added.value.filterNot { it.startsWith("$movieKey|") }.toSet() + "$movieKey|${if (kind == Kind.CHRISTMAS) "C" else "R"}=$tmdbId")
    fun setThrillers(v: Boolean) { thrillers.value = v; sp.edit().putBoolean("cheesyThrillers", v).apply(); rebuild() }
    fun setXmasHorror(v: Boolean) { xmasHorror.value = v; sp.edit().putBoolean("cheesyXmasHorror", v).apply(); rebuild() }
    fun setOnlyUsCaUk(v: Boolean) { onlyUsCaUk.value = v; sp.edit().putBoolean("cheesyUsCaUk", v).apply(); rematch() }
    fun setWatchedPct(v: Int) { watchedPct.value = v; sp.edit().putInt("cheesyWatchedPct", v).apply() }
    fun setPin(v: String) { pin.value = v; sp.edit().putString("cheesyPin", v).apply() }

    // ---------------- The database ----------------

    @Volatile private var films: Map<String, Film> = emptyMap()
    @Volatile private var byNorm: Map<String, List<Film>> = emptyMap()
    @Volatile private var builtAt = 0L
    @Volatile private var building = false

    data class Status(
        val db: String = "Not built yet", val dbChristmas: Int = 0, val dbRomance: Int = 0, val dbBuilt: Long = 0,
        val libChecked: Int = 0, val libChristmas: Int = 0, val libRomance: Int = 0, val libUnsure: Int = 0,
        val channelsScanned: Int = 0, val channelsUsCaUk: Int = 0, val airings: Int = 0, val lastMatch: Long = 0,
        val error: String? = null, val progress: String? = null,
    )
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    fun film(id: String): Film? = films[id]

    private val _library = MutableStateFlow<List<LibFilm>>(emptyList())
    /** Christmas and Romance films you can play on demand (one per film). */
    val library: StateFlow<List<LibFilm>> = _library
    private val _unsure = MutableStateFlow<List<LibFilm>>(emptyList())
    /** Matches with no year to check, waiting for your yes or no. */
    val unsure: StateFlow<List<LibFilm>> = _unsure
    private val _airings = MutableStateFlow<List<Airing>>(emptyList())
    /** Christmas and Romance films on live TV, now and in the next 48 hours (not ones you have on demand). */
    val airings: StateFlow<List<Airing>> = _airings
    private val _romanceChannels = MutableStateFlow<List<Channel>>(emptyList())
    /** Hallmark, Lifetime, Great American Family, UPtv… (US, Canada and UK only). */
    val romanceChannels: StateFlow<List<Channel>> = _romanceChannels
    @Volatile private var libByMovie: Map<String, LibFilm> = emptyMap()
    @Volatile private var libById: Map<String, LibFilm> = emptyMap()
    private val _version = MutableStateFlow(0)
    /** Bumps whenever any list here changes. */
    val version: StateFlow<Int> = _version
    private val _airTick = MutableStateFlow(0)
    /** Bumps every 5 minutes when "On TV now" / "Coming up" are refreshed. */
    val airTick: StateFlow<Int> = _airTick

    fun libFilm(id: String): LibFilm? = libById[id]
    fun libFilmForMovie(m: Movie): LibFilm? = libByMovie[m.key]
    @Volatile private var airById: Map<String, List<Airing>> = emptyMap()
    fun airingsFor(id: String): List<Airing> = airById[id].orEmpty()
    /** Something you can watch: on demand, or coming up on TV. */
    fun watchable(id: String): Boolean = id in libById || id in airById
    /** Channels showing a film of this kind right now (for the player's channel list and ▲▼). */
    fun nowChannels(k: Kind): List<Channel> = _airings.value.filter { it.isNow && it.film.isKind(k) }.map { it.channel }.distinctBy { it.key }
    fun kindsOf(id: String): Set<Kind> = (films[id] ?: libById[id]?.film)?.let { f ->
        buildSet { if (f.xmas) add(Kind.CHRISTMAS); if (f.romance) add(Kind.ROMANCE) }
    } ?: emptySet()

    fun start() {
        scope.launch {
            loadDb()
            match()
            if (films.isEmpty() || builtAt == 0L || System.currentTimeMillis() - builtAt > 14L * 24 * 3600_000) {
                delay(15_000)   // let the library load first
                build()
            }
            // A TMDB key added later (first setup): build the list as soon as it's there.
            app.sideline.tv.SidelineApp.prefs.tmdbKey.collect { k -> if (k.isNotBlank() && films.isEmpty()) { delay(3_000); build() } }
        }
        // Re-match whenever the library, the channels or the TV guide change.
        scope.launch {
            combine(app.sideline.tv.SidelineApp.repo.movies, app.sideline.tv.SidelineApp.repo.channels, FullGuide.version,
                app.sideline.tv.SidelineApp.prefs.hiddenCats) { _, _, _, _ -> Unit }
                .collect { delay(2_000); match() }
        }
        // Keeps "On TV now" fresh (programmes end, new ones start).
        // Only the TV rows change here; the rest of the app re-sorts at most once an hour for it.
        scope.launch {
            var lastBump = System.currentTimeMillis()
            while (true) {
                delay(5 * 60_000L)
                val before = airById.keys
                matchAirings()
                _airTick.value++
                if (airById.keys != before && System.currentTimeMillis() - lastBump > 60 * 60_000L) { lastBump = System.currentTimeMillis(); _version.value++ }
            }
        }
    }

    /** Downloads the database again (Settings → Rebuild, or after changing a rule). */
    fun rebuild() { scope.launch { build() } }

    private fun rematch() { scope.launch { match() } }

    private fun dbFile() = File(dir, "films.tsv")

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun loadDb() {
        try {
            val f = dbFile()
            if (!f.exists()) return
            val m = HashMap<String, Film>()
            f.bufferedReader().useLines { lines ->
                lines.forEachIndexed { i, l ->
                    if (i == 0) {
                        // "#<time>|v2": lists from before the theme rows (no |v2) are rebuilt once.
                        val h = l.removePrefix("#").trim()
                        builtAt = if (h.endsWith("|v$DB_VERSION")) h.substringBefore('|').toLongOrNull() ?: 0L else 0L
                        return@forEachIndexed
                    }
                    val c = l.split('\t')
                    if (c.size < 11) return@forEachIndexed
                    m[c[0]] = Film(c[0], c[1], c[2].toIntOrNull(), c[3].ifBlank { null }, c[4].ifBlank { null },
                        c[5].split(',').mapNotNull { it.toIntOrNull() }.toSet(), c[6].toDoubleOrNull() ?: 0.0, c[7].toDoubleOrNull(),
                        c[10], c[8] == "1", c[9] == "1", c.getOrNull(11) ?: "")
                }
            }
            setFilms(m)
        } catch (e: Exception) { CrashLog.skipped(e, "reading the Christmas & Romance database") }
    }

    private fun setFilms(m: Map<String, Film>) {
        films = m
        byNorm = m.values.groupBy { Discover.norm(it.title) }
        _status.value = _status.value.copy(
            db = if (m.isEmpty()) "Not built yet" else "Ready", dbChristmas = m.values.count { it.xmas }, dbRomance = m.values.count { it.romance },
            dbBuilt = builtAt,
        )
    }

    private fun saveDb(m: Map<String, Film>) {
        val tmp = File(dir, "films.tsv.part")
        tmp.bufferedWriter().use { w ->
            w.write("#$builtAt|v$DB_VERSION\n")
            for (f in m.values) {
                w.write(listOf(f.id, clean(f.title), f.year?.toString() ?: "", f.poster ?: "", f.backdrop ?: "", f.genres.joinToString(","),
                    "%.2f".format(java.util.Locale.US, f.popularity), f.score?.let { "%.1f".format(java.util.Locale.US, it) } ?: "",
                    if (f.xmas) "1" else "0", if (f.romance) "1" else "0", clean(f.overview).take(300), f.themes).joinToString("\t"))
                w.write("\n")
            }
        }
        tmp.renameTo(dbFile())
    }

    private fun img(p: String?, size: String) = p?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/$size$it" }

    /** All pages of one TMDB discover list (at most 500 pages, TMDB's own limit). */
    private const val DB_VERSION = 3
    val THEME_NAMES = mapOf('S' to "Small Town", 'R' to "Royal", 'W' to "Weddings", 'V' to "Valentine's Day", 'D' to "Dogs & Pets",
        'B' to "Baking & Cooking", 'N' to "Snowed In", 'I' to "Inns & B&Bs", 'C' to "Ranch & Country", 'P' to "Single Parents",
        'K' to "Santa & the North Pole", 'M' to "Magic & Wishes", 'X' to "Second Chances", 'H' to "Matchmaking & Fake Dating")
    // TMDB keyword names are matched exactly; ones TMDB doesn't have are simply skipped.
    private val THEMES = listOf(
        Triple('S', listOf("small town", "hometown"), setOf("small town", "small town life", "small-town", "small town america", "hometown", "return to hometown", "returning home", "country town")),
        Triple('R', listOf("royalty", "prince", "princess", "royal"), setOf("royalty", "prince", "princess", "royal family", "royal wedding", "fictional kingdom", "monarchy", "king", "queen", "crown prince")),
        Triple('W', listOf("wedding", "bride"), setOf("wedding", "wedding planner", "bride", "bridesmaid", "marriage proposal", "wedding dress", "wedding ceremony", "engagement", "groom")),
        Triple('V', listOf("valentine"), setOf("valentine's day", "valentine", "valentines day")),
        Triple('D', listOf("dog", "puppy", "cat", "pet"), setOf("dog", "dogs", "puppy", "pet", "pets", "dog lover", "cat", "animal shelter", "golden retriever", "corgi", "dog walker", "pet adoption")),
        Triple('B', listOf("baking", "bakery", "cooking", "chef", "gingerbread"), setOf("baking", "bakery", "cooking", "chef", "cookie", "cookies", "baking contest", "cooking competition", "gingerbread", "gingerbread house", "cake", "baker")),
        Triple('N', listOf("snowed in", "snowstorm", "blizzard"), setOf("snowed in", "snowstorm", "blizzard", "snow storm", "winter storm", "stranded", "snowbound")),
        Triple('I', listOf("inn", "bed and breakfast", "lodge"), setOf("inn", "bed and breakfast", "lodge", "ski lodge", "country inn", "hotel")),
        Triple('C', listOf("ranch", "cowboy", "farm"), setOf("ranch", "cowboy", "farm", "rodeo", "horse", "tree farm", "christmas tree farm", "farmer", "country music")),
        Triple('P', listOf("single mother", "single father", "widower"), setOf("single mother", "single father", "single parent", "widower", "widow")),
        Triple('K', listOf("santa claus", "north pole", "elf"), setOf("santa claus", "north pole", "elf", "mrs. claus", "reindeer", "santa's workshop")),
        Triple('M', listOf("magic", "time travel", "wish", "angel"), setOf("magic", "time travel", "wish", "christmas magic", "guardian angel", "angel", "body swap", "fairy godmother", "wish fulfillment", "alternate reality")),
        Triple('X', listOf("second chance", "high school sweetheart", "first love", "ex-boyfriend"), setOf("second chance", "second chance romance", "high school sweetheart", "first love", "ex-boyfriend", "ex-girlfriend", "old flame", "reunion", "former lover")),
        Triple('H', listOf("matchmaker", "fake relationship", "fake dating", "dating app"), setOf("matchmaker", "matchmaking", "fake relationship", "fake dating", "fake girlfriend", "fake boyfriend", "pretend relationship", "dating app", "blind date")),
    )

    private suspend fun discoverAll(params: Map<String, String>, gate: Semaphore, label: String, maxPages: Int = 500): List<kotlinx.serialization.json.JsonObject> {
        val first = Tmdb.get("discover/movie", params + mapOf("page" to "1", "include_adult" to "false")) ?: return emptyList()
        val pages = (first.s("total_pages")?.toIntOrNull() ?: 1).coerceIn(1, maxPages)
        val out = java.util.Collections.synchronizedList(ArrayList<kotlinx.serialization.json.JsonObject>())
        first["results"].arr()?.mapNotNull { it.obj() }?.let { out.addAll(it) }
        var done = 1
        coroutineScope {
            (2..pages).map { p ->
                async {
                    gate.withPermit {
                        val o = try { Tmdb.get("discover/movie", params + mapOf("page" to "$p", "include_adult" to "false")) } catch (e: Exception) {
                            delay(1500); try { Tmdb.get("discover/movie", params + mapOf("page" to "$p", "include_adult" to "false")) } catch (_: Exception) { null }
                        }
                        o?.get("results").arr()?.mapNotNull { it.obj() }?.let { out.addAll(it) }
                        done++
                        if (done % 10 == 0) _status.value = _status.value.copy(progress = "Downloading $label… page $done of $pages")
                    }
                }
            }.awaitAll()
        }
        return out
    }

    private suspend fun build() {
        if (building || !Tmdb.configured) {
            if (!Tmdb.configured) _status.value = _status.value.copy(error = "Add a TMDB key in Settings first.")
            return
        }
        building = true
        try {
            _status.value = _status.value.copy(progress = "Finding Christmas keywords…", error = null)
            val wanted = setOf("christmas", "christmas eve", "santa claus", "christmas tree", "christmas party", "christmas carol",
                "christmas romance", "christmas movie", "christmas spirit", "christmas present", "christmas gift")
            val kw = (TmdbApi.keywords("christmas") + TmdbApi.keywords("santa claus") + TmdbApi.keywords("christmas eve"))
                .filter { it.name.lowercase() in wanted }.map { it.id }.distinct()
            if (kw.isEmpty()) throw RuntimeException(Tmdb.lastError.value ?: "TMDB didn't answer")
            val gate = Semaphore(6)
            val noXmas = if (xmasHorror.value) emptyList() else listOf(G_HORROR)
            val xmasRaw = discoverAll(buildMap {
                put("with_keywords", kw.joinToString("|")); put("sort_by", "popularity.desc")
                if (noXmas.isNotEmpty()) put("without_genres", noXmas.joinToString(","))
            }, gate, "Christmas movies")
            val bad = buildList { add(G_HORROR); add(G_WAR); if (!thrillers.value) { add(G_THRILLER); add(G_CRIME); add(G_MYSTERY) } }.joinToString(",")
            val romRaw = listOf(G_COMEDY, G_TVMOVIE, G_FAMILY).flatMap { g ->
                discoverAll(mapOf("with_genres" to "$G_ROMANCE,$g", "without_genres" to bad, "sort_by" to "popularity.desc"), gate,
                    "romance movies (${when (g) { G_COMEDY -> "rom-coms"; G_TVMOVIE -> "TV movies"; else -> "family" }})")
            }
            fun film(o: kotlinx.serialization.json.JsonObject, xmas: Boolean, romance: Boolean): Film? {
                val id = o.s("id") ?: return null
                return Film(id, o.s("title") ?: o.s("original_title") ?: return null, (o.s("release_date") ?: "").take(4).toIntOrNull(),
                    img(o.s("poster_path"), "w342"), img(o.s("backdrop_path"), "w780"),
                    o["genre_ids"].arr()?.mapNotNull { it.s()?.toIntOrNull() }?.toSet() ?: emptySet(),
                    o.s("popularity")?.toDoubleOrNull() ?: 0.0, o.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 }, o.s("overview") ?: "",
                    xmas, romance)
            }
            val m = HashMap<String, Film>()
            for (o in xmasRaw) film(o, xmas = true, romance = false)?.let { m[it.id] = it }
            for (o in romRaw) film(o, xmas = false, romance = true)?.let { f -> m[f.id] = m[f.id]?.copy(romance = true) ?: f }
            // A Christmas film that is also a feel-good romance counts in both sections.
            for ((id, f) in m) if (f.xmas && !f.romance && G_ROMANCE in f.genres &&
                f.genres.any { it == G_COMEDY || it == G_TVMOVIE || it == G_FAMILY } &&
                f.genres.none { it == G_HORROR || it == G_WAR || (!thrillers.value && (it == G_THRILLER || it == G_CRIME || it == G_MYSTERY)) }) m[id] = f.copy(romance = true)
            if (m.size < 50) throw RuntimeException(Tmdb.lastError.value ?: "TMDB sent back too little (${m.size} films)")
            // Theme rows: small town, royal, wedding, Valentine's Day (TMDB keywords on films already in the list).
            for ((letter, searchWords, names) in THEMES) {
                val ids = searchWords.flatMap { w -> try { TmdbApi.keywords(w) } catch (_: Exception) { emptyList() } }
                    .filter { it.name.lowercase() in names }.map { it.id }.distinct()
                if (ids.isEmpty()) continue
                // Three passes, so low-profile TV movies aren't crowded out by blockbusters: romances, TV movies, then the most popular of the rest.
                val base = mapOf("with_keywords" to ids.joinToString("|"), "without_genres" to bad, "sort_by" to "popularity.desc")
                val hits = discoverAll(base + ("with_genres" to "$G_ROMANCE"), gate, "tags (${THEME_NAMES[letter]})", maxPages = 40) +
                    discoverAll(base + ("with_genres" to "$G_TVMOVIE"), gate, "tags (${THEME_NAMES[letter]})", maxPages = 40) +
                    discoverAll(base, gate, "tags (${THEME_NAMES[letter]})", maxPages = 15)
                for (o in hits) { val id = o.s("id") ?: continue; m[id]?.let { f -> if (letter !in f.themes) m[id] = f.copy(themes = f.themes + letter) } }
            }
            builtAt = System.currentTimeMillis()
            saveDb(m)
            setFilms(m)
            _status.value = _status.value.copy(progress = null, error = null)
            match()
        } catch (e: Exception) {
            _status.value = _status.value.copy(progress = null, error = "Couldn't build the database: ${e.message}")
            CrashLog.skipped(e, "building the Christmas & Romance database")
        } finally { building = false }
    }

    // ---------------- Matching ----------------

    private fun pick(cands: List<Film>, year: Int?): Pair<Film, Boolean>? {
        if (cands.isEmpty()) return null
        if (year != null) return cands.firstOrNull { it.year != null && kotlin.math.abs(it.year - year) <= 1 }?.let { it to true }
        return cands.maxByOrNull { it.popularity }!! to (cands.size == 1)
    }

    /** The database film with this title (and year, if known), or null. */
    fun matchTitle(title: String, year: Int?): Film? = pick(candidates(title), year)?.first?.takeIf { it.id !in hidden.value }

    private val RX_GUIDE_PREFIX = Regex("^(movie|film|tv movie|premiere|new|special)\\s*[-:|]\\s*", RegexOption.IGNORE_CASE)
    /** Films a TV-guide title could be: as written, without "Movie - ", and the part after "Series - " or "Series: ". */
    private fun candidates(title: String): List<Film> {
        val t = RX_GUIDE_PREFIX.replace(title.trim(), "")
        byNorm[Discover.norm(t)]?.let { return it }
        for (sep in listOf(" - ", ": ", " – ")) {
            val i = t.indexOf(sep)
            if (i > 0) byNorm[Discover.norm(t.substring(i + sep.length))]?.let { return it }
        }
        return emptyList()
    }

    private val RX_US = Regex("^\\s*(us|usa|ca|can|uk|gb)\\s*[|:\\-]", RegexOption.IGNORE_CASE)
    private val RX_US_CAT = Regex("\\b(usa?|united states|american?|canada|canadian|ca|uk|united kingdom|british|england|gb)\\b", RegexOption.IGNORE_CASE)
    private val RX_ROMANCE_CH = Regex("hallmark|lifetime|\\blmn\\b|great american|\\bgaf\\b|gac family|\\bup ?tv\\b|\\buptv\\b|\\bw network\\b|\\bwnetwork\\b|lovenature", RegexOption.IGNORE_CASE)

    private fun usCaUk(c: Channel, cat: String): Boolean = RX_US.containsMatchIn(c.baseName) || RX_US_CAT.containsMatchIn(cat)

    @Volatile private var matching = false
    private suspend fun match() {
        if (matching || films.isEmpty()) return
        matching = true
        try {
            val repo = app.sideline.tv.SidelineApp.repo
            val hide = hidden.value
            val ok = approved.value
            val byHand = added.value.mapNotNull { s ->
                val key = s.substringBefore('|'); val rest = s.substringAfter('|')
                val kind = rest.substringBefore('='); val id = rest.substringAfter('=', "")
                if (id.isBlank()) null else key to (kind to id)
            }.toMap()
            val lib = LinkedHashMap<String, LibFilm>()
            val byMovie = HashMap<String, LibFilm>()
            val unsureList = ArrayList<LibFilm>()
            val movies = repo.movies.value
            val no = rejected.value
            val hiddenCats = app.sideline.tv.SidelineApp.prefs.hiddenCats.value
            for (mv in movies) {
                if ("vod:${mv.accountId}:${mv.categoryId}" in hiddenCats) continue
                val hand = byHand[mv.key]
                if (hand == null && mv.key in no) continue
                val res: Pair<Film, Boolean>? = when {
                    hand != null -> {
                        val base = films[hand.second] ?: Film(hand.second, MovieInfoService.cleanTitle(mv.name).first, mv.year, mv.poster, null,
                            emptySet(), 0.0, null, "", false, false)
                        (if (hand.first == "C") base.copy(xmas = true) else base.copy(romance = true)) to true
                    }
                    mv.tmdb != null -> films[mv.tmdb]?.let { it to true }
                    else -> pick(byNorm[Discover.norm(mv.name)].orEmpty(), mv.year)
                }
                val (f, sure0) = res ?: continue
                if (f.id in hide) continue
                val sure = sure0 || mv.key in ok
                val lf = LibFilm(f, mv, sure)
                byMovie[mv.key] = lf
                if (f.id !in lib) { lib[f.id] = lf; if (!sure) unsureList += lf }
            }
            libByMovie = byMovie
            libById = lib
            _library.value = lib.values.toList()
            _unsure.value = unsureList
            matchAirings()
            val all = lib.values
            _status.value = _status.value.copy(libChecked = movies.size, libChristmas = all.count { it.film.xmas },
                libRomance = all.count { it.film.romance }, libUnsure = unsureList.size, lastMatch = System.currentTimeMillis())
            _version.value++
        } catch (e: Exception) { CrashLog.skipped(e, "matching Christmas & Romance movies") }
        finally { matching = false }
    }

    private fun matchAirings() {
        val repo = app.sideline.tv.SidelineApp.repo
        val hide = hidden.value
        val now = System.currentTimeMillis() / 1000
        val cats = repo.liveCategories.value.associate { "${it.accountId}:${it.id}" to it.name }
        val hiddenCats = app.sideline.tv.SidelineApp.prefs.hiddenCats.value
        val chans = repo.channels.value.filter { c ->
            "live:${c.accountId}:${c.categoryId}" !in hiddenCats &&
                (!onlyUsCaUk.value || usCaUk(c, cats["${c.accountId}:${c.categoryId}"] ?: ""))
        }
        val out = ArrayList<Airing>()
        val seen = HashSet<String>()
        if (FullGuide.loaded) for (c in chans) {
            val list = FullGuide.forChannel(c.epgId) ?: continue
            for (p in list) {
                if (p.end <= now || p.start > now + 48 * 3600) continue
                val mins = (p.end - p.start) / 60
                if (mins < 65 && !(p.isMovie && mins >= 55)) continue   // films only, not half-hour episodes
                val (f, _) = pick(candidates(p.title), p.year) ?: continue
                if (f.id in hide || f.id in libById) continue            // on demand already: watch it any time instead
                if (!seen.add("${f.id}@${p.start}")) continue           // same film on an HD and an SD copy of a channel
                out += Airing(f, c, p)
            }
        }
        val sorted = out.sortedBy { it.item.start }
        airById = sorted.groupBy { it.film.id }
        _airings.value = sorted
        _romanceChannels.value = chans.filter { RX_ROMANCE_CH.containsMatchIn(it.baseName) }
            .distinctBy { normalizeChannelName(it.baseName) }.take(30)
        _status.value = _status.value.copy(channelsScanned = repo.channels.value.size, channelsUsCaUk = chans.size, airings = out.size)
    }

    // ---------------- "Why it's recommended" ----------------

    data class Tags(val keywords: Set<String>, val studios: Set<String>, val genres: Set<String>)
    private val tagCache = java.util.concurrent.ConcurrentHashMap<String, Tags>()
    private val tagGate = Semaphore(4)
    private val DULL = setOf("christmas", "christmas eve", "holiday", "holidays", "woman director", "duringcreditsstinger", "aftercreditsstinger",
        "romance", "love", "romantic comedy", "television movie", "tv movie", "hallmark", "christmas movie", "christmas romance", "falling in love",
        "romantic", "lgbt", "based on novel or book", "female protagonist", "male protagonist")

    /** TMDB keywords, studios and genres of a film (one small request, kept for the session). */
    suspend fun tagsOf(id: String): Tags? {
        tagCache[id]?.let { return it }
        return tagGate.withPermit {
            try {
                val o = Tmdb.get("movie/$id", mapOf("append_to_response" to "keywords")) ?: return@withPermit null
                val kw = o["keywords"].obj()?.get("keywords").arr()?.mapNotNull { it.obj()?.s("name")?.lowercase() }.orEmpty().toSet()
                val st = o["production_companies"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty().map { studioName(it) }.toSet()
                val g = o["genres"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty().toSet()
                Tags(kw, st, g).also { tagCache[id] = it }
            } catch (_: Exception) { null }
        }
    }

    private fun studioName(s: String) = when {
        s.contains("Crown Media", true) || s.contains("Hallmark", true) -> "Hallmark"
        s.contains("Lifetime", true) || s.contains("A+E", true) -> "Lifetime"
        s.contains("Great American", true) || s.contains("GAC", true) -> "Great American Family"
        s.contains("UP Entertainment", true) || s.contains("UPtv", true) -> "UPtv"
        s.contains("Netflix", true) -> "Netflix"
        else -> s
    }

    /** Up to three things two films share, in plain words: tags first, then the studio, then genres. */
    fun shared(a: Tags, b: Tags): List<String> {
        fun nice(k: String) = k.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        val kw = (a.keywords intersect b.keywords).filter { it !in DULL && it.length <= 24 }.map(::nice)
        val st = (a.studios intersect b.studios).filter { it.length <= 24 }
        val out = (kw.take(3) + st).distinct().take(3)
        return out.ifEmpty { (a.genres intersect b.genres).filter { it != "TV Movie" }.take(3) }
    }

    /** Why a title is (or isn't) in the app: for Settings → "Why is this movie here?". */
    fun explain(m: Movie): String {
        val hand = added.value.firstOrNull { it.startsWith("${m.key}|") }
        val cleaned = MovieInfoService.cleanTitle(m.name)
        val cands = byNorm[Discover.norm(m.name)].orEmpty()
        val lf = libByMovie[m.key]
        return buildString {
            append("Provider title: ${m.name}\nCleaned: \"${cleaned.first}\"" + (m.year?.let { ", year $it" } ?: ", no year from the provider") + "\n")
            if (m.tmdb != null) append("Provider's TMDB id: ${m.tmdb}" + (if (films[m.tmdb] != null) " (in the database)" else " (not a Christmas or feel-good romance film on TMDB)") + "\n")
            if (hand != null) append("Added by hand.\n")
            if (cands.isEmpty()) append("No Christmas or romance film on TMDB with that title.\n")
            else cands.take(5).forEach { f ->
                append("• Database: ${f.title} (${f.year ?: "?"})" + listOfNotNull(if (f.xmas) "Christmas" else null, if (f.romance) "Romance" else null)
                    .joinToString(" + ", prefix = " – ") + "\n")
            }
            when {
                lf == null && cands.isNotEmpty() && m.year != null -> append("Not counted: the years are more than a year apart.\n")
                lf == null -> append("Not counted.\n")
                lf.film.id in hidden.value -> append("Hidden by you.\n")
                !lf.sure -> append("Counted, but unsure (no year to check). It's waiting in Check unsure matches.\n")
                else -> append("Counted as " + listOfNotNull(if (lf.film.xmas) "Christmas" else null, if (lf.film.romance) "Romance" else null).joinToString(" and ") + ".\n")
            }
        }
    }

    fun dbAgeText(): String = if (builtAt == 0L) "never" else
        java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(builtAt))
}
