package me.csepregi.pkmrec.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardTextParserTest {

    private val height = 1000

    private fun line(text: String, top: Int, h: Int = 20) = OcrLine(text, top, top + h)

    /** A line read from the enlarged bottom strip (second pass). */
    private fun strip(text: String, top: Int, h: Int = 20) = OcrLine(text, top, top + h, fromStrip = true)

    private fun parse(vararg lines: OcrLine) = CardTextParser.parse(lines.toList(), height)

    @Test
    fun `reads modern bottom strip with regulation mark and set code`() {
        val r = parse(line("G PAL EN 123/193", 940))!!
        assertEquals("PAL", r.setCode)
        assertEquals("123", r.number)
        assertEquals("193", r.total)
        assertEquals('G', r.regulationMark)
        assertEquals("PAL 123/193", r.display)
    }

    @Test
    fun `tolerates spaces around the slash and OCR letter confusions`() {
        val r = parse(line("J 30C EN O15 / 128", 950))!!
        assertEquals("30C", r.setCode)
        assertEquals("015", r.number)
        assertEquals("128", r.total)
    }

    @Test
    fun `reads secret rare numbers above the set total`() {
        val r = parse(line("H TEF EN 203/162", 950))!!
        assertEquals("203", r.number)
        assertEquals("162", r.total)
    }

    @Test
    fun `reads gallery numbers with prefixes`() {
        val r = parse(line("TG05/TG30", 950))!!
        assertEquals(null, r.setCode)
        assertEquals("TG05", r.number)
        assertEquals("TG30", r.total)
    }

    @Test
    fun `reads older cards without set code`() {
        val r = parse(line("Illus. 5ban Graphics", 930), line("057/111", 955))!!
        assertNull(r.setCode)
        assertEquals("057", r.number)
        assertEquals("111", r.total)
    }

    @Test
    fun `reads promos`() {
        val r = parse(line("SVP EN 045", 950))!!
        assertEquals("SVP", r.setCode)
        assertEquals("045", r.number)
        assertNull(r.total)
        assertEquals("SVP 045", r.display)

        val glued = parse(line("SWSH123", 950))!!
        assertEquals("SWSH", glued.setCode)
        assertEquals("123", glued.number)
    }

    @Test
    fun `finds set code on a neighbouring line at the same height`() {
        val r = parse(line("G PAL EN", 950), line("123/193", 952))!!
        assertEquals("PAL", r.setCode)
        assertEquals('G', r.regulationMark)
        assertEquals("123", r.number)
    }

    @Test
    fun `prefers the bottom of the card and reads the name from the top`() {
        val r = parse(
            line("Fuecoco ex", 60, h = 60),
            line("HP 210", 65, h = 50),
            line("Basic", 40, h = 15),
            line("Cheerful Flame 70x", 600),
            line("J 30C EN 015/128", 950),
        )!!
        assertEquals("Fuecoco ex", r.name)
        assertEquals("30C 015/128", r.display)
    }

    @Test
    fun `splits set code glued to the language marker`() {
        val r = parse(line("G PALEN 123/193", 950))!!
        assertEquals("PAL", r.setCode)
        assertEquals('G', r.regulationMark)

        val r2 = parse(line("J 30CEN", 948), line("015/128", 950))!!
        assertEquals("30C", r2.setCode)
    }

    @Test
    fun `finds set code in a separate block a bit higher or lower`() {
        val r = parse(
            line("Illus. 5ban Graphics", 905),
            line("PAL EN", 930),
            line("123/193", 952),
        )!!
        assertEquals("PAL", r.setCode)
        assertEquals("123", r.number)
    }

    @Test
    fun `finds set code after the number and ignores separator noise`() {
        val r = parse(line("123/193 · PAL·EN", 950))!!
        assertEquals("PAL", r.setCode)
    }

    @Test
    fun `name is found relative to the card, not the camera frame`() {
        // The card occupies only the middle of the frame: name at 30 %, bottom strip at 75 %.
        val r = parse(
            line("STAGE 1", 280, h = 15),
            line("Charmeleon HP100", 300, h = 50),
            line("Evolves from Charmander", 340, h = 12),
            line("Combustion 50", 500),
            line("H PAF EN 008/091", 750),
        )!!
        assertEquals("Charmeleon", r.name)
        assertEquals("PAF", r.setCode)
    }

    @Test
    fun `drops truncated numbers next to a set code and skips ability text as name`() {
        // Clawitzer MEG 141/132 (Illustration Rare): the first digit was lost in one reading.
        assertNull(parse(line("OMEG EN 41/132", 950)))
        val r = parse(
            line("Attach up to 2 Basic Energy cards from your hand", 120, h = 60),
            line("OMEG EN 41/132", 950),
            line("I MEG EN 141/132", 955),
        )!!
        assertEquals("141", r.number)
        assertEquals("MEG", r.setCode)
        assertNull(r.name)
        // Old cards without set code print unpadded numbers and stay valid.
        assertEquals("57", parse(line("57/111", 950))!!.number)
    }

    @Test
    fun `italic slash read as V`() {
        // Real OCR line from Clawitzer MEG 141/132 (white outlined italic digits on dark art).
        val r = parse(line("MEG EN 14V132", 950))!!
        assertEquals("MEG 141/132", r.display)
        assertEquals("123/193", CardTextParser.fixSlashReadAsV("123V193"))
        assertEquals("PALV", CardTextParser.fixSlashReadAsV("PALV"))
    }

    @Test
    fun `returns null when no number is visible`() {
        assertNull(parse(line("Fuecoco ex", 60), line("Singe", 500)))
    }

    private val names = PokemonNameFinder(listOf("Manaphy", "Qwilfish", "Garchomp", "Dracovish", "Arboliva", "Mr. Mime", "Mew"))

    @Test
    fun `symbol read as characters glued to the number is dropped`() {
        assertEquals("109/172", parse(line("F 1109/172", 950))!!.display)
        assertEquals("109/172", parse(line("F0109/172", 950))!!.display)
        assertEquals("25/73", parse(line("A25/73", 950))!!.display)
        assertEquals("109", CardTextParser.numberAfterSymbol("@109"))
        assertNull(CardTextParser.numberAfterSymbol("AB"))
    }

    @Test
    fun `number with a lost slash is read only when nothing better is there`() {
        // Real OCR report: Manaphy SLG 25/73, whole card shown on a screen.
        val r = parse(
            line("Blessings of the Deeg", 242, h = 96),
            line("Ability", 244, h = 47),
            line("3 Wave Splash", 605),
            line("weakness2", 878),
            strip("2573", 1016),
            line("\$0.36", 1255),
            line("1+", 1420),
        )!!
        assertEquals("25/73", r.display)
        assertEquals("123/193", parse(strip("2573", 900), line("123/193", 950))!!.display)
        // Outside the bottom strip (e.g. other text on a screen) a bare number is not taken.
        assertNull(parse(line("2573", 950)))
        // Years and ambiguous splits are not numbers.
        assertNull(parse(strip("2017", 950)))
        assertNull(parse(strip("1231", 950)))
        assertNull(parse(strip("0909", 950)))
    }

    @Test
    fun `with the name list, attack and ability names are not taken as the card name`() {
        val manaphy = listOf(
            line("Blessings of the Deeg", 242, h = 96),
            line("Ability", 244, h = 47),
            line("Once during your turn", 321),
            strip("2573", 1016),
        )
        assertNull(CardTextParser.parse(manaphy, height, names)!!.name)
        // Without the list the old rule (tallest line at the top) is kept.
        assertEquals("Blessings of the Deeg", CardTextParser.parse(manaphy, height)!!.name)

        val dracovish = listOf(
            line("DracovishV", 60, h = 60),
            line("Slosh 'n' Crash 60+", 120, h = 70),
            line("E 114/172", 950),
        )
        assertEquals("DracovishV", CardTextParser.parse(dracovish, height, names)!!.name)
    }

    @Test
    fun `trainer cards keep their name without the name list`() {
        val r = CardTextParser.parse(
            listOf(line("TRAINER", 30, h = 15), line("Professor's Research", 60, h = 50), line("147/202", 950)),
            height,
            names,
        )!!
        assertEquals("Professor's Research", r.name)
    }

    @Test
    fun `name finder matches multi-word names and tolerates one OCR error in long names`() {
        assertEquals(true, names.containsPokemonName("Mr. Mime"))
        assertEquals(true, names.containsPokemonName("ArbolivaK ex"))
        assertEquals(true, names.containsPokemonName("Mew"))
        assertEquals(false, names.containsPokemonName("Mow"))
        assertEquals(false, names.containsPokemonName("Cablegram"))
    }

    @Test
    fun `reports the line the number was read from`() {
        val parsed = CardTextParser.parseWithLine(listOf(line("Illus. Nurikabe", 930), line("F 109/172", 955)), height)!!
        assertEquals("F 109/172", parsed.numberLine.text)
        assertEquals("109/172", parsed.reading.display)
    }

    @Test
    fun `key ignores the name`() {
        val a = CardReading("PAL", "123", "193", name = "A")
        val b = CardReading("PAL", "123", "193", name = "B")
        assertEquals(a.key, b.key)
    }

    @Test
    fun `junk before a padded number is dropped`() {
        val reading = CardTextParser.parse(listOf(OcrLine("PBL#115/084", 0, 20)), 20)
        assertEquals("115/084", reading?.display)
    }

    @Test
    fun `a slash read as a one between padded numbers`() {
        assertEquals("112/083", CardTextParser.fixSlashReadAsV("1121083"))
        assertEquals("1234567", CardTextParser.fixSlashReadAsV("1234567"))
    }

    // Japanese cards (bottom line of Pali's M7 Aura Seeker photos: "J [M7] 065/078 C").

    @Test
    fun `reads a Japanese bottom line with code and rarity`() {
        val r = parse(
            line("Illus. Bun Toujo", 900),
            line("J M7 065/078 C", 930),
            line("©2026 Pokémon/Nintendo/Creatures/GAME FREAK.", 960),
        )!!
        assertEquals(true, r.japanese)
        assertEquals("M7", r.setCode)
        assertEquals("065", r.number)
        assertEquals("078", r.total)
        assertEquals('J', r.regulationMark)
        assertEquals(2026, r.year)
        assertEquals("JP M7 065/078", r.display)
    }

    @Test
    fun `a Japanese rarity alone marks the card as Japanese`() {
        val r = parse(line("059/078 RR", 950))!!
        assertEquals(true, r.japanese)
        assertNull(r.setCode)
        assertEquals("059", r.number)
    }

    @Test
    fun `Japanese codes with a lowercase letter and a glued rarity`() {
        val r = parse(line("H SV8a 130/187SAR", 950))!!
        assertEquals(true, r.japanese)
        assertEquals("SV8A", r.setCode)
        assertEquals("130", r.number)
        assertEquals("187", r.total)
        assertEquals('H', r.regulationMark)
    }

    @Test
    fun `a Japanese code glued to the number counts only with a rarity`() {
        val glued = parse(line("M7065/078 C", 950))!!
        assertEquals("M7", glued.setCode)
        assertEquals("065", glued.number)
        assertEquals(true, glued.japanese)
        // English cards glue their set symbol there: "F0109/172" stays an English reading.
        val english = parse(line("F0109/172", 950))!!
        assertEquals(false, english.japanese)
        assertNull(english.setCode)
        assertEquals("109", english.number)
    }

    @Test
    fun `English cards are not taken for Japanese`() {
        assertEquals(false, parse(line("G PAL EN 123/193", 940))!!.japanese)
        assertEquals(false, parse(line("057/111", 955))!!.japanese)
        assertEquals(false, parse(line("SVP EN 045", 955))!!.japanese)
    }

    @Test
    fun `Japanese card names are not read`() {
        val r = CardTextParser.parse(
            listOf(line("Fhvl", 100, 60), line("HP 70", 100, 40), line("J M7 065/078 C", 930)),
            height,
        )!!
        assertNull(r.name)
    }

    @Test
    fun `reads the national Pokédex number`() {
        val r = parse(line("NO.0443 KH-y 0.7m 20.5kg", 500), line("J M7 065/078 C", 930))!!
        assertEquals(443, r.dexNumber)
        assertEquals(25, CardTextParser.dexNumber(listOf(line("NO. 0025 Mouse Pokémon HT: 1'04\"", 500))))
        assertNull(CardTextParser.dexNumber(listOf(line("CASINO.123", 500))))
    }

    @Test
    fun `Japanese mark, code and rarity read as separate blocks`() {
        val r = CardTextParser.parse(
            listOf(
                OcrLine("J", 930, 950, left = 100, right = 115),
                OcrLine("M7", 930, 950, left = 125, right = 160),
                OcrLine("065/078", 930, 950, left = 170, right = 260),
                OcrLine("C", 930, 950, left = 266, right = 276),
            ),
            height,
        )!!
        assertEquals(true, r.japanese)
        assertEquals("M7", r.setCode)
        assertEquals("065", r.number)
        assertEquals('J', r.regulationMark)
    }

    @Test
    fun `a code block far above the number is not taken`() {
        val r = CardTextParser.parse(
            listOf(OcrLine("M7", 700, 720, left = 125, right = 160), OcrLine("065/078 C", 930, 950, left = 170, right = 280)),
            height,
        )!!
        assertNull(r.setCode)
        assertEquals(true, r.japanese)
    }

    @Test
    fun `the Pokédex number glued to kanji read as letters`() {
        assertEquals(443, CardTextParser.dexNumber(listOf(line("EEENO.0443 YKY 0.7m", 500))))
    }
}
