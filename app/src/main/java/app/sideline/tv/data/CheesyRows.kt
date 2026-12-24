package app.sideline.tv.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * The Christmas and Romance home rows, built in the background and kept ready, so switching
 * between the two sections just draws what's already there. Rebuilt only when the library,
 * the groups, or what you've watched and rated actually change.
 */
object CheesyRows {
    /** Longest a home row gets; the full lists are in Find a Movie. */
    const val ROW_MAX = 40

    data class Row(val title: String, val note: String?, val films: List<Cheesy.Film>)
    data class Home(
        val count: Int,
        val rows: List<Row>,
        val again: List<Cheesy.Film>,
        val notSeen: List<Cheesy.Film>,
    )

    private val scope = CoroutineScope(SupervisorJob() + Smooth.bg + CrashLog.handler)
    private val _homes = MutableStateFlow<Map<Cheesy.Kind, Home>>(emptyMap())
    val homes: StateFlow<Map<Cheesy.Kind, Home>> = _homes

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            combine(Cheesy.version, CheesyTags.version, Trakt.watchedMovies, CheesyWatch.mine) { _, _, _, _ -> Unit }
                .debounce(700)
                .collect { build() }
        }
    }

    private fun build() {
        try {
            val lib = Cheesy.library.value
            val watched = Trakt.watchedMovies.value
            val mine = CheesyWatch.mine.value
            val cal = java.util.Calendar.getInstance()
            val year = cal.get(java.util.Calendar.YEAR)
            val month = cal.get(java.util.Calendar.MONTH)
            val out = HashMap<Cheesy.Kind, Home>()
            for (k in Cheesy.Kind.entries) {
                val films = lib.asSequence().map { it.film }.filter { it.isKind(k) }.distinctBy { it.id }.toList()
                    .sortedByDescending { it.popularity }   // most popular first, so every row below is already in order
                fun top(l: List<Cheesy.Film>) = l.take(ROW_MAX)
                fun tagged(tag: String, fallback: (Cheesy.Film) -> Boolean): List<Cheesy.Film> {
                    val m = CheesyTags.members(k, tag)
                    return films.filter { if (m != null) it.id in m else fallback(it) }
                }
                fun newest() = films.filter { (it.year ?: 0) >= year - 1 }.sortedWith(compareByDescending<Cheesy.Film> { it.year }.thenByDescending { it.popularity })
                val rows = if (k == Cheesy.Kind.CHRISTMAS) listOf(
                    Row("Made-for-TV Christmas", "Hallmark, Lifetime & more", top(films.filter { Cheesy.G_TVMOVIE in it.genres })),
                    Row("Christmas Romance", null, top(films.filter { Cheesy.G_ROMANCE in it.genres })),
                    Row("Small-Town Christmas", null, top(tagged("se-small") { it.has('S') })),
                    Row("Royal Christmas", "princes, princesses & castles", top(tagged("sl-royal") { it.has('R') })),
                    Row("Christmas Weddings", null, top(tagged("sl-wedding") { it.has('W') })),
                    Row("Funny Christmas", null, top(films.filter { Cheesy.G_COMEDY in it.genres })),
                    Row("Family & Animated", null, top(films.filter { Cheesy.G_FAMILY in it.genres || Cheesy.G_ANIMATION in it.genres })),
                    Row("Classic Christmas", "before 1990", top(films.filter { (it.year ?: 3000) < 1990 })),
                    Row("New This Year", null, top(newest())),
                    Row("Most Popular", "all ${films.size} are in Find a Movie", top(films)),
                ) else listOf(
                    Row("Christmas Romances", "it's the season", if (month == 10 || month == 11) top(films.filter { it.xmas }) else emptyList()),
                    Row("Valentine's Day", "it's the season", if (month == 1) top(tagged("sl-valentine") { it.has('V') }) else emptyList()),
                    Row("Made-for-TV Romance", "Hallmark, Lifetime, Great American Family & more", top(films.filter { Cheesy.G_TVMOVIE in it.genres })),
                    Row("Small-Town Romance", null, top(tagged("se-small") { it.has('S') })),
                    Row("Royal Romance", "princes, princesses & castles", top(tagged("sl-royal") { it.has('R') })),
                    Row("Wedding Movies", null, top(tagged("sl-wedding") { it.has('W') })),
                    Row("Rom-Coms", null, top(films.filter { Cheesy.G_COMEDY in it.genres })),
                    Row("Family-Friendly Romance", null, top(films.filter { Cheesy.G_FAMILY in it.genres })),
                    Row("Classic Rom-Coms", "before 2000", top(films.filter { (it.year ?: 3000) < 2000 && Cheesy.G_COMEDY in it.genres })),
                    Row("Valentine's Day Movies", null, if (month != 1) top(tagged("sl-valentine") { it.has('V') }) else emptyList()),
                    Row("New This Year", null, top(newest())),
                    Row("Most Popular", "all ${films.size} are in Find a Movie", top(films)),
                )
                val again = mine[k].orEmpty().filter { it.ornaments >= 5 && Cheesy.watchable(it.film.id) }.map { it.film }.distinctBy { it.id }.take(ROW_MAX)
                val notSeen = films.asSequence().filter { it.id !in watched }.take(ROW_MAX).toList()
                out[k] = Home(films.size, rows.filter { it.films.isNotEmpty() }, again, notSeen)
            }
            _homes.value = out
        } catch (e: Exception) { CrashLog.skipped(e, "getting the home rows ready") }
    }
}
