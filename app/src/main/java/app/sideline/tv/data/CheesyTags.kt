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
 * "Find a Movie": the groups of choices (studio, mood, storyline, history, setting, era, length, quality, actors)
 * and which of your watchable films belong to each.
 *
 * A film gets a tag from any of: its TMDB keywords, words in its description or title, its studio, genres, year,
 * running time and rating. Studio, running time, cast and keywords come from one TMDB request per film you can
 * watch, fetched once in the background and kept on the stick (cheesy/details.tsv).
 */
object CheesyTags {
    enum class Group(val label: String, val upFront: Boolean) {
        STUDIO("Studio", true), MOOD("Mood", true), STORY("Storyline", true), HISTORY("Your history", true),
        SETTING("Setting", false), ERA("Era", false), LENGTH("Length", false), QUALITY("Quality", false), ACTOR("Actors", false),
    }

    /** Studio, running time, top cast and TMDB keywords of one film. */
    data class Extra(val runtime: Int?, val studios: Set<String>, val cast: List<Triple<String, String, String?>>, val keywords: Set<String>)

    data class Tag(val id: String, val label: String, val group: Group, val only: Cheesy.Kind? = null, val test: (Cheesy.Film, Extra?, String) -> Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Smooth.bg + CrashLog.handler)
    private lateinit var file: File
    private val extras = java.util.concurrent.ConcurrentHashMap<String, Extra>()
    private val _progress = MutableStateFlow<String?>(null)
    /** "Getting cast & studios… 120 of 1,500" while the details are being fetched. */
    val progress: StateFlow<String?> = _progress
    private val _version = MutableStateFlow(0)
    /** Bumps whenever the tag index is rebuilt. */
    val version: StateFlow<Int> = _version

    fun extra(id: String): Extra? = extras[id]

    private lateinit var sp: android.content.SharedPreferences
    /** Saved "Find a Movie" choices per section: name to tag ids (actors as "ac-<person id>"). */
    val saved = MutableStateFlow<Map<Cheesy.Kind, List<Pair<String, Set<String>>>>>(emptyMap())
    private fun loadSaved() {
        saved.value = Cheesy.Kind.entries.associateWith { k ->
            (sp.getString("cheesySaved" + k.name, "") ?: "").split('\n').filter { it.contains('=') }.map { l ->
                l.substringBefore('=') to l.substringAfter('=').split(',').filter { it.isNotBlank() }.toSet()
            }
        }
    }
    private fun storeSaved(k: Cheesy.Kind, l: List<Pair<String, Set<String>>>) {
        saved.value = saved.value + (k to l)
        sp.edit().putString("cheesySaved" + k.name, l.joinToString("\n") { (n, ids) -> n.replace("=", " ").replace("\n", " ") + "=" + ids.joinToString(",") }).apply()
    }
    fun saveSearch(k: Cheesy.Kind, name: String, ids: Set<String>) = storeSaved(k, (saved.value[k].orEmpty().filter { it.first != name } + (name to ids)).takeLast(12))
    fun forget(k: Cheesy.Kind, name: String) = storeSaved(k, saved.value[k].orEmpty().filter { it.first != name })

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("sideline", Context.MODE_PRIVATE)
        loadSaved()
        file = ctx.filesDir.resolve("cheesy").apply { mkdirs() }.resolve("details.tsv")
        scope.launch { load() }
    }

    fun start() {
        scope.launch {
            combine(Cheesy.version, Trakt.watchedMovies, Trakt.ratings) { _, _, _ -> Unit }.collect {
                delay(1_500)
                rebuildIndex()
                if (!fetching) scope.launch { fetchMissing() }
            }
        }
    }

    // ---------------- Details on disk ----------------

    private fun load() {
        try {
            if (!file.exists()) return
            file.bufferedReader().useLines { lines ->
                lines.forEach { l ->
                    val c = l.split('\t')
                    if (c.size < 5) return@forEach
                    extras[c[0]] = Extra(c[1].trim().toIntOrNull()?.takeIf { it > 0 }, c[2].split('|').filter { it.isNotBlank() }.toSet(),
                        c[3].split(';').mapNotNull { p -> p.split('~').takeIf { it.size >= 2 }?.let { Triple(it[0], it[1], it.getOrNull(2)?.ifBlank { null }) } },
                        c[4].split('|').filter { it.isNotBlank() }.toSet())
                }
            }
        } catch (e: Exception) { CrashLog.skipped(e, "reading movie details") }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('|', '/').replace(';', ',').replace('~', '-')

    @Synchronized private fun save() {
        try {
            val tmp = File(file.path + ".part")
            tmp.bufferedWriter().use { w ->
                for ((id, e) in extras) {
                    w.write(listOf(id, e.runtime?.toString() ?: "", e.studios.joinToString("|") { clean(it) },
                        e.cast.joinToString(";") { (pid, n, ph) -> "${clean(pid)}~${clean(n)}~${ph ?: ""}" },
                        e.keywords.joinToString("|") { clean(it) }).joinToString("\t"))
                    w.write("\n")
                }
            }
            tmp.renameTo(file)
        } catch (e: Exception) { CrashLog.skipped(e, "saving movie details") }
    }

    @Volatile private var fetching = false

    /** One TMDB request per watchable film not fetched yet (studio, running time, cast, keywords). */
    private suspend fun fetchMissing() {
        if (fetching || !Tmdb.configured) return
        val ids = (Cheesy.library.value.map { it.film.id } + Cheesy.airings.value.map { it.film.id }).distinct()
            .filter { !extras.containsKey(it) && it.all { c -> c.isDigit() } }
        if (ids.isEmpty()) return
        fetching = true
        try {
            val gate = Semaphore(5)
            var done = 0
            coroutineScope {
                ids.chunked(60).forEachIndexed { ci, chunk ->
                    chunk.map { id ->
                        async {
                            gate.withPermit {
                                val o = try { Tmdb.get("movie/$id", mapOf("append_to_response" to "credits,keywords")) } catch (_: Exception) {
                                    delay(1500); try { Tmdb.get("movie/$id", mapOf("append_to_response" to "credits,keywords")) } catch (_: Exception) { null }
                                } ?: return@withPermit
                                val studios = o["production_companies"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty()
                                    .mapNotNull { studioOf(it) }.toSet() +
                                    o["networks"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty().mapNotNull { studioOf(it) }
                                val cast = o["credits"].obj()?.get("cast").arr()?.mapNotNull { it.obj() }?.take(8)?.mapNotNull { p ->
                                    val pid = p.s("id") ?: return@mapNotNull null
                                    Triple(pid, p.s("name") ?: return@mapNotNull null, TmdbApi.img(p.s("profile_path"), "w185"))
                                }.orEmpty()
                                val kw = o["keywords"].obj()?.get("keywords").arr()?.mapNotNull { it.obj()?.s("name")?.lowercase() }.orEmpty().toSet()
                                extras[id] = Extra(o.s("runtime")?.toIntOrNull()?.takeIf { it > 0 }, studios, cast, kw)
                                done++
                                _progress.value = "Getting cast & studios… $done of ${ids.size}"
                            }
                        }
                    }.awaitAll()
                    // Re-sort every 300 films (sorting reads every description, so not after each one).
                    if (ci % 10 == 9) { save(); rebuildIndex() }
                }
            }
        } finally {
            fetching = false
            _progress.value = null
            save()
            rebuildIndex()
        }
    }

    /** Our short studio names; null for studios we don't group by. */
    fun studioOf(name: String): String? = when {
        name.contains("Crown Media", true) || name.contains("Hallmark", true) -> "Hallmark"
        name.contains("Lifetime", true) || name.contains("A+E", true) || name.equals("LMN", true) -> "Lifetime"
        name.contains("Great American", true) || name.contains("GAC Family", true) || name.contains("GAF", false) -> "Great American Family"
        name.contains("Netflix", true) -> "Netflix"
        name.contains("UP Entertainment", true) || name.contains("UPtv", true) || name.equals("UP", false) -> "UPtv"
        name.contains("Disney", true) -> "Disney"
        name.contains("Amazon", true) || name.contains("Prime Video", true) -> "Prime Video"
        name.contains("ION", false) -> "ION"
        else -> null
    }

    // ---------------- The choices ----------------

    private fun rx(vararg words: String) = Regex("\\b(" + words.joinToString("|") + ")\\b", RegexOption.IGNORE_CASE)
    private fun kw(e: Extra?, vararg names: String) = e != null && names.any { it in e.keywords }

    private val currentYear get() = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

    val tags: List<Tag> by lazy {
        fun t(id: String, label: String, g: Group, only: Cheesy.Kind? = null, test: (Cheesy.Film, Extra?, String) -> Boolean) = Tag(id, label, g, only, test)
        fun studio(name: String) = t("st-$name", name, Group.STUDIO) { _, e, _ -> e != null && name in e.studios }
        val small = rx("small town", "small-town", "hometown", "home town", "village", "quaint", "tight-knit")
        val royal = rx("prince", "princess", "royal", "royals", "royalty", "king", "queen", "kingdom", "duke", "duchess", "castle", "palace", "crown")
        val wedding = rx("wedding", "weddings", "bride", "bridesmaid", "groom", "engaged", "engagement", "fianc[eé]e?", "marry", "proposal")
        val pets = rx("dog", "dogs", "puppy", "puppies", "corgi", "cat", "cats", "kitten", "pet", "pets", "dogwalker", "dog walker", "animal shelter", "horse")
        val baking = rx("bak(e|er|ers|ery|ing)", "cook(s|ing|ie|ies|book)?", "chef", "gingerbread", "recipe", "cookie", "candy", "chocolate", "cupcakes?", "restaurant", "caf[eé]", "fudge", "pastry")
        val snowed = rx("snowed in", "snowstorm", "snow storm", "blizzard", "stranded", "storm", "snowbound")
        val inn = rx("inn", "bed and breakfast", "b&b", "lodge", "hotel", "resort")
        val farm = rx("farm", "farms", "ranch", "ranches", "cowboy", "rodeo", "barn", "tree farm", "orchard", "vineyard", "horse")
        val single = rx("single (mom|mother|dad|father|parent)", "widow", "widowed", "widower", "late wife", "late husband", "his daughter", "her son", "his son", "her daughter")
        val santa = rx("santa", "santa's", "north pole", "elf", "elves", "reindeer", "claus", "sleigh")
        val magic = rx("magic", "magical", "wish", "wishes", "angel", "spell", "enchanted", "time travel", "fairy", "miracle", "ghost", "ghosts", "mystical")
        val second = rx("second chance", "high school sweetheart", "first love", "ex-boyfriend", "ex-girlfriend", "ex-fianc[eé]e?", "former flame", "old flame",
            "rekindle", "reunite", "reunites", "childhood friend", "college sweetheart", "former love")
        val fake = rx("pretend", "pretends", "pretending", "fake", "faking", "pose as", "posing as", "fake (boyfriend|girlfriend|relationship|engagement|dating)", "fake date")
        val home = rx("returns? home", "returns? to (her|his) hometown", "hometown", "home for (the holidays|christmas)", "back home", "comes home", "goes home", "heads home", "family home")
        val save = rx("save (the|her|his|their)", "saving (the|her|his|their)", "from closing", "being sold", "developer", "foreclos(e|ure)", "struggling (business|inn|bakery|shop|store|farm)", "family business", "keep (the|her|his) (doors|business)")
        val contest = rx("contest", "competition", "competing", "compete", "bake-off", "bake off", "pageant", "decorating", "cook-off", "festival", "challenge", "prize")
        val work = rx("boss", "co-worker", "coworker", "colleague", "office", "ceo", "executive", "assistant", "promotion", "corporate", "workplace")
        val enemies = rx("rival", "rivals", "clash", "clashes", "at odds", "butt heads", "nemesis", "competitor", "enemy", "feud", "spar")
        val swap = rx("time loop", "relive", "relives", "same day", "body swap", "switch(es|ed)? (bodies|places|lives)", "wakes up (in|as)", "alternate (life|reality)", "what (her|his) life would", "swap", "swaps")
        val secret = rx("secret", "undercover", "incognito", "disguise", "disguised", "true identity", "hiding (her|his) identity", "pretends to be", "mistaken identity")
        val match = rx("matchmak(er|ing)", "set (her|him|them) up", "dating app", "blind date", "set up", "cupid")
        val city = rx("new york", "manhattan", "chicago", "big city", "city girl", "city boy", "los angeles", "boston", "downtown", "big-city", "metropolis")
        val mountain = rx("ski", "skiing", "mountain", "mountains", "lodge", "cabin", "chalet", "alps", "colorado", "vermont", "aspen", "alaska", "slopes")
        val europe = rx("castle", "europe", "european", "paris", "london", "ireland", "irish", "scotland", "scottish", "italy", "italian", "germany", "german", "england", "english countryside", "austria", "vienna", "prague", "kingdom")
        val beach = rx("beach", "tropical", "hawaii", "island", "florida", "caribbean", "cruise", "seaside", "coastal")
        val valentine = rx("valentine", "valentine's", "valentines")
        val northPole = rx("north pole")
        val heart = rx("grief", "grieving", "loss", "lost (her|his)", "late (wife|husband|mother|father|mom|dad)", "terminal", "passed away", "hospital", "healing", "illness", "cancer", "orphan", "foster")
        val all = buildList {
            // Studio
            listOf("Hallmark", "Lifetime", "Great American Family", "Netflix", "UPtv", "Disney", "Prime Video", "ION").forEach { add(studio(it)) }
            add(t("st-hollywood", "Hollywood films", Group.STUDIO) { f, e, _ -> Cheesy.G_TVMOVIE !in f.genres && (e == null || e.studios.isEmpty()) && f.popularity >= 8 })
            // Mood
            add(t("md-cozy", "Cozy & sweet", Group.MOOD) { f, _, _ -> Cheesy.G_ROMANCE in f.genres && (Cheesy.G_TVMOVIE in f.genres || Cheesy.G_FAMILY in f.genres) })
            add(t("md-funny", "Laugh out loud", Group.MOOD) { f, _, _ -> Cheesy.G_COMEDY in f.genres && Cheesy.G_TVMOVIE !in f.genres })
            add(t("md-heart", "Heartwarming (a little teary)", Group.MOOD) { f, _, s -> Cheesy.G_DRAMA in f.genres || heart.containsMatchIn(s) })
            add(t("md-family", "Family movie night", Group.MOOD) { f, _, _ -> Cheesy.G_FAMILY in f.genres || Cheesy.G_ANIMATION in f.genres })
            add(t("md-classic", "Nostalgic classics", Group.MOOD) { f, _, _ -> (f.year ?: 3000) < 1990 })
            add(t("md-magic", "Magical", Group.MOOD) { f, e, s -> 14 in f.genres || f.has('M') || magic.containsMatchIn(s) || kw(e, "magic", "christmas magic", "wish", "angel", "time travel") })
            // Storyline
            add(t("sl-second", "Second chances", Group.STORY) { f, e, s -> f.has('X') || second.containsMatchIn(s) || kw(e, "second chance", "high school sweetheart", "first love", "reunion") })
            add(t("sl-fake", "Fake dating", Group.STORY) { _, e, s -> fake.containsMatchIn(s) || kw(e, "fake relationship", "fake dating", "pretend relationship") })
            add(t("sl-royal", "Royal romance", Group.STORY) { f, e, s -> f.has('R') || royal.containsMatchIn(s) || kw(e, "royalty", "prince", "princess", "royal family") })
            add(t("sl-home", "Coming home for the holidays", Group.STORY) { _, e, s -> home.containsMatchIn(s) || kw(e, "returning home", "return to hometown", "hometown") })
            add(t("sl-save", "Saving the family business", Group.STORY) { _, e, s -> save.containsMatchIn(s) || kw(e, "family business", "small business") })
            add(t("sl-contest", "Christmas contests", Group.STORY) { _, e, s -> contest.containsMatchIn(s) || kw(e, "competition", "contest", "baking contest") })
            add(t("sl-work", "Boss & workplace", Group.STORY) { _, e, s -> work.containsMatchIn(s) || kw(e, "workplace romance", "boss", "office romance") })
            add(t("sl-enemies", "Enemies to lovers", Group.STORY) { _, e, s -> enemies.containsMatchIn(s) || kw(e, "enemies to lovers", "rivalry") })
            add(t("sl-single", "Single parent", Group.STORY) { f, e, s -> f.has('P') || single.containsMatchIn(s) || kw(e, "single mother", "single father", "widower") })
            add(t("sl-swap", "Body swap & time loop", Group.STORY) { _, e, s -> swap.containsMatchIn(s) || kw(e, "time loop", "body swap", "alternate reality") })
            add(t("sl-secret", "Secret identity", Group.STORY) { _, e, s -> secret.containsMatchIn(s) || kw(e, "secret identity", "mistaken identity", "undercover") })
            add(t("sl-wedding", "Weddings", Group.STORY) { f, e, s -> f.has('W') || wedding.containsMatchIn(s) || kw(e, "wedding", "bride", "wedding planner") })
            add(t("sl-match", "Matchmaking", Group.STORY) { f, e, s -> f.has('H') || match.containsMatchIn(s) || kw(e, "matchmaker", "dating app", "blind date") })
            add(t("sl-pets", "Dogs & pets", Group.STORY) { f, e, s -> f.has('D') || pets.containsMatchIn(s) || kw(e, "dog", "puppy", "cat", "pet") })
            add(t("sl-baking", "Baking & cooking", Group.STORY) { f, e, s -> f.has('B') || baking.containsMatchIn(s) || kw(e, "baking", "cooking", "chef", "bakery") })
            add(t("sl-santa", "Santa & the North Pole", Group.STORY, Cheesy.Kind.CHRISTMAS) { f, e, s -> f.has('K') || santa.containsMatchIn(s) || kw(e, "santa claus", "north pole", "elf") })
            add(t("sl-snowed", "Snowed in", Group.STORY) { f, e, s -> f.has('N') || snowed.containsMatchIn(s) || kw(e, "snowed in", "snowstorm", "blizzard") })
            add(t("sl-valentine", "Valentine's Day", Group.STORY, Cheesy.Kind.ROMANCE) { f, e, s -> f.has('V') || valentine.containsMatchIn(s) || kw(e, "valentine's day") })
            // Your history
            add(t("hs-new", "Not seen yet", Group.HISTORY) { f, _, _ -> f.id !in Trakt.watchedMovies.value })
            add(t("hs-loved", "Loved it (4–5)", Group.HISTORY) { f, _, _ -> CheesyWatch.rating(f.id) >= 4 })
            add(t("hs-while", "Haven't seen in a while", Group.HISTORY) { f, _, _ ->
                Trakt.movieTimes[f.id]?.let { System.currentTimeMillis() - it > 300L * 24 * 3600_000 } ?: false })
            add(t("hs-seen", "Seen it", Group.HISTORY) { f, _, _ -> f.id in Trakt.watchedMovies.value })
            // Setting
            add(t("se-small", "Small town", Group.SETTING) { f, e, s -> f.has('S') || small.containsMatchIn(s) || kw(e, "small town", "small town life", "hometown") })
            add(t("se-city", "Big city", Group.SETTING) { _, e, s -> city.containsMatchIn(s) || kw(e, "new york city", "manhattan, new york city", "big city", "chicago, illinois") })
            add(t("se-mountain", "Snowy mountains & ski lodges", Group.SETTING) { _, e, s -> mountain.containsMatchIn(s) || kw(e, "ski resort", "mountain", "cabin", "ski lodge") })
            add(t("se-europe", "Castles & Europe", Group.SETTING) { f, e, s -> f.has('R') || europe.containsMatchIn(s) || kw(e, "castle", "europe", "london, england", "paris, france") })
            add(t("se-farm", "Farms & ranches", Group.SETTING) { f, e, s -> f.has('C') || farm.containsMatchIn(s) || kw(e, "ranch", "farm", "cowboy", "christmas tree farm") })
            add(t("se-inn", "Inns & B&Bs", Group.SETTING) { f, e, s -> f.has('I') || inn.containsMatchIn(s) || kw(e, "inn", "bed and breakfast", "hotel") })
            add(t("se-beach", "Beach Christmas", Group.SETTING) { _, e, s -> beach.containsMatchIn(s) || kw(e, "beach", "hawaii", "island", "tropical") })
            add(t("se-northpole", "North Pole", Group.SETTING, Cheesy.Kind.CHRISTMAS) { _, e, s -> northPole.containsMatchIn(s) || kw(e, "north pole") })
            // Era
            add(t("er-gold", "Golden oldies (before 1970)", Group.ERA) { f, _, _ -> (f.year ?: 3000) < 1970 })
            add(t("er-7090", "'70s – '90s", Group.ERA) { f, _, _ -> (f.year ?: 0) in 1970..1999 })
            add(t("er-2000", "2000s", Group.ERA) { f, _, _ -> (f.year ?: 0) in 2000..2009 })
            add(t("er-2010", "2010s", Group.ERA) { f, _, _ -> (f.year ?: 0) in 2010..2019 })
            add(t("er-2020", "2020s", Group.ERA) { f, _, _ -> (f.year ?: 0) >= 2020 })
            add(t("er-new", "Brand new this year", Group.ERA) { f, _, _ -> (f.year ?: 0) >= currentYear })
            // Length (running time from TMDB; unknown counts as "about 90 minutes" for TV movies)
            // Running time in minutes, or -1 when nobody knows yet (TV movies are almost always about 85).
            fun mins(f: Cheesy.Film, e: Extra?): Int {
                val r: Int? = e?.runtime
                if (r != null && r > 0) return r
                return if (Cheesy.G_TVMOVIE in f.genres) 85 else -1
            }
            add(t("ln-short", "Under 90 minutes", Group.LENGTH) { f, e, _ -> mins(f, e).let { it in 1..89 } })
            add(t("ln-mid", "90 minutes – 2 hours", Group.LENGTH) { f, e, _ -> mins(f, e) in 90..120 })
            add(t("ln-long", "Over 2 hours", Group.LENGTH) { f, e, _ -> mins(f, e) > 120 })
            // Quality
            add(t("ql-crowd", "Crowd favourites", Group.QUALITY) { f, _, _ -> f.popularity >= 15 && (f.score ?: 0.0) >= 6.5 })
            add(t("ql-gems", "Hidden gems", Group.QUALITY) { f, _, _ -> (f.score ?: 0.0) >= 7.0 && f.popularity < 6 })
            add(t("ql-top", "Highest rated", Group.QUALITY) { f, _, _ -> (f.score ?: 0.0) >= 7.2 })
        }
        all
    }

    // ---------------- The index ----------------

    data class Index(
        val films: List<Cheesy.Film>,
        val members: Map<String, Set<String>>,
        /** Most frequent actors in this section's films: (person id, name, photo) to how many films. */
        val actors: List<Pair<Triple<String, String, String?>, Int>>,
        val actorFilms: Map<String, Set<String>>,
    )

    private val _index = MutableStateFlow<Map<Cheesy.Kind, Index>>(emptyMap())
    val index: StateFlow<Map<Cheesy.Kind, Index>> = _index

    /** The films of a tag (for the home rows), or null before the index is ready. */
    fun members(k: Cheesy.Kind, tagId: String): Set<String>? = _index.value[k]?.members?.get(tagId)

    private val _status = MutableStateFlow("Not sorted yet")
    /** "Sorted 1,512 Christmas and 2,034 Romance movies at 5:50 AM", or what went wrong. */
    val status: StateFlow<String> = _status

    /** Sorts again now (Find a Movie calls this when it opens with nothing in it). */
    fun refreshNow() { scope.launch { rebuildIndex(force = true) } }

    private val loggedBroken = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var indexKey = ""

    @Synchronized private fun rebuildIndex(force: Boolean = false) {
        try {
            // Nothing that matters changed (same films, same details, same history): keep what we have.
            val key = listOf(Cheesy.library.value.size, Cheesy.library.value.sumOf { it.film.id.hashCode().toLong() },
                Cheesy.airings.value.map { it.film.id }.toSet().hashCode(), extras.size,
                Trakt.watchedMovies.value.size, Trakt.ratings.value.hashCode()).joinToString(":")
            if (!force && key == indexKey && _index.value.isNotEmpty()) return
            indexKey = key
            val pool = (Cheesy.library.value.map { it.film } + Cheesy.airings.value.map { it.film }).distinctBy { it.id }
            val out = HashMap<Cheesy.Kind, Index>()
            val allTags = try { tags } catch (e: Throwable) {
                CrashLog.skipped(e as? Exception ?: RuntimeException(e), "setting up Find a Movie's choices")
                _status.value = "Couldn't set up the choices: ${e.message}"; emptyList()
            }
            val broken = HashSet<String>()
            for (k in Cheesy.Kind.entries) {
                val films = pool.filter { it.isKind(k) }
                val members = HashMap<String, MutableSet<String>>()
                for (f in films) {
                    val e = extras[f.id]
                    val text = (f.title + " . " + f.overview).lowercase()
                    for (t in allTags) {
                        if (t.id in broken || (t.only != null && t.only != k)) continue
                        val yes = try { t.test(f, e, text) } catch (x: Throwable) {
                            broken += t.id
                            if (loggedBroken.add(t.id)) CrashLog.skipped(x as? Exception ?: RuntimeException(x), "Find a Movie choice ${t.label}"); false
                        }
                        if (yes) members.getOrPut(t.id) { HashSet() } += f.id
                    }
                }
                val counts = HashMap<String, Int>(); val who = HashMap<String, Triple<String, String, String?>>()
                val actorFilms = HashMap<String, MutableSet<String>>()
                for (f in films) extras[f.id]?.cast?.take(6)?.forEach { p ->
                    counts[p.first] = (counts[p.first] ?: 0) + 1; who[p.first] = p; actorFilms.getOrPut(p.first) { HashSet() } += f.id
                }
                val actors = counts.entries.filter { it.value >= 3 }.sortedByDescending { it.value }.take(40).map { who[it.key]!! to it.value }
                out[k] = Index(films, members, actors, actorFilms)
            }
            _index.value = out
            _version.value++
            if (allTags.isNotEmpty()) _status.value = "Sorted ${out[Cheesy.Kind.CHRISTMAS]?.films?.size ?: 0} Christmas and ${out[Cheesy.Kind.ROMANCE]?.films?.size ?: 0} Romance movies at " +
                java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date()) +
                (if (broken.isNotEmpty()) " · ${broken.size} choice(s) skipped (see Problem log)" else "")
        } catch (e: Throwable) {
            CrashLog.skipped(e as? Exception ?: RuntimeException(e), "sorting movies into groups")
            _status.value = "Couldn't sort the movies: ${e.javaClass.simpleName} ${e.message ?: ""}"
        }
    }
}
