package org.example.codexdock

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.commonmark.node.*
import org.commonmark.parser.Parser
import java.net.URI

internal data class MarkdownBlock(
    val text: AnnotatedString,
    val heading: Int = 0,
    val code: Boolean = false,
    val language: String = "",
    val quote: Boolean = false,
    val rule: Boolean = false,
)

internal fun safeMarkdownUrl(value: String): Boolean = try {
    val uri = URI(value)
    uri.scheme?.lowercase() in listOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
} catch (_: Exception) { false }

internal fun markdownBlocks(source: String, linkColor: Color = Color(0xFF7ED9C4)): List<MarkdownBlock> = try {
    val root = Parser.builder().maxOpenBlockParsers(64).build().parse(source)
    MarkdownRenderer(linkColor).apply { blocks(root) }.result
} catch (_: RuntimeException) {
    listOf(MarkdownBlock(AnnotatedString(source)))
}

private class MarkdownRenderer(private val linkColor: Color) {
    val result = mutableListOf<MarkdownBlock>()
    private fun children(node: Node): Sequence<Node> = generateSequence(node.firstChild) { it.next }
    private fun checkDepth(depth: Int) { require(depth < 48) }

    fun blocks(node: Node, prefix: String = "", quote: Boolean = false, depth: Int = 0) {
        checkDepth(depth)
        when (node) {
            is FencedCodeBlock -> result.add(MarkdownBlock(AnnotatedString(node.literal), code = true, language = node.info.orEmpty().take(40), quote = quote))
            is IndentedCodeBlock -> result.add(MarkdownBlock(AnnotatedString(node.literal), code = true, quote = quote))
            is ThematicBreak -> result.add(MarkdownBlock(AnnotatedString(""), rule = true))
            is HtmlBlock -> result.add(MarkdownBlock(AnnotatedString(prefix + node.literal), quote = quote))
            is Paragraph, is Heading -> {
                val builder = AnnotatedString.Builder(prefix)
                children(node).forEach { inline(it, builder, 0) }
                result.add(MarkdownBlock(builder.toAnnotatedString(), heading = (node as? Heading)?.level ?: 0, quote = quote))
            }
            is BulletList, is OrderedList -> {
                var number = (node as? OrderedList)?.markerStartNumber ?: 1
                children(node).forEach { item ->
                    val marker = if (node is OrderedList) "${number++}. " else "• "
                    children(item).forEachIndexed { index, child ->
                        val lead = prefix + if (index == 0 && child !is ListBlock) marker else "  "
                        blocks(child, lead, quote, depth + 1)
                    }
                }
            }
            is BlockQuote -> children(node).forEach { blocks(it, prefix, true, depth + 1) }
            else -> children(node).forEach { blocks(it, prefix, quote, depth + 1) }
        }
    }

    private fun inline(node: Node, out: AnnotatedString.Builder, depth: Int) {
        checkDepth(depth)
        fun content() { children(node).forEach { inline(it, out, depth + 1) } }
        fun styled(style: SpanStyle) { out.pushStyle(style); content(); out.pop() }
        when (node) {
            is Text -> out.append(node.literal)
            is SoftLineBreak -> out.append(" ")
            is HardLineBreak -> out.append("\n")
            is StrongEmphasis -> styled(SpanStyle(fontWeight = FontWeight.Bold))
            is Emphasis -> styled(SpanStyle(fontStyle = FontStyle.Italic))
            is Code -> {
                out.pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Color.White.copy(alpha = 0.07f)))
                out.append(node.literal); out.pop()
            }
            is Link -> {
                if (safeMarkdownUrl(node.destination)) {
                    out.pushLink(LinkAnnotation.Url(node.destination, TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))))
                    content(); out.pop()
                } else {
                    content(); out.append(" (${node.destination})")
                }
            }
            // No HTML evaluation, image fetches or implicit requests while reading.
            is Image -> { out.append("[Bild: "); content(); out.append("]") }
            is HtmlInline -> out.append(node.literal)
            else -> content()
        }
    }
}
