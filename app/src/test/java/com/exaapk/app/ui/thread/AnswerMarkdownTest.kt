package com.exaapk.app.ui.thread

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import com.mikepenz.markdown.annotator.DefaultAnnotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMarkdownTest {

    private fun render(markdown: String): AnnotatedString = markdown.buildMarkdownAnnotatedString(
        style = TextStyle(),
        annotatorSettings = DefaultAnnotatorSettings(
            linkTextSpanStyle = TextLinkStyles(),
            codeSpanStyle = SpanStyle(),
            annotator = answerAnnotator(TextLinkStyles()),
        ),
    )

    @Test
    fun `an image in an answer shows its alt text and is never loaded`() {
        val text = render("Chart ![sales by year](https://tracker.example/p.png?q=my+question) below.")

        assertEquals("Chart sales by year below.", text.text)
        // Inline images become inline content the renderer fetches; nothing may carry the URL.
        assertTrue(text.getStringAnnotations(0, text.length).none { "tracker.example" in it.item })
        assertTrue(text.getLinkAnnotations(0, text.length).isEmpty())
    }

    @Test
    fun `an image without alt text leaves nothing behind`() {
        val text = render("Before ![](https://tracker.example/p.png?q=secret) after")

        assertEquals("Before  after", text.text)
        assertTrue(text.getStringAnnotations(0, text.length).isEmpty())
    }

    @Test
    fun `citation markers still become links to their source`() {
        val text = render("Exa is a search engine[1](exa-citation:1).")

        val link = text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Url
        assertEquals("exa-citation:1", link.url)
    }
}
