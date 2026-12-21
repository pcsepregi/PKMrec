package me.csepregi.pkmrec.tcg

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import me.csepregi.pkmrec.diagnostics.ErrorLog

/**
 * Variant type names ("Normal", "Reverse Holo"…) by variant type ID.
 *
 * TCG Collector's appState keeps them in `idToCardVariantTypeDtoMapOfCards` (before December 2026:
 * `idToCardVariantTypeDtoMap`). When neither map is there
 * (the site changed), the names are searched anywhere in the appState under a key that mentions
 * variant types, then taken from a built-in list of known IDs. A name that is still missing is
 * logged once, with the appState's variant-related keys, so the new format can be looked at.
 */
object VariantNames {

    /** Variant types seen on TCG Collector pages; used only when the page itself has no names. */
    internal val KNOWN: Map<Int, String> = mapOf(
        1 to "Normal",
        2 to "Reverse Holo",
        82 to "League Cup",
        93 to "League Cup (Staff)",
        353 to "Cosmos Reverse Holo",
        363 to "Normal Holo",
        366 to "Confetti Holo",
        404 to "Play! Pokémon Prize Pack, Non-holo",
        405 to "Play! Pokémon Prize Pack, Vertical Line Holo",
        433 to "Poké Ball Reverse Holo",
        434 to "Master Ball Reverse Holo",
        445 to "Pokémon Together",
    )

    /** The map's name since TCG Collector's December 2026 maintenance, then the earlier one. */
    private val MAP_KEYS = listOf("idToCardVariantTypeDtoMapOfCards", "idToCardVariantTypeDtoMap")
    private val NAME_FIELDS = listOf("name", "displayName", "title", "label")

    @Volatile private var logged = false

    /** ID → name for every variant type the appState describes (empty if none). */
    fun fromAppState(appState: JsonObject?): Map<Int, String> {
        if (appState == null) return emptyMap()
        MAP_KEYS.forEach { key ->
            val direct = (appState[key] as? JsonObject)?.let { collect(it) }.orEmpty()
            if (direct.isNotEmpty()) return direct
        }
        val found = mutableMapOf<Int, String>()
        search(appState, underVariantKey = false, found, depth = 0)
        return found
    }

    /** The name of variant [id]: from [names], else from the built-in list, else "#id" (and logged). */
    fun nameOf(id: Int, names: Map<Int, String>, appState: JsonObject?): String =
        names[id] ?: KNOWN[id] ?: run {
            logMissing(id, appState)
            "#$id"
        }

    /** Variant-type DTOs in an ID-keyed object or an array: entries with a numeric ID and a name. */
    private fun collect(container: JsonElement): Map<Int, String> {
        val entries: List<Pair<Int?, JsonObject>> = when (container) {
            is JsonObject -> container.entries.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k.toIntOrNull() to it } }
            is JsonArray -> container.mapNotNull { v -> (v as? JsonObject)?.let { null to it } }
            else -> emptyList()
        }
        return entries.mapNotNull { (key, dto) ->
            val id = (dto["id"] as? JsonPrimitive)?.intOrNull ?: key ?: return@mapNotNull null
            val name = NAME_FIELDS.firstNotNullOfOrNull { field ->
                (dto[field] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
            } ?: return@mapNotNull null
            id to name
        }.toMap()
    }

    private fun search(element: JsonElement, underVariantKey: Boolean, found: MutableMap<Int, String>, depth: Int) {
        if (depth > 6) return
        when (element) {
            is JsonObject -> {
                if (underVariantKey) found.putAll(collect(element).filterKeys { it !in found })
                element.forEach { (key, value) ->
                    if (key == "userDto") return@forEach
                    val variantKey = underVariantKey || isVariantTypeKey(key)
                    if (value is JsonArray && variantKey) found.putAll(collect(value).filterKeys { it !in found })
                    search(value, variantKey, found, depth + 1)
                }
            }
            is JsonArray -> element.forEach { search(it, underVariantKey, found, depth + 1) }
            else -> Unit
        }
    }

    /** e.g. "cardVariantTypes", "idToCardVariantTypeMap"; not the per-card ID lists. */
    private fun isVariantTypeKey(key: String): Boolean {
        val k = key.lowercase()
        return "varianttype" in k && !k.startsWith("cardid")
    }

    private fun logMissing(id: Int, appState: JsonObject?) {
        if (logged) return
        logged = true
        ErrorLog.log("variant names", message = describe(id, appState))
    }

    /** Which appState keys could hold variant names; no user data (userDto is left out). */
    internal fun describe(id: Int, appState: JsonObject?): String = buildString {
        append("no name for variant type $id")
        if (appState == null) {
            append("; no appState")
            return@buildString
        }
        append("; appState keys: ").append(appState.keys.joinToString(", "))
        appState.filterKeys { "variant" in it.lowercase() && !it.lowercase().startsWith("cardid") }.forEach { (k, v) ->
            append("\n  ").append(k).append(" = ").append(v.toString().take(600))
        }
    }
}
