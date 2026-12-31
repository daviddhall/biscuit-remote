package io.github.daviddhall.biscuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Buttons and the code each one sends. [brand] is set where it isn't clear from the place it came from. */
class Family(val codes: Map<String, String>, val brand: String?)

/** A brand, or a hotel's own TV system, with every code family known for it, most common first. */
class Maker(val name: String, val families: List<Family>)

/** The codes that come with the app: assets/tv-codes.json and, for soundbars and receivers, audio-codes.json. See tools/build_codes.py. */
class Library(
    val brands: List<Maker>, val hotels: List<Maker>, val common: List<Family>,
    val barBrands: List<Maker>, val barCommon: List<Family>,
) {

    /** Where a TV's codes came from: its brand or hotel system, or null and the common codes. */
    fun origin(tv: Tv): Pair<String?, List<Family>> {
        val maker = (brands + hotels).filter { maker -> maker.families.any { it.codes == tv.codes } }.let { all -> all.find { it.name == tv.brand } ?: all.firstOrNull() }
        return if (maker == null) null to common else maker.name to maker.families
    }

    /** [tv] with each of the code sets it could have, including the one it has now. */
    fun others(tv: Tv): List<Tv> = origin(tv).second.map { tv.copy(codes = it.codes) }.withNow(tv)

    /** The same for its soundbar. */
    fun otherBars(tv: Tv): List<Tv> {
        val bar = tv.bar ?: return emptyList()
        return barOrigin(bar).second.map { tv.copy(bar = bar.copy(codes = it.codes)) }.withNow(tv)
    }

    /** Where a soundbar's codes came from, like [origin]. */
    fun barOrigin(bar: Bar): Pair<String?, List<Family>> {
        val makers = barBrands.filter { maker -> maker.families.any { it.codes == bar.codes } }
        val maker = makers.find { it.name == bar.brand } ?: makers.firstOrNull()
        return if (maker == null) null to barCommon else maker.name to maker.families
    }

    /** Codes from an older version of the app may not be in the library any more. */
    private fun List<Tv>.withNow(tv: Tv) = if (tv in this) this else listOf(tv) + this

    companion object {
        fun load(context: Context): Library {
            fun read(name: String) = JSONObject(context.assets.open(name).bufferedReader().use { it.readText() })
            val tv = read("tv-codes.json")
            val bar = read("audio-codes.json")
            return Library(makers(tv.getJSONArray("brands")), makers(tv.getJSONArray("hotels")), families(tv.getJSONArray("common")),
                makers(bar.getJSONArray("brands")), families(bar.getJSONArray("common")))
        }

        private fun makers(array: JSONArray) =
            array.objects().map { Maker(it.getString("name"), families(it.getJSONArray("families"))) }

        private fun families(array: JSONArray) =
            array.objects().map { Family(it.getJSONObject("codes").toCodes(), it.optString("brand").ifEmpty { null }) }
    }
}

/**
 * A TV the user has set up. It keeps its own copy of the codes, so a newer library can't break a working remote.
 * Not [tested] means it was saved without the puck, so the codes are a guess.
 */
data class Tv(
    val id: Long, val name: String, val brand: String, val codes: Map<String, String>, val tested: Boolean = true, val bar: Bar? = null,
    /** The user is happy with these codes, so the remote no longer offers others. */
    val settled: Boolean = false,
) {
    /** What a key on the remote sends. With a soundbar, volume and mute are its own, and never the TV's by surprise. */
    fun code(key: String): String? = if (bar != null && isBar(key)) bar.codes[key.removePrefix(BAR)] else codes[key]

    /** Whether a key works the soundbar. */
    fun isBar(key: String) = bar != null && (key in SOUND || key.startsWith(BAR))

    companion object {
        /** Goes before a key of the soundbar that the TV has too, such as power. */
        const val BAR = "bar."
        private val SOUND = setOf("volup", "voldown", "mute")
    }
}

/** The soundbar or receiver that makes a TV's sound. */
data class Bar(val brand: String, val codes: Map<String, String>, val tested: Boolean)

/** Everything the app remembers, apart from which puck it uses ([PuckLink] does that). */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("biscuit", Context.MODE_PRIVATE)

    var tvs: List<Tv> = readTvs()
        private set

    /** The TV in use, or null before the first one is set up. */
    val tv get() = tvs.find { it.id == prefs.getLong("tv", 0) } ?: tvs.firstOrNull()

    var look by text("look", Look.ALL.first().id)
    var buzz by flag("buzz", true)
    var sideButtons by flag("sideButtons", true)
    var stayOn by flag("stayOn", true)

    fun use(tv: Tv) = prefs.edit().putLong("tv", tv.id).apply()

    /** Adds the TV, or replaces the one with the same id. */
    fun save(tv: Tv) {
        tvs = if (tvs.any { it.id == tv.id }) tvs.map { if (it.id == tv.id) tv else it } else tvs + tv
        writeTvs()
    }

    fun remove(tv: Tv) {
        tvs = tvs.filter { it.id != tv.id }
        writeTvs()
    }

    private fun readTvs() = JSONArray(prefs.getString("tvs", "[]")).objects().map {
        Tv(it.getLong("id"), it.getString("name"), it.getString("brand"), it.getJSONObject("codes").toCodes(), it.optBoolean("tested", true),
            it.optJSONObject("bar")?.let { bar -> Bar(bar.getString("brand"), bar.getJSONObject("codes").toCodes(), bar.getBoolean("tested")) }, it.optBoolean("settled"))
    }

    private fun writeTvs() {
        val array = JSONArray()
        for (tv in tvs) array.put(JSONObject().put("id", tv.id).put("name", tv.name).put("brand", tv.brand).put("codes", JSONObject(tv.codes)).put("tested", tv.tested).put("settled", tv.settled)
            .put("bar", tv.bar?.let { JSONObject().put("brand", it.brand).put("codes", JSONObject(it.codes)).put("tested", it.tested) }))
        prefs.edit().putString("tvs", array.toString()).apply()
    }

    private fun flag(key: String, default: Boolean) = Setting({ prefs.getBoolean(key, default) }, { prefs.edit().putBoolean(key, it).apply() })
    private fun text(key: String, default: String) = Setting({ prefs.getString(key, default)!! }, { prefs.edit().putString(key, it).apply() })

    private class Setting<T>(private val read: () -> T, private val write: (T) -> Unit) {
        operator fun getValue(owner: Any, property: kotlin.reflect.KProperty<*>) = read()
        operator fun setValue(owner: Any, property: kotlin.reflect.KProperty<*>, value: T) = write(value)
    }
}

private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

private fun JSONObject.toCodes() = keys().asSequence().associateWith(::getString)
