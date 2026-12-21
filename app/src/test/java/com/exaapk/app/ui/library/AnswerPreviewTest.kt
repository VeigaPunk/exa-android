package com.exaapk.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerPreviewTest {

    @Test
    fun markdownAndCitationsAreStripped() {
        val answer = """
            ## Short answer

            **Tides** are caused mainly by the Moon's gravity [1][2], with the Sun adding a smaller pull [^3].
            See [NOAA's explainer](https://oceanservice.noaa.gov/tides) for _more_ detail 【4】.

            - Spring tides happen at new and full moon[5, 6].
            > Neap tides are weaker.
        """.trimIndent()

        assertEquals(
            "Short answer Tides are caused mainly by the Moon's gravity, with the Sun adding a smaller pull. " +
                "See NOAA's explainer for more detail. Spring tides happen at new and full moon. Neap tides are weaker.",
            answerPreview(answer),
        )
    }

    @Test
    fun codeImagesTablesAndLinkedCitationsAreDropped() {
        val answer = """
            ![chart](https://example.com/c.png)
            Use `launch` for fire-and-forget work [1](https://kotlinlang.org/docs).

            ```kotlin
            scope.launch { work() }
            ```

            | Builder | Returns |
            | --- | --- |
            | launch | Job |
        """.trimIndent()

        assertEquals("Use launch for fire-and-forget work. Builder Returns launch Job", answerPreview(answer))
    }

    @Test
    fun snakeCaseAndArithmeticSurvive() {
        assertEquals("Set max_tokens to 2*3 values", answerPreview("Set max_tokens to 2*3 values"))
    }

    @Test
    fun longAnswersAreCapped() {
        val preview = answerPreview("word ".repeat(200), maxLength = 40)
        assertTrue(preview.length <= 41)
        assertTrue(preview.endsWith("…"))
    }

    @Test
    fun onlyTheStartOfALongAnswerDecidesItsPreview() {
        val opening = "## Heading\n\nA **bold** claim [1] with `code`.\n".repeat(20)
        val answer = opening + "More text [2].\n".repeat(1_000)
        assertEquals(answerPreview(opening), answerPreview(answer))
    }

    @Test
    fun aLongAnswerOpeningWithCodeStillShowsItsText() {
        val answer = "Intro\n\n```\n" + "code line\n".repeat(1_000) + "```\n\nOutro"
        assertEquals("Intro Outro", answerPreview(answer))
    }
}
