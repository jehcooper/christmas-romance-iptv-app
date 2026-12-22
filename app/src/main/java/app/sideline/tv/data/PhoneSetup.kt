package app.sideline.tv.data

import app.sideline.tv.SidelineApp
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Data behind the phone setup page: [state] sends every setting to the phone, [save] applies one section
 * the phone sends back. Served by the same small home-network web server as Backup & restore.
 */
object PhoneSetup {
    fun state(): String {
        val prefs = SidelineApp.prefs
        val repo = SidelineApp.repo
        val catName = HashMap<String, String>()
        repo.liveCategories.value.forEach { catName["${it.accountId}:${it.id}"] = it.name }
        val names = prefs.channelNames.value
        val hidden = prefs.hiddenChannels.value
        val favs = prefs.favChannels.value

        return buildJsonObject {
            put("accounts", Net.json.encodeToJsonElement(ListSerializer(Account.serializer()), prefs.accounts.value))
            putJsonObject("keys") {
                put("tmdb", prefs.tmdbKey.value)
                put("traktId", prefs.traktClientId.value); put("traktSecret", prefs.traktSecret.value)
            }
            putJsonObject("guide") { put("source", prefs.guideSource.value); put("url", prefs.guideUrl.value) }
            putJsonObject("display") {
                put("panelTransparency", prefs.panelTransparency.value)
                put("popupTransparency", prefs.popupTransparency.value)
                put("theme", prefs.theme.value)
                put("font", prefs.font.value)
                putJsonArray("fonts") { app.sideline.tv.ui.Fonts.all.forEach { f -> addJsonObject { put("id", f.id); put("name", f.name) } } }
                putJsonArray("themes") { app.sideline.tv.ui.Themes.all.forEach { t -> addJsonObject { put("id", t.id); put("name", t.name) } } }
            }
            putJsonObject("categories") {
                fun cats(kind: String, list: List<Category>) = putJsonArray(kind) {
                    list.forEach { c -> addJsonObject { put("k", "$kind:${c.accountId}:${c.id}"); put("n", c.name) } }
                }
                cats("live", repo.liveCategories.value); cats("vod", repo.vodCategories.value); cats("series", repo.seriesCategories.value)
                putJsonArray("hidden") { prefs.hiddenCats.value.forEach { add(JsonPrimitive(it)) } }
            }
            putJsonObject("channels") {
                putJsonArray("list") {
                    repo.rawChannels.forEach { c ->
                        addJsonObject {
                            put("k", c.key); put("o", c.name)
                            names[c.key]?.let { put("n", it) }
                            put("c", catName["${c.accountId}:${c.categoryId}"] ?: "")
                            if (c.key in hidden) put("h", true)
                            if (c.key in favs) put("f", true)
                        }
                    }
                }
                putJsonArray("favOrder") { prefs.orderedFavs().forEach { add(JsonPrimitive(it)) } }
            }
        }.toString()
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

    /** Applies one section. Returns a short message for the phone. */
    fun save(body: String): String {
        val root = Net.json.parseToJsonElement(body).jsonObject
        val section = root.str("section")
        val d = root["data"]?.jsonObject ?: throw IllegalArgumentException("Nothing to save")
        val prefs = SidelineApp.prefs
        when (section) {
            "accounts" -> {
                val list = Net.json.decodeFromJsonElement(ListSerializer(Account.serializer()), d["list"] ?: JsonArray(emptyList()))
                    .map { a -> a.copy(id = a.id.ifBlank { "acc" + System.currentTimeMillis() + (0..999).random() }, server = a.server.trim().trimEnd('/'),
                        username = a.username.trim(), name = a.name.trim().ifBlank { "IPTV" }) }
                prefs.setAccounts(list)
                SidelineApp.repo.refresh()
                return "Accounts saved. The TV is reloading your channels and movies."
            }
            "keys" -> {
                prefs.setTmdbKey(d.str("tmdb"))
                prefs.setTraktApp(d.str("traktId"), d.str("traktSecret"))
            }
            "guide" -> {
                prefs.setGuideSource(d.str("source").ifBlank { "full" }); prefs.setGuideUrl(d.str("url"))
                FullGuide.load(force = true)
            }
            "display" -> {
                prefs.setPanelTransparency((d["panelTransparency"] as? JsonPrimitive)?.intOrNull ?: prefs.panelTransparency.value)
                d.str("theme").takeIf { it.isNotBlank() }?.let { prefs.setTheme(it) }
                d.str("font").takeIf { it.isNotBlank() }?.let { prefs.setFont(it) }
                prefs.setPopupTransparency((d["popupTransparency"] as? JsonPrimitive)?.intOrNull ?: prefs.popupTransparency.value)
            }
            "categories" -> prefs.setHiddenCats(d.strings("hidden").toSet())
            "channels" -> {
                val names = (d["names"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()
                prefs.setChannelEdits(names, d.strings("hidden").toSet(), d.strings("favs"))
            }
            else -> throw IllegalArgumentException("Unknown section")
        }
        return "Saved."
    }
}
