package me.csepregi.pkmrec.tcg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariantNamesTest {

    private fun state(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `names come from idToCardVariantTypeDtoMap`() {
        val names = VariantNames.fromAppState(state("""{"idToCardVariantTypeDtoMap": {"436": {"id": 436, "name": "Energy Reverse Holo"}}}"""))
        assertEquals(mapOf(436 to "Energy Reverse Holo"), names)
    }

    @Test
    fun `names come from the map's new name idToCardVariantTypeDtoMapOfCards`() {
        val names = VariantNames.fromAppState(
            state(
                """{"cardIdToCardVariantTypeIdsMap": {"15117": [1, 82, 413]},
                "idToCardVariantTypeDtoMapOfCards": {"1": {"id": 1, "name": "Normal"}, "82": {"id": 82, "name": "League Cup"},
                "413": {"id": 413, "name": "WC Deck 2022 (ADP: Ondřej Škubal)"}}}""",
            ),
        )
        assertEquals(mapOf(1 to "Normal", 82 to "League Cup", 413 to "WC Deck 2022 (ADP: Ondřej Škubal)"), names)
    }

    @Test
    fun `a renamed map under a variant type key is found`() {
        val names = VariantNames.fromAppState(state("""{"cardVariantTypeDtos": [{"id": 1, "name": "Normal"}, {"id": 436, "name": "Energy Reverse Holo"}]}"""))
        assertEquals("Energy Reverse Holo", names[436])
        assertEquals("Normal", names[1])
    }

    @Test
    fun `a nested map with another name field is found`() {
        val names = VariantNames.fromAppState(
            state("""{"lookups": {"idToCardVariantTypeMap": {"2": {"displayName": "Reverse Holo"}}}, "cardIdToCardVariantTypeIdsMap": {"5": [2]}}"""),
        )
        assertEquals(mapOf(2 to "Reverse Holo"), names)
    }

    @Test
    fun `unrelated id-name objects are ignored`() {
        val names = VariantNames.fromAppState(state("""{"userDto": {"id": 7, "name": "me"}, "expansions": [{"id": 3, "name": "151"}]}"""))
        assertTrue(names.isEmpty())
    }

    @Test
    fun `known IDs are used when the page has no names`() {
        assertEquals("Reverse Holo", VariantNames.nameOf(2, emptyMap(), null))
        assertEquals("Normal", VariantNames.nameOf(1, emptyMap(), null))
        assertEquals("#999999", VariantNames.nameOf(999999, emptyMap(), null))
    }

    @Test
    fun `list page without the variant type map still shows names`() {
        val appState = AppStateExtractor.extract(
            """
            <script> window.tcgcollector = { appState: {
              "cardIdToTcgRegionIdMap": {"89541": 1},
              "cardIdToCardVariantTypeIdsMap": {"89541": [1, 2]},
              "cardIdToCardCollectionCardDtoMap": {}
            }, }; </script>
            """.trimIndent(),
        )
        val html = """
            <div class="card-list-item" data-card-id="89541">
              <a href="/cards/89541/fuecoco" class="card-list-item-name-entry"> Fuecoco </a>
            </div>
        """.trimIndent()
        val card = TcgSearchParser.parseListPage(html, appState).single()
        assertEquals(listOf("Normal", "Reverse Holo"), card.variants.map { it.name })
    }

    @Test
    fun `the log line lists keys but no user data`() {
        val text = VariantNames.describe(436, state("""{"userDto": {"id": 1, "displayName": "secret"}, "variantTypes": {"x": 1}}"""))
        assertTrue(text.contains("variantTypes = "))
        assertTrue(!text.contains("secret"))
    }
}
