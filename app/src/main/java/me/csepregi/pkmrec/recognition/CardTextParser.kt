package me.csepregi.pkmrec.recognition

import kotlin.math.abs

/**
 * One line of recognised text with its position in the (upright) camera image.
 * [fromStrip] marks lines read from the enlarged crop of the card's bottom strip.
 */
data class OcrLine(
    val text: String,
    val top: Int,
    val bottom: Int,
    val left: Int = 0,
    val right: Int = 0,
    val fromStrip: Boolean = false,
) {
    val height: Int get() = bottom - top
}

/**
 * What was read from a card.
 *
 * @property setCode printed set code, e.g. "PAL" (Scarlet & Violet era and later); null on older cards
 * @property number card number as printed, e.g. "015", "TG05", "045"
 * @property total set total after the slash, e.g. "128"; null for promos
 * @property regulationMark e.g. 'G'; null if not read
 * @property name card name from the top of the card, if read
 * @property year copyright year from the bottom line, if read (cards before 2023 have no printed set code)
 * @property japanese the bottom line looks like a Japanese card's ("J M7 065/078 C": no "EN", a code
 *   such as "M7" or "SV8a" before the number, a rarity such as "C" or "SAR" after it)
 * @property dexNumber national Pokédex number printed under the picture ("NO.0443"), if read
 */
data class CardReading(
    val setCode: String?,
    val number: String,
    val total: String?,
    val regulationMark: Char? = null,
    val name: String? = null,
    val year: Int? = null,
    val japanese: Boolean = false,
    val dexNumber: Int? = null,
) {
    /** Identity used to decide whether consecutive frames agree (the name is not part of it). */
    val key: String get() = "${setCode.orEmpty()}|$number|${total.orEmpty()}"

    /** Only the name was read (a card on a table photo whose number was unreadable). */
    val isNameOnly: Boolean get() = number.isEmpty()

    /** Human-readable form, e.g. "PAL 123/193", "SVP 045" or "JP M7 065/078"; the name when only that was read. */
    val display: String
        get() = if (isNameOnly) listOfNotNull(name, setCode?.let { "($it)" }).joinToString(" ")
        else listOfNotNull(if (japanese) "JP" else null, setCode, if (total != null) "$number/$total" else number).joinToString(" ")
}

/**
 * The English sets known to the app (from the bundled set symbol index): their set codes, and the
 * totals printed after the slash. Used to drop set codes read from ordinary words ("often" → "OFT EN")
 * and to split numbers whose slash was lost ("44108" → 44/108). Empty sets switch the checks off.
 */
data class KnownSets(val codes: Set<String>, val totals: Set<Int> = emptySet()) {
    companion object {
        fun of(entries: List<SetSymbolEntry>) = KnownSets(
            entries.mapNotNull { it.code?.uppercase() }.toSet(),
            entries.mapNotNull { it.printedTotal }.toSet(),
        )
    }
}

/** A reading and the OCR line its number was read from (the set symbol is printed next to it). */
data class ParsedCard(val reading: CardReading, val numberLine: OcrLine)

/**
 * Finds the set code, card number and name in OCR output of an English Pokémon card.
 *
 * The bottom strip of a modern English card reads like `G PAL EN 123/193` (regulation mark,
 * set code, language, number/total). OCR often glues or splits these ("PALEN", separate
 * text blocks), so the set code is found via the "EN" language marker anywhere near the
 * number. Promos read like `SVP EN 045`. Older cards only have `123/193`.
 */
object CardTextParser {

    /** Letter prefixes that really appear in card numbers (Trainer Gallery, Galarian Gallery, ...). */
    private val NUMBER_PREFIXES = setOf("TG", "GG", "SV", "RC", "H")

    /** Promo set codes whose number is printed glued to the code, e.g. "SWSH123". */
    private val GLUED_PROMO = Regex("""^(SWSH|SM|XY|BW|DP|HGSS)([0-9OQDILSB]{1,3})$""")

    /** Promo set codes printed before "EN" and a number without total ("SVP EN 045"). */
    val PROMO_CODES = setOf("SVP", "MEP")

    /**
     * A Trainer Gallery number whose slash OCR read as a letter: "ETG11AG30", "TG11ATG30" → TG11/TG30.
     * Only for tokens without a slash.
     */
    private val GALLERY_WITHOUT_SLASH = Regex("""TG([0-9OIL]{2})[A4]?T?G([0-9OIL]{2})""")

    /** The copyright line: "©2016 Pokémon", "C2022 Pokémon / Nintendo", "©1995, 96, 98 Nintendo". */
    private val COPYRIGHT_YEAR = Regex("""((?:19|20)\d\d)\b.{0,24}(POK|NINTENDO|NINTENA|CREATURES|GAME ?FREAK)""", RegexOption.IGNORE_CASE)

    private val SLASH_SPACING = Regex("""\s*/\s*""")
    private val SEPARATORS = Regex("""[·•‧∙\-–—_.,:;|\[\](){}<>«»"'`]""")
    /**
     * Italic outlined digits (full-art cards) merge "1/" or "/" into a "V": "141/132" → "14V132".
     * Also accepts a backslash or pipe read instead of the slash.
     */
    private val SLASH_AS_V = Regex("""^(\d{1,3})[V\\|](\d{2,3})$""")
    /** A zero-padded number with its slash read as a one: "1121083" → "112/083". */
    private val SLASH_AS_ONE = Regex("""^(\d{3})[1IL|](\d{3})$""")

    /** Three digits ending a number part with junk before them, e.g. the set code box in "PBL#115". */
    private val PADDED_NUMBER_AT_END = Regex("""(\d{3})$""")
    /**
     * Promo set codes printed right before the number, read without "EN" ("D SVP 209", "SVPm 209"):
     * the code, possibly with one stray character glued before or after it.
     */
    private val PROMO_CODE = Regex("""^[A-Z0-9]?(SVP|MEP)[A-Z0-9]?$""")
    private val GLUED_EN = Regex("""^([A-Z0-9]{2,4})EN$""")
    private val SET_CODE = Regex("""^[A-Z0-9]{2,4}$""")
    private val NOT_SET_CODES = setOf("EN", "HP", "EX", "GX", "VMAX", "VSTAR", "TM", "ILLUS", "THE")
    private val REGULATION_MARK = Regex("""^[A-K]$""")

    private val NAME_TRAILING_JUNK = Regex("""\s*(HP\s*\d+.*|\d+\s*HP.*|\d+\s*)$""", RegexOption.IGNORE_CASE)
    private val NAME_LEADING_JUNK = Regex("""^(BASIC|STAGE\s*[12]?|STAGE[12])\s+""", RegexOption.IGNORE_CASE)
    private val NOT_NAMES = Regex("""^(BASIC|STAGE\s*\d?|EVOLVES\b.*|TRAINER|ITEM|SUPPORTER|STADIUM|POKÉMON TOOL|ENERGY|TERA)$""", RegexOption.IGNORE_CASE)

    /** Lines that only trainer and energy cards print; their names are not Pokémon names. */
    private val NOT_POKEMON_CARD = Regex("""^(TRAINER|ITEM|SUPPORTER|STADIUM|POKÉMON TOOL|(SPECIAL\s+)?ENERGY)\b""", RegexOption.IGNORE_CASE)

    /**
     * A Japanese set code printed in a box before the number: "M7", "SV8a", "SV1S", "S12a", "SM12a", "XY10"
     * (uppercased here). One stray letter in front (the regulation mark glued to it, "JM7") is allowed;
     * the lookup matches codes loosely.
     */
    private val JAPANESE_CODE = Regex("""^[A-Z]{1,4}\d{1,2}[A-Z]?$""")

    /** Rarities printed after the number on Japanese cards ("065/078 C", "201/165 SAR"). */
    internal val JAPANESE_RARITIES = setOf(
        "C", "U", "R", "RR", "RRR", "TR", "AR", "SR", "SAR", "UR", "HR", "CHR", "CSR", "SSR", "ACE", "MA", "MUR", "BWR", "PR", "K", "A", "S",
    )

    /** A total with the rarity glued to it: "078C", "165SAR". */
    private val TOTAL_WITH_RARITY = Regex("""^(\d{3})([A-Z]{1,3})$""")

    /** The national Pokédex number under the picture: "NO.0443" (Japanese), "NO. 0443" (English). */
    private val DEX_NUMBER = Regex("""(?<![A-Z])N[O0]\s*[.,]\s*(\d{3,4})(?!\d)""", RegexOption.IGNORE_CASE)

    /** The Japanese form glued to the kanji before it, which OCR reads as stray letters ("EENO.0443"): four digits. */
    private val DEX_NUMBER_GLUED = Regex("""N[O0]\s*[.,]\s*(\d{4})(?!\d)""", RegexOption.IGNORE_CASE)

    /** Highest national Pokédex number accepted (with room for new Pokémon). */
    private const val MAX_DEX_NUMBER = 1200

    /** A year such as "2017" from the copyright line, not a number with a lost slash. */
    private val YEAR = Regex("""^(19|20)\d\d$""")

    /** Totals of English sets stay well below this; a larger one means the slash was put in the wrong place. */
    private const val MAX_TOTAL = 300

    /** Kind labels ("TRAINER", "Supporter", "Special Energy") are short lines. */
    private const val MAX_LABEL_LENGTH = 20

    /** Set codes are printed on cards from this year on (Scarlet & Violet). */
    const val FIRST_YEAR_WITH_SET_CODE = 2023

    /**
     * @param names when given, the name of a Pokémon card must contain a Pokémon's name; otherwise
     *   the name is left empty rather than taking an attack or ability name.
     */
    fun parse(lines: List<OcrLine>, imageHeight: Int, names: PokemonNameFinder? = null, sets: KnownSets? = null): CardReading? =
        parseWithLine(lines, imageHeight, names, sets)?.reading

    /**
     * @param sets when given, set codes must be known ones (a stray character glued to a known code is
     *   dropped: "GSVP" → SVP) and a number whose slash was lost must split into a known total.
     */
    fun parseWithLine(
        lines: List<OcrLine>,
        imageHeight: Int,
        names: PokemonNameFinder? = null,
        sets: KnownSets? = null,
    ): ParsedCard? {
        val tokenized = lines.map { it to tokenize(it.text) }
        val candidates = tokenized.mapNotNull { (line, tokens) -> readNumber(line, tokens, tokenized, sets)?.let { line to it } }
            // Only when no number with a slash was read, and only in the enlarged bottom strip (elsewhere
            // any 4-digit text would do): a number whose slash OCR dropped ("2573" = 25/73).
            .ifEmpty {
                tokenized.filter { (line, _) -> line.fromStrip }
                    .mapNotNull { (line, tokens) -> readNumberWithoutSlash(tokens, sets)?.let { line to it } }
            }
        if (candidates.isEmpty()) return null

        // Prefer readings from the lower part of the text area (the card's bottom strip), then those with a set code.
        val textTop = lines.minOf { it.top }
        val textBottom = lines.maxOf { it.bottom }
        val middle = (textTop + textBottom) / 2
        val (numberLine, reading) = candidates.maxBy { (line, r) ->
            (if (line.top > middle) 2 else 0) + (if (r.setCode != null) 1 else 0)
        }
        // Japanese names are not readable by the Latin OCR: what it reads there is no name.
        val name = if (reading.japanese) null else findName(lines, names)
        return ParsedCard(reading.copy(name = name, year = copyrightYear(lines), dexNumber = dexNumber(lines)), numberLine)
    }

    /** The national Pokédex number printed under the picture ("NO.0443"), if read. */
    internal fun dexNumber(lines: List<OcrLine>): Int? =
        lines.firstNotNullOfOrNull { line ->
            (DEX_NUMBER.find(line.text) ?: DEX_NUMBER_GLUED.find(line.text))?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..MAX_DEX_NUMBER }
        }

    /** The year on the copyright line ("©2016 Pokémon"), the earliest if several were read; null if none. */
    internal fun copyrightYear(lines: List<OcrLine>): Int? =
        lines.mapNotNull { COPYRIGHT_YEAR.find(it.text)?.groupValues?.get(1)?.toInt() }.minOrNull()

    /** Uppercases, removes separator noise, joins "123 / 193" and splits glued "PALEN" into "PAL EN". */
    internal fun tokenize(text: String): List<String> =
        text.uppercase()
            .replace(SLASH_SPACING, "/")
            .replace(SEPARATORS, " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { token -> fixSlashReadAsV(token) }
            .map { token -> fixGalleryWithoutSlash(token) }
            .flatMap { token ->
                val glued = GLUED_EN.matchEntire(token)
                if (glued != null && isSetCode(glued.groupValues[1])) listOf(glued.groupValues[1], "EN") else listOf(token)
            }

    private fun readNumber(
        line: OcrLine,
        tokens: List<String>,
        allLines: List<Pair<OcrLine, List<String>>>,
        sets: KnownSets?,
    ): CardReading? {
        // 1) number/total, e.g. 015/128, TG05/TG30
        for ((index, token) in tokens.withIndex()) {
            val slash = token.indexOf('/')
            if (slash <= 0 || slash == token.length - 1) continue
            val rawTotal = token.substring(slash + 1)
            val gluedRarity = TOTAL_WITH_RARITY.matchEntire(rawTotal)?.takeIf { it.groupValues[2] in JAPANESE_RARITIES }
            val total = normalizeNumberPart(gluedRarity?.groupValues?.get(1) ?: rawTotal) ?: continue
            if (total.count { it.isDigit() } < 2) continue
            val rawNumber = token.substring(0, slash)
            val number = normalizeNumberPart(rawNumber)
                ?: numberAfterSymbol(rawNumber)
                ?: paddedNumberAtEnd(rawNumber, total)
                ?: continue
            val code = codeBeforeEn(tokens.subList(0, index), sets)
                ?: codeBeforeEn(tokens.subList(index + 1, tokens.size), sets)
                ?: nearestCodeBeforeEn(line, allLines, sets)
            // Cards with a set code (Scarlet & Violet era on) always print zero-padded numbers
            // ("041/132"); "41/132" next to a set code is a partial read of e.g. "141/132".
            if (code != null && isTruncated(number, total)) continue
            if (code == null && "EN" !in tokens) {
                val japanese = japaneseReading(tokens, index, rawNumber, number, total, gluedRarity != null, line, allLines)
                if (japanese != null) {
                    if (japanese.setCode != null && isTruncated(number, total)) continue
                    return japanese
                }
            }
            return CardReading(code?.first, number, total, code?.second)
        }

        // 2) promo "SVP EN 045": promo code, EN, number. Only promos print a number without total, so
        // other codes here are words split around "en" ("Golurk en 350") or a misread.
        val enIndex = tokens.indexOf("EN")
        if (enIndex >= 1 && enIndex < tokens.size - 1) {
            val number = normalizeNumberPart(tokens[enIndex + 1])
            val code = snapCode(tokens[enIndex - 1], PROMO_CODES)
            if (number != null && number.all { it.isDigit() } && code != null) {
                val mark = code.second ?: tokens.getOrNull(enIndex - 2)?.takeIf { REGULATION_MARK.matches(it) }?.first()
                return CardReading(code.first, number, null, mark)
            }
        }

        // 2b) promo without "EN": "D SVP 209"; promo numbers are three digits
        for (i in 0 until tokens.size - 1) {
            val code = PROMO_CODE.matchEntire(tokens[i])?.groupValues?.get(1) ?: continue
            val number = normalizeNumberPart(tokens[i + 1]) ?: continue
            if (number.length == 3 && number.all { it.isDigit() }) return CardReading(code, number, null)
        }

        // 3) glued promo "SWSH123"
        for (token in tokens) {
            val match = GLUED_PROMO.matchEntire(token) ?: continue
            // "SWSHO98": a zero read as O. At least one real digit, so words like "SMOOTH" stay out.
            if (match.groupValues[2].none { it.isDigit() }) continue
            val number = normalizeNumberPart(match.groupValues[2])?.takeIf { n -> n.all { it.isDigit() } } ?: continue
            return CardReading(match.groupValues[1], number, null)
        }
        return null
    }

    /**
     * The number at [index] read as a Japanese card's ("J M7 065/078 C"), or null if nothing marks it as one:
     * a rarity after the number, or a Japanese set code right before it. A code glued to the number
     * ("M7065/078") only counts together with a rarity, as English cards glue their set symbol there.
     */
    private fun japaneseReading(
        tokens: List<String>,
        index: Int,
        rawNumber: String,
        number: String,
        total: String,
        rarityGlued: Boolean,
        line: OcrLine,
        allLines: List<Pair<OcrLine, List<String>>>,
    ): CardReading? {
        if (number.any { it.isLetter() } || total.any { it.isLetter() }) return null
        // The boxed mark and code ("J", "M7") and the rarity are often read as text blocks of their own.
        val neighbours = sameRow(line, allLines)
        val rarity = rarityGlued || tokens.getOrNull(index + 1)?.let { it in JAPANESE_RARITIES } == true ||
            (index == tokens.size - 1 && neighbours.any { (other, t) -> other.left >= line.right - line.height && t.firstOrNull() in JAPANESE_RARITIES })
        val before = tokens.getOrNull(index - 1)?.takeIf { isJapaneseCode(it) }
        val glued = rawNumber.dropLast(number.length).takeIf { rarity && rawNumber.endsWith(number) && JAPANESE_CODE.matches(it) }
        // Only directly before the number: the nearest block to the left that ends in a code.
        val left = if (index == 0) {
            neighbours.filter { (other, t) -> other.right <= line.left + line.height && t.isNotEmpty() }
                .maxByOrNull { (other, _) -> other.right }
                ?.second
        } else {
            null
        }
        val leftCode = left?.lastOrNull()?.takeIf { isJapaneseCode(it) }
        val code = before ?: glued ?: leftCode
        if (!rarity && code == null) return null
        val markToken = when {
            before != null -> tokens.getOrNull(index - 2)
            leftCode != null -> left.getOrNull(left.size - 2)
                ?: neighbours.filter { (other, t) -> other.right <= line.left && t.size == 1 && t[0] != leftCode }
                    .map { it.second[0] }.firstOrNull { REGULATION_MARK.matches(it) }
            else -> tokens.getOrNull(index - 1)
        }
        val mark = markToken?.takeIf { REGULATION_MARK.matches(it) }?.first()
        return CardReading(code, number, total, mark, japanese = true)
    }

    private fun isJapaneseCode(token: String) = JAPANESE_CODE.matches(token) && token.any { it.isDigit() }

    /** Other lines on the same row as [line] (their middles within one line height). */
    private fun sameRow(line: OcrLine, allLines: List<Pair<OcrLine, List<String>>>): List<Pair<OcrLine, List<String>>> {
        val middle = (line.top + line.bottom) / 2
        val tolerance = line.height.coerceAtLeast(10)
        return allLines.filter { (other, _) ->
            other !== line && other.fromStrip == line.fromStrip && abs((other.top + other.bottom) / 2 - middle) <= tolerance
        }
    }

    /**
     * Normalises a number part read by OCR: fixes O→0 and I/L/|→1 where digits are expected,
     * keeps real prefixes like "TG". Returns null if it does not look like a card number.
     */
    internal fun normalizeNumberPart(raw: String): String? {
        val text = raw.trim().uppercase()
        if (text.isEmpty() || text.length > 5) return null
        val prefix = NUMBER_PREFIXES.filter { text.startsWith(it) && text.length > it.length }.maxByOrNull { it.length }
        val digitsPart = if (prefix != null) text.substring(prefix.length) else text
        val digits = digitsPart.map { c ->
            when (c) {
                'O', 'Q', 'D' -> '0'
                'I', 'L', '|' -> '1'
                'S' -> '5'
                'B' -> '8'
                else -> c
            }
        }.joinToString("")
        if (digits.isEmpty() || digits.length > 3 || !digits.all { it.isDigit() }) return null
        return (prefix ?: "") + digits
    }

    /**
     * The set symbol printed right before the number is often read as one or two characters glued
     * to it: "A25", "1109", "F0109" (regulation mark and symbol). Drops them when the rest is a number.
     */
    internal fun numberAfterSymbol(raw: String): String? {
        for (drop in 1..2) {
            val rest = raw.drop(drop)
            if (rest.none { it.isDigit() }) return null
            val number = normalizeNumberPart(rest) ?: continue
            if (number.all { it.isDigit() }) return number
        }
        return null
    }

    /**
     * A line that is just a 4–6 digit number, e.g. "2573" for 25/73 (OCR lost the slash).
     * Taken only when exactly one split gives a plausible number and total.
     */
    private fun readNumberWithoutSlash(tokens: List<String>, sets: KnownSets?): CardReading? {
        val knownTotals = sets?.totals.orEmpty()
        val digits = tokens.filter { token -> token.any { it.isDigit() } }
        if (digits.size != 1 || tokens.any { it.length > 2 && it != digits[0] }) return null
        val text = digits[0]
        if (text.length !in 4..6 || !text.all { it.isDigit() } || YEAR.matches(text)) return null
        val splits = (1..3).mapNotNull { at ->
            val number = text.take(at)
            val total = text.drop(at)
            val totalValue = total.toInt()
            val plausible = total.length in 2..3 && !total.startsWith("0") && totalValue <= MAX_TOTAL &&
                number.toInt() in 1..totalValue * 2 && (knownTotals.isEmpty() || totalValue in knownTotals)
            if (plausible) CardReading(null, number, total) else null
        }
        return splits.singleOrNull()
    }

    /**
     * Cards with a 3-digit total print a zero-padded 3-digit number, so the last three digits before
     * the slash are the number whatever was read before them ("PBL#115/084" → 115).
     */
    internal fun paddedNumberAtEnd(raw: String, total: String): String? =
        if (total.length == 3 && total.all { it.isDigit() }) PADDED_NUMBER_AT_END.find(raw)?.groupValues?.get(1) else null

    /** "14V132" → "141/132" (the V swallowed "1/"); "123V193" → "123/193" (the V is just the slash). */
    internal fun fixSlashReadAsV(token: String): String {
        SLASH_AS_ONE.matchEntire(token)?.let { one ->
            val (number, total) = one.destructured
            return if (total.toInt() in 10..MAX_TOTAL) "$number/$total" else token
        }
        val match = SLASH_AS_V.matchEntire(token) ?: return token
        val (number, total) = match.destructured
        val fixedNumber = if (number.length < total.length) number + "1" else number
        return "$fixedNumber/$total"
    }

    /** "ETG11AG30" → "TG11/TG30": the slash of a Trainer Gallery number read as a letter. */
    internal fun fixGalleryWithoutSlash(token: String): String {
        if ('/' in token) return token
        val match = GALLERY_WITHOUT_SLASH.find(token) ?: return token
        val number = normalizeNumberPart(match.groupValues[1]) ?: return token
        val total = normalizeNumberPart(match.groupValues[2]) ?: return token
        return "TG$number/TG$total"
    }

    /**
     * [token] as one of the [known] codes, also with one stray character glued before or after it
     * ("GSVP", "JMEP": the regulation mark; then also returned). Null if it is none of them.
     */
    internal fun snapCode(token: String, known: Set<String>): Pair<String, Char?>? {
        if (token in known) return token to null
        if (token.length < 3) return null
        val withoutFirst = token.drop(1)
        if (withoutFirst in known) return withoutFirst to token.first().takeIf { REGULATION_MARK.matches(it.toString()) }
        val withoutLast = token.dropLast(1)
        if (withoutLast in known) return withoutLast to null
        return null
    }

    internal fun isTruncated(number: String, total: String): Boolean {
        if (number.any { it.isLetter() } || total.any { it.isLetter() }) return false
        return number.length < total.length
    }

    private fun isSetCode(token: String) =
        SET_CODE.matches(token) && token.any { it.isLetter() } && token !in NOT_SET_CODES

    /**
     * In "[mark] CODE EN" returns CODE (and the mark); the code must be directly before "EN".
     * With [sets], only known codes count (else "When" read as "WH EN" would be a code).
     */
    private fun codeBeforeEn(tokens: List<String>, sets: KnownSets? = null): Pair<String, Char?>? {
        val en = tokens.lastIndexOf("EN")
        if (en < 1) return null
        val raw = tokens[en - 1].takeIf { isSetCode(it) } ?: return null
        val known = sets?.codes?.takeIf { it.isNotEmpty() }
        val (code, gluedMark) = if (known == null) raw to null else snapCode(raw, known + PROMO_CODES) ?: return null
        val mark = gluedMark ?: tokens.getOrNull(en - 2)?.takeIf { REGULATION_MARK.matches(it) }?.first()
        return code to mark
    }

    /** OCR often puts "G PAL EN" in a separate text block; take the "CODE EN" closest to the number line. */
    private fun nearestCodeBeforeEn(
        line: OcrLine,
        allLines: List<Pair<OcrLine, List<String>>>,
        sets: KnownSets?,
    ): Pair<String, Char?>? {
        val maxDistance = (line.height * 3).coerceAtLeast(30)
        return allLines
            .filter { (other, _) -> other !== line && abs(other.top - line.top) <= maxDistance }
            .mapNotNull { (other, tokens) -> codeBeforeEn(tokens, sets)?.let { abs(other.top - line.top) to it } }
            .minByOrNull { it.first }
            ?.second
    }

    /**
     * The set code and name of a card whose number could not be read at all (too small or blurred):
     * a "CODE EN" anywhere, or a promo code ("MEP", "SVP"). Null without both a code and a name.
     */
    fun codeAndName(lines: List<OcrLine>, names: PokemonNameFinder? = null, sets: KnownSets? = null): CardReading? {
        if (lines.isEmpty()) return null
        val tokenized = lines.map { tokenize(it.text) }
        val code = tokenized.firstNotNullOfOrNull { codeBeforeEn(it, sets)?.first }
            ?: tokenized.firstNotNullOfOrNull { tokens -> tokens.firstNotNullOfOrNull { PROMO_CODE.matchEntire(it)?.groupValues?.get(1) } }
            ?: return null
        val name = findName(lines, names) ?: return null
        return CardReading(code, "", null, name = name)
    }

    /** The card name is the tallest mostly-letters line in the top part of the card's text area. */
    internal fun findName(lines: List<OcrLine>, names: PokemonNameFinder? = null): String? {
        if (lines.isEmpty()) return null
        val top = lines.minOf { it.top }
        val bottom = lines.maxOf { it.bottom }
        val limit = top + (bottom - top) * 0.25
        // Only short label lines: body text such as "Energy from 1 of your Pokémon..." is no label.
        val pokemonCard = lines.none { it.text.trim().length <= MAX_LABEL_LENGTH && NOT_POKEMON_CARD.containsMatchIn(it.text.trim()) }
        val mustBePokemon = names != null && !names.isEmpty && pokemonCard
        return lines.asSequence()
            .filter { it.top <= limit }
            .map { it to cleanName(it.text) }
            .filter { (_, text) ->
                text.count { it.isLetter() } >= 3 && !text.contains('/') && !NOT_NAMES.matches(text) &&
                    // Names are short; long sentences are ability or attack text (full-art cards).
                    text.length <= 28 && text.split(' ').size <= 4 && !text.startsWith("ability", ignoreCase = true)
            }
            .filter { (_, text) -> !mustBePokemon || names?.containsPokemonName(text) == true }
            .maxByOrNull { (line, _) -> line.height }
            ?.second
    }

    private fun cleanName(text: String): String =
        text.trim()
            .replace(NAME_LEADING_JUNK, "")
            .replace(NAME_TRAILING_JUNK, "")
            .trim()
}
