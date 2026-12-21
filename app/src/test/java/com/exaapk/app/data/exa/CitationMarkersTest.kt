package com.exaapk.app.data.exa

import org.junit.Assert.assertEquals
import org.junit.Test

class CitationMarkersTest {

    private fun cite(n: Int) = "<$n>"

    private fun rewrite(text: String, sources: Int = 3) = CitationMarkers.rewrite(text, sources) { cite(it) }

    @Test
    fun `markers in range are rewritten`() {
        assertEquals("Exa is a search engine${cite(1)}.", rewrite("Exa is a search engine[1]."))
        assertEquals("Fast ${cite(3)} and good ${cite(2)}", rewrite("Fast [3] and good [2]"))
    }

    @Test
    fun `markers out of range stay as written`() {
        assertEquals("Claim [4].", rewrite("Claim [4]."))
        assertEquals("Claim [0].", rewrite("Claim [0]."))
        assertEquals("Claim [1].", rewrite("Claim [1].", sources = 0))
    }

    @Test
    fun `grouped markers are rewritten one number at a time`() {
        assertEquals("Both${cite(1)}${cite(2)}.", rewrite("Both[1, 2]."))
        assertEquals("Both ${cite(1)}${cite(3)}.", rewrite("Both [1][3]."))
        assertEquals("Spaced ${cite(2)}${cite(3)}", rewrite("Spaced [ 2 ,3 ]"))
    }

    @Test
    fun `a group with any number out of range stays as written`() {
        assertEquals("Mixed [2, 9].", rewrite("Mixed [2, 9]."))
    }

    @Test
    fun `fenced code blocks are left alone`() {
        val text = """
            Use arrays[1]:
            ```kotlin
            val x = list[1]
            ```
            ~~~
            y[2]
            ~~~
            Done [2].
        """.trimIndent()
        val expected = """
            Use arrays${cite(1)}:
            ```kotlin
            val x = list[1]
            ```
            ~~~
            y[2]
            ~~~
            Done ${cite(2)}.
        """.trimIndent()
        assertEquals(expected, rewrite(text))
    }

    @Test
    fun `an unclosed fence while streaming protects the rest`() {
        assertEquals("See ${cite(1)}\n```\nxs[1]\n", rewrite("See [1]\n```\nxs[1]\n"))
    }

    @Test
    fun `inline code and indented code are left alone`() {
        assertEquals("Call `xs[1]` and ``a[2]`` here ${cite(3)}", rewrite("Call `xs[1]` and ``a[2]`` here [3]"))
        assertEquals("Intro ${cite(1)}\n\n    code[2]\n", rewrite("Intro [1]\n\n    code[2]\n"))
    }

    @Test
    fun `markers in nested items of a loose list are rewritten`() {
        assertEquals("1. Rust ${cite(1)}\n\n    - fast ${cite(2)}\n", rewrite("1. Rust [1]\n\n    - fast [2]\n"))
        assertEquals("- item\n\nPlain\n\n    code[2]\n", rewrite("- item\n\nPlain\n\n    code[2]\n"))
    }

    @Test
    fun `paragraphs inside a list item are rewritten and its indented code is left alone`() {
        assertEquals("1. Item ${cite(1)}\n\n    More ${cite(2)}\n", rewrite("1. Item [1]\n\n    More [2]\n"))
        assertEquals("- Item\n\n      code[2]\n", rewrite("- Item\n\n      code[2]\n"))
        assertEquals("-\tItem\n\n\tMore ${cite(2)}\n\n\t\tcode[2]\n", rewrite("-\tItem\n\n\tMore [2]\n\n\t\tcode[2]\n"))
        assertEquals("- A\n    - B\n\n      More ${cite(3)}\n", rewrite("- A\n    - B\n\n      More [3]\n"))
        assertEquals("- Item\n\nOutside\n\n    code[2]\n", rewrite("- Item\n\nOutside\n\n    code[2]\n"))
    }

    @Test
    fun `fenced code inside a list item is left alone`() {
        val fence = "1. Run ${'$'}M\n\n    ```py\n    a[1]\n\n        b[2]\n    ```\n\n    Then ${'$'}N\n"
        assertEquals(fence.replace("${'$'}M", cite(1)).replace("${'$'}N", cite(2)), rewrite(fence.replace("${'$'}M", "[1]").replace("${'$'}N", "[2]")))
        // Still streaming: the fence is open, so everything in it is code.
        assertEquals("- Run\n\n  ~~~\n  a[1]\n\n      b[2]", rewrite("- Run\n\n  ~~~\n  a[1]\n\n      b[2]"))
        // The next item ends a fence that was never closed.
        assertEquals("- Run\n\n  ~~~\n  a[1]\n- Next ${cite(2)}", rewrite("- Run\n\n  ~~~\n  a[1]\n- Next [2]"))
    }

    @Test
    fun `existing links are left alone`() {
        assertEquals("[1](https://a.example)", rewrite("[1](https://a.example)"))
        assertEquals("[see [1]](https://a.example) then ${cite(2)}", rewrite("[see [1]](https://a.example) then [2]"))
        assertEquals("![1](https://img.example/x.png)", rewrite("![1](https://img.example/x.png)"))
        assertEquals("<https://a.example/[1]>", rewrite("<https://a.example/[1]>"))
    }

    @Test
    fun `reference links and their definitions are left alone`() {
        val text = "Read [the docs][1] and [2].\n\n[1]: https://docs.example\n[2]: https://two.example\n"
        assertEquals(text, rewrite(text))
    }

    @Test
    fun `escaped and partial markers are left alone`() {
        assertEquals("""Literal \[1] here""", rewrite("""Literal \[1] here"""))
        assertEquals("Streaming [1", rewrite("Streaming [1"))
        assertEquals("Footnote [^1]", rewrite("Footnote [^1]"))
    }

    @Test
    fun `renumber maps each marker and drops markers without a source`() {
        val mapping = mapOf(1 to 1, 2 to 1, 4 to 2)
        assertEquals(
            "One [1], again [1], gone, two [2] and kept [9] in `xs[2]`.",
            CitationMarkers.renumber("One [1], again [2], gone [3], two [4] and kept [9] in `xs[2]`.") { n -> if (n == 9) 9 else mapping[n] },
        )
        assertEquals("Both [2][1].", CitationMarkers.renumber("Both [2, 4].") { n -> mapping[n]?.let { 3 - it } })
    }
}
