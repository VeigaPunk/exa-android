package com.exaapk.app.ui.thread

import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.Source
import com.exaapk.app.core.Turn
import com.exaapk.app.core.TurnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ThreadExportTest {
    @Test
    fun `markdown preserves every turn answer and source order`() {
        assertEquals(
            "# Battery research\n\n## What changed?\n\nSolid-state costs fell [1].\nRead [Exa](https://exa.ai).\n\nSources\n\n" +
                "1. [First study](https://example.com/1)\n2. [Second study](https://example.com/2)\n\n" +
                "## Follow-up\n\nIt now costs less.\n\nSources\n\n1. [Second study](https://example.com/2)\n",
            threadMarkdown(fixture),
        )
    }

    @Test
    fun `a thread titled after its first question does not repeat it`() {
        val question = "What changed in solid-state battery research, manufacturing cost and supply chains over the last decade?"
        val thread = fixture.copy(
            title = question.take(60) + "…",
            turns = listOf(fixture.turns[0].copy(query = question, sources = emptyList()), fixture.turns[1].copy(sources = emptyList())),
        )
        assertEquals(
            "# $question\n\nSolid-state costs fell [1].\nRead [Exa](https://exa.ai).\n\n## Follow-up\n\nIt now costs less.\n",
            threadMarkdown(thread),
        )
        assertEquals(
            "$question\n\nSolid-state costs fell [1].\nRead Exa (https://exa.ai).\n\nFollow-up\n\nIt now costs less.\n",
            threadPlainText(thread),
        )
    }

    @Test
    fun `plain text retains multiline code table rows citations and both turns`() {
        assertEquals(
            "Battery research\n\nWhat changed?\n\nSolid-state costs fell [1].\nRead Exa (https://exa.ai).\n\n" +
                "Sources\n[1] First study — https://example.com/1\n[2] Second study — https://example.com/2\n\n" +
                "Follow-up\n\nIt now costs less.\n\nSources\n[1] Second study — https://example.com/2\n",
            threadPlainText(fixture),
        )
    }

    @Test
    fun `empty answers are represented with their status`() {
        val failed = fixture.turns.first().copy(
            query = "An unfinished question",
            answer = "",
            status = TurnStatus.FAILED,
            error = "Upstream model failed",
        )
        val stopped = failed.copy(query = "Stopped question", status = TurnStatus.STOPPED)
        assertEquals(
            "# Battery research\n\n## An unfinished question\n\nAnswer failed. Upstream model failed\n\n" +
                "Sources\n\n1. [First study](https://example.com/1)\n2. [Second study](https://example.com/2)\n\n" +
                "## Stopped question\n\nAnswer stopped before completion.\n\n" +
                "Sources\n\n1. [First study](https://example.com/1)\n2. [Second study](https://example.com/2)\n",
            threadMarkdown(fixture.copy(turns = listOf(failed, stopped))),
        )
        assertEquals(
            "Battery research\n\nAn unfinished question\n\nAnswer failed. Upstream model failed\n\n" +
                "Sources\n[1] First study — https://example.com/1\n[2] Second study — https://example.com/2\n\n" +
                "Stopped question\n\nAnswer stopped before completion.\n\n" +
                "Sources\n[1] First study — https://example.com/1\n[2] Second study — https://example.com/2\n",
            threadPlainText(fixture.copy(turns = listOf(failed, stopped))),
        )
    }

    @Test
    fun `markdown stripping spans headings emphasis code and tables`() {
        assertEquals(
            "Heading\n\nBold and italic with code.\n\n- One\n1. Two\n\nChart\n| A | B |\n| 1 | 2 |\n\n" +
                "fun answer() = 42\nassertEquals(42, answer())",
            markdownToPlainText(
                "### Heading\n\n**Bold** and _italic_ with `code`.\n\n* One\n1. Two\n\nChart\n| A | B |\n| --- | --- |\n| 1 | 2 |\n\n" +
                    "```kotlin\nfun answer() = 42\nassertEquals(42, answer())\n```",
            ),
        )
    }

    @Test
    fun `export filenames are safe and bounded`() {
        assertEquals("Batteries - solid-state.md", exportFileName(fixture.copy(title = " Batteries: solid-state? "), "md"))
        assertEquals(64, exportFileName(fixture.copy(title = "a".repeat(100)), "pdf").length)
        assertEquals("Exa thread.txt", exportFileName(fixture.copy(title = "/// "), "txt"))
    }

    private companion object {
        val sources = listOf(
            Source(url = "https://example.com/1", title = "First study"),
            Source(url = "https://example.com/2", title = "Second study"),
        )
        val fixture = SearchThread(
            id = "t1", title = "Battery research", createdAt = 0, updatedAt = 0,
            turns = listOf(
                Turn(
                    id = "1", query = "What changed?", mode = SearchMode.SEARCH, focus = Focus.WEB, createdAt = 0,
                    answer = "Solid-state costs fell [1].\nRead [Exa](https://exa.ai).",
                    sources = sources, status = TurnStatus.COMPLETE,
                ),
                Turn(
                    id = "2", query = "Follow-up", mode = SearchMode.PRO, focus = Focus.WEB, createdAt = 1,
                    answer = "It now costs less.", sources = listOf(sources.last()), status = TurnStatus.COMPLETE,
                ),
            ),
        )
    }
}
