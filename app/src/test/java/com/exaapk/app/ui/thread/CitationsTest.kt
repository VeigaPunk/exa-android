package com.exaapk.app.ui.thread

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CitationsTest {

    private fun cite(n: Int) = "[$n](exa-citation:$n)"

    private fun linkify(text: String, sources: Int = 3) = Citations.linkify(text, sources)

    @Test
    fun `markers in range become citation links`() {
        assertEquals("Exa is a search engine${cite(1)}.", linkify("Exa is a search engine[1]."))
        assertEquals("Fast ${cite(3)} and good ${cite(2)}", linkify("Fast [3] and good [2]"))
    }

    @Test
    fun `grouped markers become one link per number`() {
        assertEquals("Both${cite(1)}${cite(2)}.", linkify("Both[1, 2]."))
        assertEquals("Both ${cite(1)}${cite(3)}.", linkify("Both [1][3]."))
        assertEquals("Spaced ${cite(2)}${cite(3)}", linkify("Spaced [ 2 ,3 ]"))
    }

    @Test
    fun `citation numbers are read back only from citation links`() {
        assertEquals(12, Citations.numberOf("exa-citation:12"))
        assertNull(Citations.numberOf("https://example.com"))
        assertNull(Citations.numberOf("exa-citation:x"))
    }
}
