package app.sideline.tv.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Watching, rating and recommending, for one shared list (Kim & Jane share one Trakt account).
 *  - Ratings are 1–5 ornaments (or hearts), saved to Trakt as 2, 4, 6, 8, 10.
 *  - On demand: a film counts as watched when it ends (Trakt's own scrobbling) and the rating pop-up appears.
 *  - Live TV: a film counts once you've watched [Cheesy.watchedPct] % of its real running time on that channel.
 */
object CheesyWatch {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.handler)

    fun ornaments(traktRating: Int?): Int = traktRating?.let { ((it + 1) / 2).coerceIn(1, 5) } ?: 0
    fun traktValue(ornaments: Int): Int = (ornaments * 2).coerceIn(2, 10)

    fun rating(id: String): Int = ornaments(Trakt.ratings.value["movie:$id"])
    fun rate(id: String, ornaments: Int) = Trakt.rate(false, id, traktValue(ornaments))
    fun isWatched(id: String) = id in Trakt.watchedMovies.value

    fun markWatched(id: String) { if (!isWatched(id)) Trakt.markWatched(false, id, watched = true) }

    /** "Remove from my watched movies": the watch and the rating both go. */
    fun remove(id: String) {
        Trakt.markWatched(false, id, watched = false)
        if (Trakt.ratings.value.containsKey("movie:$id")) Trakt.unrate(false, id)
    }

    // ---------------- The rating pop-up ----------------

    data class Ask(val film: Cheesy.Film, val note: String, val live: Boolean)
    private val _ask = MutableStateFlow<Ask?>(null)
    /** Shown by the rating pop-up on the main screen as soon as the player closes. */
    val ask: StateFlow<Ask?> = _ask
    private val askedFor = java.util.Collections.synchronizedSet(HashSet<String>())
    fun dismissAsk() { _ask.value = null }

    private fun askToRate(f: Cheesy.Film, note: String, live: Boolean) {
        if (!askedFor.add(f.id + "@" + System.currentTimeMillis() / (6 * 3600_000))) return
        _ask.value = Ask(f, note, live)
    }

    /** From the player: an on-demand movie got to its last few minutes. */
    fun onMovieFinished(m: Movie) {
        val lf = Cheesy.libFilmForMovie(m) ?: return
        markWatched(lf.film.id)
        askToRate(lf.film, "Finished just now · added to My ${if (lf.film.xmas) "Christmas" else "Romance"} Movies", live = false)
    }

    // ---------------- Live TV ----------------

    private data class Seg(val channel: Channel, val from: Long, var to: Long)
    @Volatile private var open: Seg? = null
    private val segs = java.util.Collections.synchronizedList(ArrayList<Seg>())
    private val counted = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The player started (or switched to) a live channel. */
    fun onTune(c: Channel) { close(); open = Seg(c, now(), now()) }
    /** The player paused, stopped or left live TV. */
    fun onLeave() { close() }

    private fun now() = System.currentTimeMillis() / 1000

    private fun close() {
        val s = open ?: return
        open = null
        s.to = now()
        if (s.to - s.from >= 60) segs += s
        // Keep about a day of viewing.
        synchronized(segs) { segs.removeAll { now() - it.to > 26 * 3600 } }
        scope.launch { check() }
    }

    fun start() {
        scope.launch {
            while (true) {
                delay(2 * 60_000L)
                open?.let { it.to = now() }
                try { check() } catch (e: Exception) { CrashLog.skipped(e, "checking live TV viewing") }
            }
        }
    }

    private suspend fun check() {
        val all = synchronized(segs) { segs.toList() } + listOfNotNull(open?.copy(to = now()))
        for ((key, list) in all.groupBy { it.channel.key }) {
            val c = list.first().channel
            val progs = FullGuide.forChannel(c.epgId) ?: continue
            for (p in progs) {
                val ck = "$key@${p.start}"
                if (ck in counted) continue
                val watched = list.sumOf { s -> (minOf(s.to, p.end) - maxOf(s.from, p.start)).coerceAtLeast(0) }
                if (watched < 30 * 60) continue
                val f = matchProgramme(p) ?: continue
                val runtimeMin = try { TmdbApi.details(f.id, false)?.runtime } catch (_: Exception) { null }
                    ?: (((p.end - p.start) / 60) * 0.75).toInt()
                if (watched >= runtimeMin * 60L * Cheesy.watchedPct.value / 100) {
                    counted += ck
                    markWatched(f.id)
                    askToRate(f, "You watched it on ${c.name} · added to My ${if (f.xmas) "Christmas" else "Romance"} Movies", live = true)
                }
            }
        }
    }

    private fun matchProgramme(p: EpgItem): Cheesy.Film? =
        Cheesy.airings.value.firstOrNull { it.item.start == p.start && Discover.norm(it.item.title) == Discover.norm(p.title) }?.film
            ?: Cheesy.matchTitle(p.title, p.year)

    // ---------------- My Christmas / Romance Movies ----------------

    data class Watched(val film: Cheesy.Film, val at: Long, val ornaments: Int)

    private val _mine = MutableStateFlow<Map<Cheesy.Kind, List<Watched>>>(emptyMap())
    /** Everything you've watched, per section, newest first. */
    val mine: StateFlow<Map<Cheesy.Kind, List<Watched>>> = _mine

    private fun filmFor(id: String): Cheesy.Film? = Cheesy.libFilm(id)?.film ?: Cheesy.film(id)

    fun startLists() {
        scope.launch {
            combine(Trakt.watchedMovies, Trakt.ratings, Cheesy.version) { _, _, _ -> Unit }.collect {
                val times = Trakt.movieTimes
                val out = HashMap<Cheesy.Kind, MutableList<Watched>>()
                for ((id, at) in times) {
                    val f = filmFor(id) ?: continue
                    val w = Watched(f, at, rating(id))
                    for (k in Cheesy.Kind.entries) if (f.isKind(k)) out.getOrPut(k) { ArrayList() } += w
                }
                _mine.value = out.mapValues { (_, l) -> l.sortedByDescending { it.at } }
                buildRecs()
            }
        }
    }

    data class Tally(val year: Int, val count: Int, val hours: Int?, val favourite: Watched?, val rated: Int, val tvMovies: Int, val classics: Int)

    fun tally(k: Cheesy.Kind): Tally {
        val cal = java.util.Calendar.getInstance()
        val year = cal.get(java.util.Calendar.YEAR)
        val list = _mine.value[k].orEmpty().filter { w ->
            cal.timeInMillis = w.at; cal.get(java.util.Calendar.YEAR) == year
        }
        return Tally(year, list.size, null, list.filter { it.ornaments > 0 }.maxWithOrNull(compareBy({ it.ornaments }, { it.at })),
            list.count { it.ornaments > 0 }, list.count { Cheesy.G_TVMOVIE in it.film.genres }, list.count { (it.film.year ?: 3000) < 1990 })
    }

    /** Hours watched this year (looks up running times; call off the main thread). */
    suspend fun hoursThisYear(k: Cheesy.Kind): Int {
        val cal = java.util.Calendar.getInstance()
        val year = cal.get(java.util.Calendar.YEAR)
        val list = _mine.value[k].orEmpty().filter { w -> cal.timeInMillis = w.at; cal.get(java.util.Calendar.YEAR) == year }
        var mins = 0
        for (w in list.take(120)) mins += (try { TmdbApi.details(w.film.id, false)?.runtime } catch (_: Exception) { null }) ?: 95
        return (mins + 30) / 60
    }

    // ---------------- Recommendations ----------------

    data class Recs(val topPicks: List<Cheesy.Film> = emptyList(), val because: List<Pair<Cheesy.Film, List<Cheesy.Film>>> = emptyList())

    private val _recs = MutableStateFlow<Map<Cheesy.Kind, Recs>>(emptyMap())
    val recs: StateFlow<Map<Cheesy.Kind, Recs>> = _recs
    @Volatile private var recsAt = 0L
    @Volatile private var recsKey = ""

    private suspend fun buildRecs() {
        val ratings = Trakt.ratings.value
        val key = "${ratings.hashCode()}:${Cheesy.version.value}:${Trakt.watchedMovies.value.size}"
        if (key == recsKey && System.currentTimeMillis() - recsAt < 30 * 60_000) return
        recsKey = key; recsAt = System.currentTimeMillis()
        val out = HashMap<Cheesy.Kind, Recs>()
        val watched = Trakt.watchedMovies.value
        // Everything you could watch: on demand (one per film) and on TV.
        val pool = (Cheesy.library.value.map { it.film } + Cheesy.airings.value.map { it.film }).distinctBy { it.id }
        for (k in Cheesy.Kind.entries) {
            val candidates = pool.filter { it.isKind(k) && it.id !in watched }
            if (candidates.isEmpty()) continue
            val rated = ratings.mapNotNull { (rk, r) -> rk.removePrefix("movie:").takeIf { rk.startsWith("movie:") }?.let { id -> filmFor(id)?.takeIf { it.isKind(k) }?.let { it to r } } }
            // Genre taste: how each genre scored in your ratings (5 ornaments = +2, 1 = -2).
            val taste = HashMap<Int, Double>()
            for ((f, r) in rated) for (g in f.genres) taste[g] = (taste[g] ?: 0.0) + (r - 6) / 2.0
            val score = HashMap<String, Double>()
            for (f in candidates) score[f.id] = f.genres.sumOf { taste[it] ?: 0.0 } * 0.6 + (f.score ?: 6.0) * 0.4 + kotlin.math.ln(1 + f.popularity) * 0.3
            // TMDB's "people who liked this also liked" for the ones you loved (4–5 ornaments), and against the ones you didn't.
            val because = ArrayList<Pair<Cheesy.Film, List<Cheesy.Film>>>()
            val ids = candidates.associateBy { it.id }
            for ((f, r) in rated.sortedByDescending { (_, r) -> r }.take(10)) {
                val d = try { TmdbApi.details(f.id, false) } catch (_: Exception) { null } ?: continue
                val hits = d.more.mapNotNull { ids[it.tmdbId] }
                for (h in hits) score[h.id] = (score[h.id] ?: 0.0) + (r - 5) * 0.8
                if (r >= 8 && hits.size >= 2 && because.size < 3) because += f to hits.take(20)
            }
            val top = candidates.sortedByDescending { score[it.id] ?: 0.0 }.take(30)
            out[k] = Recs(top, because)
        }
        _recs.value = out
    }
}
