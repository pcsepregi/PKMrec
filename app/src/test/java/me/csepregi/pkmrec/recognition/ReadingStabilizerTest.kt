package me.csepregi.pkmrec.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingStabilizerTest {

    private val pal = CardReading("PAL", "123", "193")
    private val palNoCode = CardReading(null, "123", "193")
    private val obf = CardReading("OBF", "001", "197")

    @Test
    fun `confirms after three agreeing frames`() {
        val s = ReadingStabilizer()
        assertNull(s.offer(pal))
        assertNull(s.offer(pal))
        assertEquals("PAL 123/193", s.offer(pal)!!.display)
    }

    @Test
    fun `combines frames where glare hid different fields`() {
        val s = ReadingStabilizer()
        assertNull(s.offer(palNoCode))   // code hidden by glare
        assertNull(s.offer(null))        // whole strip hidden
        assertNull(s.offer(pal))
        val confirmed = s.offer(palNoCode.copy(name = "Pikachu"))
        assertNull(confirmed)            // number has 3 votes, but the code only 1
        val done = s.offer(pal)!!
        assertEquals("PAL", done.setCode)
        assertEquals("Pikachu", done.name)
    }

    @Test
    fun `older cards without set code are confirmed after enough frames`() {
        val s = ReadingStabilizer(noCodeAfter = 6)
        repeat(5) { assertNull(s.offer(palNoCode)) }
        val r = s.offer(palNoCode)!!
        assertNull(r.setCode)
    }

    @Test
    fun `a single wrong code read does not stick on an old card`() {
        val s = ReadingStabilizer(noCodeAfter = 6)
        s.offer(palNoCode.copy(setCode = "XYZ"))
        repeat(4) { s.offer(palNoCode) }
        assertNull(s.offer(palNoCode)!!.setCode)
    }

    @Test
    fun `two-digit set totals are confirmed without waiting for a set code`() {
        val old = CardReading(null, "25", "73")
        val s = ReadingStabilizer()
        assertNull(s.offer(old))
        assertNull(s.offer(old))
        assertNull(s.offer(old)!!.setCode)
    }

    @Test
    fun `the majority number wins and old votes age out`() {
        val s = ReadingStabilizer(window = 6)
        repeat(3) { s.offer(obf) }
        s.reset()
        s.offer(pal); s.offer(obf); s.offer(pal)
        assertNotNull(s.offer(pal))
    }

    @Test
    fun `a misread number that is nearly as frequent blocks confirmation`() {
        val misread = CardReading("PAL", "128", "193")
        val s = ReadingStabilizer()
        s.offer(pal); s.offer(misread); s.offer(pal); s.offer(misread)
        assertNull(s.offer(pal))                          // 3 vs 2: not a clear lead
        assertEquals("123", s.offer(pal)!!.number)        // 4 vs 2: clear lead
    }

    @Test
    fun `Japanese readings keep the flag and Pokédex number and wait for the code despite an old year`() {
        val s = ReadingStabilizer(noCodeAfter = 4)
        val jp = CardReading(null, "065", "078", year = 2016, japanese = true, dexNumber = 443)
        repeat(3) { assertNull(s.offer(jp)) }
        val r = s.offer(jp)!!
        assertEquals(true, r.japanese)
        assertEquals(443, r.dexNumber)
    }

    @Test
    fun `Japanese code read in two frames is kept`() {
        val s = ReadingStabilizer()
        val jp = CardReading("M7", "065", "078", japanese = true)
        assertNull(s.offer(jp))
        assertNull(s.offer(jp.copy(setCode = null)))
        val r = s.offer(jp)!!
        assertEquals("M7", r.setCode)
        assertEquals(true, r.japanese)
    }
}
