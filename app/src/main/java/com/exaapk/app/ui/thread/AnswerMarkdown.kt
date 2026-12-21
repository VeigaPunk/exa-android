package com.exaapk.app.ui.thread

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.exaapk.app.core.Source
import com.exaapk.app.ui.theme.ExaTheme
import com.exaapk.app.ui.theme.JetBrainsMono
import androidx.compose.ui.text.style.TextOverflow
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.compose.MarkdownElement
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.LocalTableRowIndex
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.compose.extendedspans.RoundedCornerSpanPainter
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownExtendedSpans
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.rememberMarkdownState
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode

/** Narrow no-break space: glues a citation pill to the word before it and pads the number inside. */
private const val NNBSP = '\u202F'

/**
 * One instance for every render. The renderer provides it through a static composition local, so its
 * default (a new object per call) would recompose the whole answer on every streamed delta, on top
 * of the recomposition for the newly parsed text.
 */
private val NoImages = NoOpImageTransformerImpl()

/**
 * The answer as Markdown, themed for reading. Citation markers become small accent pills that
 * open their source; other links open through [onOpenLink]. Re-parsing is conflated and keeps
 * the previous render on screen, so a streaming answer grows without flicker.
 */
@Composable
internal fun AnswerMarkdown(
    answer: String,
    sources: List<Source>,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExaTheme.colors
    val type = MaterialTheme.typography
    val text = remember(answer, sources.size) { Citations.linkify(answer, sources.size) }

    val currentSources by rememberUpdatedState(sources)
    val currentOpen by rememberUpdatedState(onOpenLink)
    val uriHandler = remember {
        object : UriHandler {
            override fun openUri(uri: String) {
                val n = Citations.numberOf(uri)
                if (n == null) {
                    currentOpen(uri)
                } else {
                    currentSources.getOrNull(n - 1)?.let { currentOpen(it.url) }
                }
            }
        }
    }

    val citationStyle = remember(colors) {
        TextLinkStyles(
            style = SpanStyle(
                color = colors.accent,
                background = colors.accentSoft,
                fontSize = 0.72.em,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            pressedStyle = SpanStyle(color = colors.onAccent, background = colors.accent),
        )
    }
    val annotator = remember(citationStyle) { answerAnnotator(citationStyle) }
    val extendedSpans = markdownExtendedSpans {
        remember {
            ExtendedSpans(
                RoundedCornerSpanPainter(
                    cornerRadius = 6.sp,
                    padding = RoundedCornerSpanPainter.TextPaddingValues(horizontal = 0.sp, vertical = 0.sp),
                    topMargin = 4.sp,
                    bottomMargin = 4.sp,
                ),
            )
        }
    }

    val body = type.bodyLarge.copy(color = colors.textPrimary)
    val heading = type.titleLarge.copy(color = colors.textPrimary)
    val mono = JetBrainsMono
    // Parse the first render synchronously: an answer scrolled back into view then has its full
    // height at once instead of popping in. Later updates (streaming) parse off the main thread.
    val markdownState = rememberMarkdownState(text, retainState = true, immediate = true)
    val markdownBlocks = remember { MarkdownBlocks() }

    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        Markdown(
            markdownState = markdownState,
            modifier = modifier,
            colors = markdownColor(
                text = colors.textPrimary,
                codeBackground = colors.surfaceSunken,
                inlineCodeBackground = colors.surfaceSunken,
                dividerColor = colors.border,
                tableBackground = colors.surfaceRaised,
            ),
            typography = markdownTypography(
                h1 = heading,
                h2 = heading.copy(fontSize = 18.sp, lineHeight = 24.sp),
                h3 = type.titleMedium.copy(color = colors.textPrimary, fontWeight = FontWeight.SemiBold),
                h4 = type.titleSmall.copy(color = colors.textPrimary, fontWeight = FontWeight.SemiBold),
                h5 = type.titleSmall.copy(color = colors.textPrimary, fontWeight = FontWeight.SemiBold),
                h6 = type.titleSmall.copy(color = colors.textMuted, fontWeight = FontWeight.SemiBold),
                text = body,
                code = type.bodyMedium.copy(fontFamily = mono, fontSize = 13.sp, lineHeight = 20.sp, color = colors.textPrimary),
                inlineCode = body.copy(fontFamily = mono, fontSize = 0.88.em),
                quote = body.copy(color = colors.textMuted, fontStyle = FontStyle.Italic),
                paragraph = body,
                ordered = body,
                bullet = body,
                list = body,
                textLink = TextLinkStyles(
                    style = SpanStyle(color = colors.accent, fontWeight = FontWeight.Medium),
                    pressedStyle = SpanStyle(color = colors.accent, background = colors.accentSoft),
                ),
                table = type.bodyMedium.copy(color = colors.textPrimary),
            ),
            padding = markdownPadding(
                block = 5.dp,
                list = 2.dp,
                listItemTop = 3.dp,
                listItemBottom = 3.dp,
                listIndent = 6.dp,
                codeBlock = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                blockQuote = PaddingValues(horizontal = 12.dp),
            ),
            dimens = markdownDimens(
                dividerThickness = 1.dp,
                codeBackgroundCornerSize = 12.dp,
                blockQuoteThickness = 3.dp,
                tableCellWidth = 148.dp,
                tableCellPadding = 12.dp,
                tableCornerSize = 12.dp,
            ),
            imageTransformer = NoImages,
            components = markdownComponents(table = { AnswerTable(it) }),
            annotator = annotator,
            extendedSpans = extendedSpans,
            success = { state, components, contentModifier ->
                val blocks = remember(state) { markdownBlocks.update(state.node, state.content, markdownState.links.value) }
                Column(contentModifier) {
                    blocks.forEach { MarkdownElement(it.node, components, it.content) }
                }
            },
        )
    }
}

/**
 * Turns citation markers into pills styled with [citationStyle], and images into their alt text.
 * Images are never loaded: an answer is built from web pages, and an image URL chosen by one
 * could carry the conversation to any host the moment the answer renders.
 */
internal fun answerAnnotator(citationStyle: TextLinkStyles): MarkdownAnnotator = markdownAnnotator { content, child ->
    if (child.type == MarkdownElementTypes.IMAGE) {
        val link = child.children.firstOrNull { it.children.isNotEmpty() }
        val alt = (link?.findChildOfType(MarkdownElementTypes.LINK_TEXT) ?: link?.findChildOfType(MarkdownElementTypes.LINK_LABEL))
            ?.getTextInNode(content)
            ?.trim('[', ']')
            ?.trim()
        if (!alt.isNullOrEmpty()) append(alt)
        return@markdownAnnotator true
    }
    if (child.type != MarkdownElementTypes.INLINE_LINK) return@markdownAnnotator false
    val destination = child.children
        .firstOrNull { it.type == MarkdownElementTypes.LINK_DESTINATION }
        ?.getTextInNode(content)
        ?.toString()
        ?: return@markdownAnnotator false
    val number = Citations.numberOf(destination) ?: return@markdownAnnotator false
    append(NNBSP)
    withLink(LinkAnnotation.Url(destination, citationStyle)) {
        append("$NNBSP$number$NNBSP")
    }
    true
}

@Composable
private fun AnswerTable(model: com.mikepenz.markdown.compose.components.MarkdownComponentModel) {
    val style = com.mikepenz.markdown.compose.LocalMarkdownTypography.current.table
    val settings = annotatorSettings()
    MarkdownTable(
        model.content,
        model.node,
        style,
        settings,
        { content, header, width, rowStyle ->
            MarkdownTableHeader(content, header, width, rowStyle, maxLines = 3, annotatorSettings = settings)
        },
        { content, row, width, rowStyle ->
            MarkdownTableRow(content, row, width, rowStyle, LocalTableRowIndex.current, maxLines = 3, annotatorSettings = settings)
        },
    )
}
