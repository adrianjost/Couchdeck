package dev.adrianjost.lightbar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Where the panel sits on screen: the four corners and the four edge centres.
 * [col] and [row] are 0..2 in a 3x3 grid whose middle cell is unused.
 */
enum class Anchor(val label: String, val col: Int, val row: Int) {
    TOP_LEFT("Top left", 0, 0), TOP("Top", 1, 0), TOP_RIGHT("Top right", 2, 0),
    LEFT("Left", 0, 1), RIGHT("Right", 2, 1),
    BOTTOM_LEFT("Bottom left", 0, 2), BOTTOM("Bottom", 1, 2), BOTTOM_RIGHT("Bottom right", 2, 2),
}

/** Shape of one light tile: a wide row or a compact, roughly square card. */
enum class CardStyle(val label: String) { WIDE("Wide"), SQUARE("Square") }

/** How many tiles sit next to each other before a new row starts; 0 puts all of them in one row. */
val PER_ROW = listOf(1 to "1", 2 to "2", 3 to "3", 0 to "All")

/**
 * Layout of switch and button tiles. 0 mixes them into the light grid; any other value puts them
 * in their own block below the lights, as compact cards with that many per row.
 */
val SWITCH_PER_ROW = listOf(0 to "Like lights", 2 to "2", 3 to "3", 4 to "4")

/** Identifies backup files; files from before the rename say "lightbar". */
private const val BACKUP_APP = "couchdeck"
private const val BACKUP_VERSION = 1

/**
 * Size of a tile in the grid layout, in grid cells. [WIDE] spans the whole grid width ([w] = 0).
 * Like the control centers on phones: small buttons, wider tiles with a value, big squares.
 */
enum class TileSize(val label: String, val w: Int, val h: Int) {
    S("S", 1, 1), M("M", 2, 1), L("L", 2, 2), WIDE("Wide", 0, 1);

    companion object {
        /** Lights start as full-width sliders, everything else as two-cell tiles. */
        fun default(kind: Kind) = if (kind == Kind.LIGHT) WIDE else M
    }
}

/** Columns of the grid layout. */
val GRID_COLUMNS = listOf(3 to "3", 4 to "4", 5 to "5", 6 to "6")

/** Distance between the panel and the screen edge, in dp. */
/** Overlay size in percent. */
val SCALES = listOf(75, 85, 100, 115, 130, 150).map { it to "$it %" }

val EDGE_GAPS = listOf(0 to "None", 12 to "Small", 24 to "Medium", 48 to "Large")

/** Seconds without input after which the overlay closes itself; 0 keeps it open. */
val AUTO_CLOSE = listOf(5 to "5 s", 10 to "10 s", 30 to "30 s", 0 to "Never")

enum class Gesture(val label: String) { PRESS("Single press"), DOUBLE("Double press"), HOLD("Long press") }

enum class Param { BRIGHTNESS, WARMTH }

/**
 * What a tile can do, derived from the entity's domain:
 *  - [LIGHT]: dimmable slider with optional warmth (`light.*`)
 *  - [TOGGLE]: on/off only (`switch.*`, `input_boolean.*`)
 *  - [ACTION]: fire and forget, no state of its own (`button.*`, `input_button.*`, `script.*`, `scene.*`)
 *  - [SELECT]: one of a fixed list of options, e.g. a sound profile or TV input (`select.*`, `input_select.*`)
 */
enum class Kind { LIGHT, TOGGLE, ACTION, SELECT }

private val KINDS = mapOf(
    "light" to Kind.LIGHT,
    "switch" to Kind.TOGGLE, "input_boolean" to Kind.TOGGLE,
    "button" to Kind.ACTION, "input_button" to Kind.ACTION, "script" to Kind.ACTION, "scene" to Kind.ACTION,
    "select" to Kind.SELECT, "input_select" to Kind.SELECT,
)

fun domainOf(entityId: String): String = entityId.substringBefore('.')

/**
 * A media player setting shown as its own select tile (so far only the sound mode). A media player has no entity per
 * setting, so the item id is the player's entity id plus `#` and [key], e.g.
 * `media_player.soundbar#sound_mode`.
 */
enum class Facet(
    val key: String,
    val label: String,
    /** Attribute with the choices. */
    val listAttr: String,
    /** Attribute with the current choice. */
    val valueAttr: String,
    /** media_player service that sets it, and the name of its value in the service data. */
    val service: String,
    val dataKey: String,
) {
    // The source is left out: input_select helpers already cover it (e.g. Soundbar input).
    SOUND_MODE("sound_mode", "Sound mode", "sound_mode_list", "sound_mode", "select_sound_mode", "sound_mode"),
}

/** The Home Assistant entity behind an item id (strips a [Facet] suffix). */
fun entityOf(id: String): String = id.substringBefore('#')

fun facetOf(id: String): Facet? = id.substringAfter('#', "").let { key -> Facet.entries.firstOrNull { it.key == key } }

/** The tile kind for an item, or null if Couchdeck cannot show it. */
fun kindOf(id: String): Kind? =
    if (domainOf(id) == "media_player") Kind.SELECT.takeIf { facetOf(id) != null } else KINDS[domainOf(id)]

/** Whether states of this entity are needed: tile entities and media players (for their facets). */
fun isSupportedEntity(entityId: String): Boolean = domainOf(entityId) in KINDS || domainOf(entityId) == "media_player"

/** Service that fires an [Kind.ACTION] entity. */
fun actionService(entityId: String): String = when (domainOf(entityId)) {
    "script", "scene" -> "turn_on"
    else -> "press"
}

/**
 * When a light receives commands while its slider is being moved. The first entry is live
 * (rate-limited to one command per interval); the others wait until the value has not changed
 * for that long, so slow devices get a single command.
 */
val UPDATE_RATES = listOf(200 to "Live", 500 to "After 0.5 s", 1000 to "After 1 s", 3000 to "After 3 s")

/**
 * An entity the user picked in settings: a light, a switch or a button (see [Kind]).
 * @property name short display name, editable from the phone setup page
 * @property intervalMs one of [UPDATE_RATES]: live rate limit, or how long the value must rest before it is sent
 */
data class LightRef(
    val id: String,
    val name: String,
    val intervalMs: Int = UPDATE_RATES[0].first,
    /** Size in the grid layout; null uses the default for its kind. */
    val size: TileSize? = null,
) {
    val kind: Kind get() = kindOf(id) ?: Kind.LIGHT
    val tileSize: TileSize get() = size ?: TileSize.default(kind)
}

/** Display state of one tile in the overlay. Switches and buttons reuse it without brightness. */
data class Light(
    val id: String,
    val name: String,
    val kind: Kind = kindOf(id) ?: Kind.LIGHT,
    /** Size in the grid layout. */
    val size: TileSize = TileSize.default(kind),
    val known: Boolean = false,
    val available: Boolean = false,
    val on: Boolean = false,
    val brightness: Float = 0f,
    val supportsBrightness: Boolean = false,
    val supportsTemp: Boolean = false,
    val kelvin: Int = 3000,
    val minKelvin: Int = 2000,
    val maxKelvin: Int = 6500,
    /** Current option of a [Kind.SELECT]. */
    val option: String = "",
    /** All options of a [Kind.SELECT], in Home Assistant's order. */
    val options: List<String> = emptyList(),
) {
    /** Fill level of the brightness slider, 0..1. */
    val fraction: Float
        get() = when {
            !on -> 0f
            supportsBrightness -> brightness
            else -> 1f
        }

    val tempFraction: Float
        get() = ((kelvin - minKelvin).toFloat() / (maxKelvin - minKelvin).coerceAtLeast(1)).coerceIn(0f, 1f)

    /** What OK does on an [Kind.ACTION] tile. */
    val actionLabel: String
        get() = when (domainOf(id)) {
            "script" -> "Run"
            "scene" -> "Activate"
            else -> "Press"
        }

    val valueText: String
        get() = when {
            !known -> "…"
            !available -> "Unavailable"
            kind == Kind.SELECT -> option
            kind == Kind.ACTION -> if (on) "✓" else actionLabel
            !on -> "Off"
            supportsBrightness -> "${(brightness * 100).roundToInt().coerceAtLeast(1)}%"
            else -> "On"
        }
}

/** Builds a [Light] from a Home Assistant state object. */
fun parseLight(ref: LightRef, state: JSONObject?): Light {
    if (state == null) return Light(ref.id, ref.name, size = ref.tileSize)
    val attrs = state.optJSONObject("attributes") ?: JSONObject()
    val value = state.optString("state")
    val kind = kindOf(ref.id) ?: Kind.LIGHT
    if (kind != Kind.LIGHT) {
        val facet = facetOf(ref.id)
        if (facet != null) {
            // A media player that is off reports no lists; the tile then says Unavailable.
            val options = attrs.optJSONArray(facet.listAttr)
                ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
                .orEmpty()
            return Light(
                id = ref.id,
                name = ref.name,
                size = ref.tileSize,
                known = true,
                available = value != "unavailable" && options.isNotEmpty(),
                option = attrs.optString(facet.valueAttr),
                options = options,
            )
        }
        return Light(
            id = ref.id,
            name = ref.name,
            size = ref.tileSize,
            known = true,
            // Buttons report the time of their last press as state, so anything but unavailable counts.
            available = when (kind) {
                Kind.TOGGLE -> value == "on" || value == "off"
                Kind.SELECT -> value != "unavailable" && value != "unknown"
                else -> value != "unavailable"
            },
            on = kind == Kind.TOGGLE && value == "on",
            option = if (kind == Kind.SELECT) value else "",
            options = attrs.optJSONArray("options")
                ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
                .orEmpty(),
        )
    }
    val modes = attrs.optJSONArray("supported_color_modes")
        ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
        .orEmpty()
    val minK = attrs.optInt("min_color_temp_kelvin", 2000)
    val maxK = attrs.optInt("max_color_temp_kelvin", 6500)
    return Light(
        id = ref.id,
        name = ref.name,
        size = ref.tileSize,
        known = true,
        available = value == "on" || value == "off",
        on = value == "on",
        brightness = (attrs.optInt("brightness", 0) / 255f).coerceIn(0f, 1f),
        supportsBrightness = modes.any { it != "onoff" },
        supportsTemp = "color_temp" in modes && maxK > minK,
        kelvin = attrs.optInt("color_temp_kelvin", (minK + maxK) / 2).coerceIn(minK, maxK),
        minKelvin = minK,
        maxKelvin = maxK,
    )
}

/** All persisted settings. Stored app-private; the app opts out of backups. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("lightbar", Context.MODE_PRIVATE)

    var url: String
        get() = sp.getString("url", "").orEmpty()
        set(v) = sp.edit().putString("url", v.trim()).apply()

    var token: String
        get() = sp.getString("token", "").orEmpty()
        set(v) = sp.edit().putString("token", v.trim()).apply()

    // Earlier versions stored an edge ("layout": 0 right, 1 bottom, 2 left, 3 top) and a position
    // along it ("align": 0 start, 1 centre, 2 end). They only serve as defaults for the settings below.
    private val legacyEdge get() = sp.getInt("layout", 0)
    private val legacyStacked get() = legacyEdge == 0 || legacyEdge == 2

    var anchor: Anchor
        get() = sp.getString("anchor", null)?.let { name -> Anchor.entries.firstOrNull { it.name == name } }
            ?: when (legacyEdge) {
                1 -> listOf(Anchor.BOTTOM_LEFT, Anchor.BOTTOM, Anchor.BOTTOM_RIGHT)
                2 -> listOf(Anchor.TOP_LEFT, Anchor.LEFT, Anchor.BOTTOM_LEFT)
                3 -> listOf(Anchor.TOP_LEFT, Anchor.TOP, Anchor.TOP_RIGHT)
                else -> listOf(Anchor.TOP_RIGHT, Anchor.RIGHT, Anchor.BOTTOM_RIGHT)
            }.getOrElse(sp.getInt("align", 1)) { Anchor.RIGHT }
        set(v) = sp.edit().putString("anchor", v.name).apply()

    var cardStyle: CardStyle
        get() = CardStyle.entries.getOrNull(sp.getInt("cardStyle", -1))
            ?: if (legacyStacked) CardStyle.WIDE else CardStyle.SQUARE
        set(v) = sp.edit().putInt("cardStyle", v.ordinal).apply()

    /** One of [PER_ROW]. */
    var perRow: Int
        get() = sp.getInt("perRow", if (legacyStacked) 1 else 0)
        set(v) = sp.edit().putInt("perRow", v).apply()

    /** One of [SWITCH_PER_ROW]. */
    var switchPerRow: Int
        get() = sp.getInt("switchPerRow", 0)
        set(v) = sp.edit().putInt("switchPerRow", v).apply()

    var edgeGap: Int
        get() = sp.getInt("edgeGap", 24)
        set(v) = sp.edit().putInt("edgeGap", v).apply()

    var scale: Int
        get() = sp.getInt("scale", 100)
        set(v) = sp.edit().putInt("scale", v).apply()

    var autoCloseSeconds: Int
        get() = sp.getInt("autoClose", 10)
        set(v) = sp.edit().putInt("autoClose", v).apply()

    /** Android key codes of the remote buttons that open the overlay, in the order they were added. */
    var triggerKeys: List<Int>
        get() = sp.getString("triggerKeys", null)?.split(',')?.mapNotNull { it.toIntOrNull() }
            // Earlier versions stored a single key.
            ?: listOf(sp.getInt("triggerKey", 0)).filter { it != 0 }
        set(v) = sp.edit().putString("triggerKeys", v.distinct().joinToString(",")).apply()

    var gesture: Gesture
        get() = Gesture.entries.getOrElse(sp.getInt("gesture", Gesture.HOLD.ordinal)) { Gesture.HOLD }
        set(v) = sp.edit().putInt("gesture", v.ordinal).apply()

    var lights: List<LightRef>
        get() = runCatching {
            val arr = JSONArray(sp.getString("lights", "[]"))
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                itemFromJson(o)
            }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray()
            v.forEach { arr.put(itemToJson(it)) }
            sp.edit().putString("lights", arr.toString()).apply()
        }

    /** Grid layout with per-item sizes instead of the row layout. */
    var grid: Boolean
        get() = sp.getBoolean("grid", false)
        set(v) = sp.edit().putBoolean("grid", v).apply()

    /** One of [GRID_COLUMNS]. */
    var gridColumns: Int
        get() = sp.getInt("gridColumns", 4)
        set(v) = sp.edit().putInt("gridColumns", v).apply()

    private fun itemToJson(ref: LightRef) = JSONObject()
        .put("id", ref.id).put("name", ref.name).put("interval", ref.intervalMs)
        .apply { ref.size?.let { put("size", it.name) } }

    private fun itemFromJson(o: JSONObject) = LightRef(
        o.getString("id"),
        o.optString("name").ifBlank { o.getString("id") },
        o.optInt("interval", UPDATE_RATES[0].first),
        TileSize.entries.firstOrNull { it.name == o.optString("size") },
    )

    /**
     * Every setting as JSON, for the backup download on the phone page. The access token is only
     * included when asked for, since anyone holding the file could then control Home Assistant.
     */
    fun exportJson(includeToken: Boolean): JSONObject {
        val items = JSONArray()
        lights.forEach { items.put(itemToJson(it)) }
        return JSONObject()
            .put("app", BACKUP_APP)
            .put("version", BACKUP_VERSION)
            .put("url", url)
            .apply { if (includeToken) put("token", token) }
            .put("anchor", anchor.name)
            .put("cardStyle", cardStyle.name)
            .put("perRow", perRow)
            .put("switchPerRow", switchPerRow)
            .put("grid", grid)
            .put("gridColumns", gridColumns)
            .put("edgeGap", edgeGap)
            .put("scale", scale)
            .put("autoClose", autoCloseSeconds)
            .put("gesture", gesture.name)
            .put("triggerKeys", JSONArray(triggerKeys))
            .put("items", items)
    }

    /**
     * Restores a backup made by [exportJson]. Settings missing from the file are left as they are,
     * so a backup without token keeps the current one.
     * @return null on success, otherwise why the file was rejected
     */
    fun importJson(text: String): String? {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return "This is not a backup file."
        if (json.optString("app") !in setOf(BACKUP_APP, "lightbar")) return "This is not a Couchdeck backup."
        if (json.optInt("version", 0) > BACKUP_VERSION) return "This backup is from a newer version, please update the app first."
        val items = json.optJSONArray("items")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
                if (kindOf(o.optString("id")) == null) null else itemFromJson(o)
            }
        }
        if (json.has("url")) url = json.optString("url")
        if (json.optString("token").isNotBlank()) token = json.optString("token")
        Anchor.entries.firstOrNull { it.name == json.optString("anchor") }?.let { anchor = it }
        CardStyle.entries.firstOrNull { it.name == json.optString("cardStyle") }?.let { cardStyle = it }
        if (json.has("perRow")) perRow = json.optInt("perRow")
        if (json.has("switchPerRow")) switchPerRow = json.optInt("switchPerRow")
        if (json.has("grid")) grid = json.optBoolean("grid")
        if (json.has("gridColumns")) gridColumns = json.optInt("gridColumns")
        if (json.has("edgeGap")) edgeGap = json.optInt("edgeGap")
        if (json.has("scale")) scale = json.optInt("scale", 100)
        if (json.has("autoClose")) autoCloseSeconds = json.optInt("autoClose")
        Gesture.entries.firstOrNull { it.name == json.optString("gesture") }?.let { gesture = it }
        json.optJSONArray("triggerKeys")?.let { arr -> triggerKeys = (0 until arr.length()).map { arr.optInt(it) }.filter { it != 0 } }
        if (items != null) lights = items
        return null
    }
}
