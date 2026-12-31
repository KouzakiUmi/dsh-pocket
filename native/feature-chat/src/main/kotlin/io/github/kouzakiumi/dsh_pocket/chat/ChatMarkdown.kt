package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeAssistantStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeBulletStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeCodeBlockStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeCodeHeaderStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeHeadingStyle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertCaution
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertImportant
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertTip
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAlertWarning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatDockSpread
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCollapse
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsLineCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatMermaidChart
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatPreview
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCopied
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCopy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiUnavailablePart
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiDialectInvalid
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiInvalid
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiResend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

/** An explicit preview action. Reading or copying a fence never needs a renderer or network. */
val LocalMermaidPreview = compositionLocalOf<((String) -> Unit)?> { null }

/**
 * Caller-supplied copy for Chrome elements inside [ChatMarkdown].
 * No UI prose is hardcoded inside the renderer.
 */
data class ChatMarkdownLabels(
    val copy: String = "",
    val copied: String = "",
    val wrap: String = "",
    val unwrap: String = "",
    val formula: String = "",
    val imageFallback: String = "",
    val alertTitles: Map<MarkdownAlertKind, String> = emptyMap(),
    val strings: L10n? = null,
) {
    fun alertTitle(kind: MarkdownAlertKind): String = alertTitles[kind] ?: kind.name

    companion object {
        fun fromL10n(
            l10n: L10n,
            wrap: String = "",
            unwrap: String = "",
            formula: String = "",
            imageFallback: String = l10n.chatImage,
            alertTitles: Map<MarkdownAlertKind, String> = mapOf(
                MarkdownAlertKind.NOTE to l10n.chatAlertNote,
                MarkdownAlertKind.TIP to l10n.chatAlertTip,
                MarkdownAlertKind.IMPORTANT to l10n.chatAlertImportant,
                MarkdownAlertKind.WARNING to l10n.chatAlertWarning,
                MarkdownAlertKind.CAUTION to l10n.chatAlertCaution,
            ),
        ): ChatMarkdownLabels = ChatMarkdownLabels(
            copy = l10n.commonCopy,
            copied = l10n.commonCopied,
            wrap = wrap,
            unwrap = unwrap,
            formula = formula,
            imageFallback = imageFallback,
            alertTitles = alertTitles,
            strings = l10n,
        )
    }
}

/**
 * Pure Jetpack Compose rich Markdown renderer styled with [DshThemeTokens].
 *
 * - Zero `PlatformView` / `AndroidView` / `WebView`.
 * - Short messages parse synchronously to avoid first-frame flicker; long messages
 *   (`>= ChatMarkdownParser.ASYNC_PARSE_THRESHOLD`) parse on [Dispatchers.Default] while
 *   rendering safe plain chunks immediately so the main thread stays responsive.
 * - Supports safe text selection, clickable allowlisted links, code blocks with copy/wrap,
 *   synchronized horizontal-scroll tables across split bands, GitHub-style alerts,
 *   native Compose display/inline math, and Coil 3 images.
 */
@Composable
fun ChatMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    onLink: (String) -> Unit = {},
    onImage: (String) -> Unit = {},
    labels: ChatMarkdownLabels = ChatMarkdownLabels(),
    selectable: Boolean = true,
    secondary: Boolean = false,
    useReadingFont: Boolean = false,
    visualStrings: L10n? = null,
    workspaceImage: ((String) -> ChatPictureSource?)? = null,
    onVisualDraft: ((String) -> Unit)? = null,
) {
    if (text.isEmpty()) return

    val currentOnLink by rememberUpdatedState(onLink)
    val currentOnImage by rememberUpdatedState(onImage)

    val repairViews = visualStrings != null && text.length <= ChatMarkdownParser.MAX_INPUT_CHARS
    fun parse() = ChatMarkdownParser.parse(if (repairViews) fenceBareVisualReplies(text) else text)
    val timeline = LocalTimelineMarkdown.current
    val parsed = if (timeline != null && text.length <= MaxTimelineMessageChars) {
        timelineMarkdown(text, repairViews, timeline)
    } else if (text.length < ChatMarkdownParser.ASYNC_PARSE_THRESHOLD) {
        remember(text, repairViews) { parse() }
    } else {
        val initial = remember(text) {
            val safe = if (text.length > ChatMarkdownParser.MAX_INPUT_CHARS) {
                val end = if (Character.isHighSurrogate(text[ChatMarkdownParser.MAX_INPUT_CHARS - 1])) {
                    ChatMarkdownParser.MAX_INPUT_CHARS - 1
                } else {
                    ChatMarkdownParser.MAX_INPUT_CHARS
                }
                text.substring(0, end)
            } else {
                text
            }
            ParsedMarkdown(
                blocks = ChatMarkdownParser.splitSafeChunks(safe).map { MarkdownBlock.PlainChunk(it) },
                truncated = text.length > ChatMarkdownParser.MAX_INPUT_CHARS,
            )
        }
        // A changed answer must not retain the previous card while its parse is pending.
        key(text, repairViews) {
            val state by produceState(initialValue = initial) {
                value = withContext(Dispatchers.Default) { parse() }
            }
            state
        }
    }

    val tableScrollStates = remember {
        mutableStateMapOf<Int, ScrollState>()
    }
    val open = LocalChatPictures.current ?: rememberPictureOpener(text, null, visualStrings ?: labels.strings)
    val pictures = remember(parsed.blocks, workspaceImage) { markdownWorkspacePictures(parsed.blocks, workspaceImage) }

    val content: @Composable () -> Unit = {
        MarkdownBlockList(
            blocks = pictures.blocks,
            modifier = modifier.fillMaxWidth(),
            onLink = { currentOnLink(it) },
            onImage = { selected, menu ->
                val images = markdownPictures(pictures.blocks, pictures.files)
                val index = images.indexOfFirst { it === selected }
                if (index >= 0) {
                    if (!menu && selected.url !in pictures.files) currentOnImage(selected.url)
                    open(ChatPictureSelection(images.map { picture ->
                        pictures.files[picture.url] ?: ChatPictureSource(picture.alt.ifBlank { labels.imageFallback }) {
                            checkNotNull(decodeDataImageBytes(picture.url))
                        }
                    }, index, menu))
                }
            },
            labels = labels,
            secondary = secondary,
            useReadingFont = useReadingFont,
            visualStrings = visualStrings,
            onVisualDraft = onVisualDraft,
            tableScrollStateFor = { groupId ->
                tableScrollStates.getOrPut(groupId) { ScrollState(0) }
            },
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalMarkdownPictures provides pictures.files) {
        if (selectable) MessageSelection(content = content) else content()
    }
}

/** Only this reply's own raster and authenticated sources. Web images stay explicit links. */
internal fun markdownPictures(
    blocks: List<MarkdownBlock>, files: Map<String, ChatPictureSource> = emptyMap(),
): List<MarkdownBlock.Image> = buildList {
    fun collect(children: List<MarkdownBlock>) {
        for (block in children) when (block) {
            is MarkdownBlock.Image -> if (block.url in files || block.safe && block.url.startsWith("data:", ignoreCase = true) &&
                ChatMarkdownParser.isSafeImageUrl(block.url)) add(block)
            is MarkdownBlock.BlockQuote -> collect(block.blocks)
            is MarkdownBlock.Alert -> collect(block.blocks)
            is MarkdownBlock.ListBlock -> block.items.forEach { collect(it.blocks) }
            else -> Unit
        }
    }
    collect(blocks)
}

@Composable
private fun MarkdownBlockList(
    blocks: List<MarkdownBlock>,
    modifier: Modifier = Modifier,
    onLink: (String) -> Unit,
    onImage: (MarkdownBlock.Image, Boolean) -> Unit,
    labels: ChatMarkdownLabels,
    secondary: Boolean,
    useReadingFont: Boolean,
    tableScrollStateFor: (Int) -> ScrollState,
    visualStrings: L10n? = null,
    onVisualDraft: ((String) -> Unit)? = null,
) {
    val style = DshThemeTokens.style
    val colors = DshThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val baseBody = if (secondary) {
        MaterialTheme.typography.bodyMedium.copy(color = colors.textTertiary)
    } else {
        val body = MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current)
        if (useReadingFont) style.readingTextStyle(body) else body
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        var cardCount = 0
        for (block in blocks) {
            when (block) {
                is MarkdownBlock.Heading -> {
                    val rawSize = when (block.level) {
                        1 -> 22f
                        2 -> 19f
                        3 -> 17f
                        4 -> 15.5f
                        else -> 14.5f
                    }
                    val variant = style.components.headingStyle
                    val headingSize = if (secondary) rawSize * 0.92f else rawSize
                    val headingBase = MaterialTheme.typography.titleMedium.copy(
                        fontSize = headingSize.sp,
                        lineHeight = (headingSize * 1.35f).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (secondary) colors.textTertiary else (
                            style.heading ?: if (variant == ThemeHeadingStyle.accent) scheme.primary else baseBody.color
                        ),
                    )
                    val headingStyle = style.headingTextStyle(headingBase)
                    val decoration = when {
                        secondary -> Modifier
                        variant == ThemeHeadingStyle.underline && block.level <= 2 -> Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawLine(scheme.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                            }
                            .padding(bottom = 4.dp)
                        variant == ThemeHeadingStyle.marker -> Modifier
                            .drawBehind {
                                val w = 3.dp.toPx()
                                drawLine(style.rule ?: scheme.primary, Offset(w / 2f, 0f), Offset(w / 2f, size.height), w)
                            }
                            .padding(start = 11.dp)
                        else -> Modifier
                    }
                    Text(
                        text = buildInlineAnnotatedString(block.inlines, headingStyle, onLink),
                        style = headingStyle,
                        modifier = Modifier.padding(top = if (block.level <= 2) DshSpace.xs else 0.dp).then(decoration),
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotatedString(block.inlines, baseBody, onLink),
                        style = baseBody,
                    )
                }

                is MarkdownBlock.PlainChunk -> {
                    Text(text = block.text, style = baseBody)
                }

                is MarkdownBlock.CodeBlock -> {
                    val withinLimit = visualStrings != null && block.language == "dsh-ui" && cardCount++ < 2
                    val card = if (withinLimit) {
                        remember(block) { parseVisualReply(block) }
                    } else null
                    val appStrings = visualStrings ?: labels.strings?.takeIf { LocalAppStreaming.current && !block.closed }
                    val summary = if (visualStrings != null && block.closed && block.language == "action-card") {
                        remember(block.code) { actionCardFenceSummary(block.code) }
                    } else null
                    if (summary != null) {
                        Text(summary, style = baseBody)
                    } else if (appStrings != null && block.language in listOf("dsh-app", "html", "htm")) {
                        key(block.code) {
                            ChatAppCard(block, appStrings, block.language != "dsh-app", onVisualDraft, onLink) {
                                MarkdownCodeBlock(block, labels)
                            }
                        }
                    } else if (card != null && visualStrings != null) {
                        key(block.code) {
                            VisualReplyCard(card, visualStrings, onVisualDraft) { MarkdownCodeBlock(block, labels) }
                        }
                    } else {
                        if (block.closed && visualStrings != null && block.language == "dsh-ui") {
                            val prompt = if (withinLimit) remember(block.code, visualStrings) {
                                visualRepairPrompt(block.code, visualStrings)
                            } else null
                            val hint = when {
                                !withinLimit -> visualStrings.viewUiUnavailablePart
                                prompt == null -> visualStrings.viewUiDialectInvalid
                                else -> visualStrings.viewUiInvalid
                            }
                            Text(hint, style = MaterialTheme.typography.labelMedium,
                                color = colors.textTertiary)
                            if (prompt != null && LocalVisualRepair.current && onVisualDraft != null) {
                                TextButton(onClick = { onVisualDraft(prompt) }, modifier = Modifier.testTag("dsh-ui-resend")) {
                                    Text(visualStrings.viewUiResend)
                                }
                            }
                        }
                        MarkdownCodeBlock(block, labels)
                    }
                }

                is MarkdownBlock.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(DshShapeTokens.cornerShape(style.scaleRadius(2f), style = style.shapes.cornerStyle))
                                .background(style.rule ?: scheme.outlineVariant),
                        )
                        Spacer(modifier = Modifier.width(DshSpace.md))
                        MarkdownBlockList(
                            blocks = block.blocks,
                            modifier = Modifier.weight(1f),
                            onLink = onLink,
                            onImage = onImage,
                            labels = labels,
                            secondary = true,
                            useReadingFont = useReadingFont,
                            tableScrollStateFor = tableScrollStateFor,
                        )
                    }
                }

                is MarkdownBlock.Alert -> {
                    MarkdownAlertBlock(
                        alert = block,
                        onLink = onLink,
                        onImage = onImage,
                        labels = labels,
                        useReadingFont = useReadingFont,
                        tableScrollStateFor = tableScrollStateFor,
                    )
                }

                is MarkdownBlock.ListBlock -> {
                    val bullet = if (!secondary && !block.ordered) style.components.bulletStyle else ThemeBulletStyle.dot
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (item in block.items) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (!block.ordered && item.checked == null) {
                                    MarkdownBulletMark(
                                        bullet = bullet,
                                        color = colors.textTertiary,
                                        body = baseBody,
                                    )
                                } else {
                                    val leading = when (item.checked) {
                                        true -> "☑"
                                        false -> "☐"
                                        null -> item.marker
                                    }
                                    Text(
                                        text = leading,
                                        style = baseBody.copy(
                                            color = if (item.checked == true) scheme.primary else colors.textTertiary,
                                            fontWeight = if (block.ordered) FontWeight.Medium else FontWeight.Normal,
                                        ),
                                        modifier = Modifier.widthIn(min = 22.dp).padding(end = 6.dp),
                                    )
                                }
                                MarkdownBlockList(
                                    blocks = item.blocks,
                                    modifier = Modifier.weight(1f),
                                    onLink = onLink,
                                    onImage = onImage,
                                    labels = labels,
                                    secondary = secondary,
                                    useReadingFont = useReadingFont,
                                    tableScrollStateFor = tableScrollStateFor,
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.Table -> {
                    MarkdownTableBlock(
                        table = block,
                        scrollState = tableScrollStateFor(block.groupId),
                        bodyStyle = baseBody,
                        onLink = onLink,
                    )
                }

                is MarkdownBlock.DisplayMath -> {
                    ChatMarkdownDisplayMath(
                        tex = block.tex,
                        formulaLabelPrefix = labels.formula,
                        modifier = Modifier.testTag("markdown_math"),
                    )
                }

                is MarkdownBlock.Image -> {
                    MarkdownImageBlock(
                        alt = block.alt,
                        url = block.url,
                        safe = block.safe,
                        fallbackLabel = labels.imageFallback,
                        strings = labels.strings,
                        onLink = onLink,
                        onImage = { onImage(block, false) },
                        onHold = if (labels.strings != null && LocalVisualImageActions.current != null)
                            ({ onImage(block, true) }) else null,
                    )
                }

                MarkdownBlock.ThematicBreak -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = DshSpace.xs),
                        thickness = style.borderWidth,
                        color = style.rule ?: scheme.outlineVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun buildInlineAnnotatedString(
    inlines: List<MarkdownInline>,
    baseStyle: TextStyle,
    onLink: (String) -> Unit,
): AnnotatedString {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val dark = DshThemeTokens.isDark
    val scheme = MaterialTheme.colorScheme
    val linkColor = style.link ?: scheme.primary
    val customInlineCodeBg = style.inlineCodeBg
    val customInlineCodeFg = style.inlineCodeFg
    val inlineCodeBg = when {
        !surfaces.hasWallpaper -> customInlineCodeBg ?: colors.codeWellBg
        customInlineCodeBg != null -> customInlineCodeBg.copy(alpha = customInlineCodeBg.alpha * 0.36f)
        dark -> Color.White.copy(alpha = 0.07f)
        else -> scheme.onSurface.copy(alpha = 0.065f)
    }
    val inlineCodeFg = customInlineCodeFg ?: colors.codeWellFg
    val currentOnLink by rememberUpdatedState(onLink)
    val codeStyle = style.codeTextStyle(
        TextStyle(
            fontSize = ((if (baseStyle.fontSize.value.isFinite()) baseStyle.fontSize.value else 16f) * 0.9f).sp,
            color = inlineCodeFg,
            background = inlineCodeBg,
        ),
        applyScale = true,
    ).toSpanStyle()

    return remember(inlines, linkColor, inlineCodeBg, inlineCodeFg, codeStyle) {
        buildAnnotatedString {
            appendInlines(
                inlines = inlines,
                linkColor = linkColor,
                codeStyle = codeStyle,
                onLink = { currentOnLink(it) },
            )
        }
    }
}

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<MarkdownInline>,
    linkColor: Color,
    codeStyle: SpanStyle,
    onLink: (String) -> Unit,
) {
    for (inline in inlines) {
        when (inline) {
            is MarkdownInline.Text -> append(inline.text)
            MarkdownInline.LineBreak -> append('\n')
            is MarkdownInline.Strong -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                appendInlines(inline.children, linkColor, codeStyle, onLink)
            }
            is MarkdownInline.Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                appendInlines(inline.children, linkColor, codeStyle, onLink)
            }
            is MarkdownInline.Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                appendInlines(inline.children, linkColor, codeStyle, onLink)
            }
            is MarkdownInline.Code -> withStyle(codeStyle) {
                append(' ')
                append(inline.code)
                append(' ')
            }
            is MarkdownInline.InlineMath -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(ChatMarkdownMath.formatReadable(inline.tex))
            }
            is MarkdownInline.InlineImage -> {
                if (inline.alt.isNotBlank()) append(inline.alt)
            }
            is MarkdownInline.Link -> {
                if (inline.safe) {
                    val destination = inline.url
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = destination,
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ),
                            linkInteractionListener = { onLink(destination) },
                        ),
                    ) {
                        appendInlines(inline.label, linkColor, codeStyle, onLink)
                    }
                } else {
                    appendInlines(inline.label, linkColor, codeStyle, onLink)
                }
            }
        }
    }
}

private const val CODE_PREVIEW_LINES = 5
private const val CODE_AUTO_PREVIEW_THRESHOLD = 32

private enum class CodeDisclosure { Preview, Open, Closed }

@Composable
internal fun MarkdownCodeBlock(
    block: MarkdownBlock.CodeBlock,
    labels: ChatMarkdownLabels,
    firstLine: Int? = null,
) {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    // Decide once. Growing or closing a live fence must not fold content under the reader.
    val lineCount = remember(block.code) {
        block.code.count { it == '\n' } + if (block.code.endsWith('\n')) 0 else 1
    }
    var disclosure by rememberSaveable(block.language, firstLine) {
        mutableStateOf(if (block.closed && lineCount > CODE_AUTO_PREVIEW_THRESHOLD) {
            CodeDisclosure.Preview
        } else CodeDisclosure.Open)
    }
    val expanded = disclosure == CodeDisclosure.Open
    val displayedCode = remember(block.code, disclosure) {
        when (disclosure) {
            CodeDisclosure.Open -> block.code
            CodeDisclosure.Closed -> ""
            CodeDisclosure.Preview -> block.code.lineSequence().take(CODE_PREVIEW_LINES).joinToString("\n")
        }
    }
    var wrap by rememberSaveable { mutableStateOf(false) }
    var copies by remember(block.code) { mutableIntStateOf(0) }
    val copied = copies > 0
    if (copied) LaunchedEffect(copies) {
        delay(1200)
        copies = 0
    }
    val diff = block.language.equals("diff", true) || block.language.equals("patch", true)
    val feedback = LocalDshFeedback.current
    val preview = LocalMermaidPreview.current?.takeIf { block.closed && block.isMermaid && labels.strings != null }
    val codeTextStyle = style.codeTextStyle(
        TextStyle(
            fontSize = 13.sp,
            lineHeight = 19.5.sp,
            color = colors.codeWellFg,
        ),
    )
    val stream = remember { CodeStreamHighlight() }
    val syntaxDark = DshThemeTokens.isDark
    var cooldownTick by remember { mutableIntStateOf(0) }
    val highlighted = if (diff) AnnotatedString("") else {
        // Read the tick so cooldown settlement recomposes; prefix reuse happens synchronously in render.
        cooldownTick
        stream.render(
            displayedCode, block.language, style.syntax, syntaxDark, block.closed,
            System.nanoTime() / 1_000_000L,
        )
    }
    // A growing fence keeps a single settlement job until the active deadline changes.
    LaunchedEffect(stream, stream.cooldownUntilMs, diff) {
        if (diff || stream.cooldownUntilMs == 0L) return@LaunchedEffect
        while (true) {
            val remaining = stream.remainingCooldownMs(System.nanoTime() / 1_000_000L)
            if (remaining <= 0L) break
            delay(remaining)
        }
        // The first frame can itself have taken longer than the cooldown.
        if (stream.flushDue(System.nanoTime() / 1_000_000L)) cooldownTick++
    }

    val surfaces = DshThemeTokens.surfaces
    val scheme = MaterialTheme.colorScheme
    val codeStyle = style.components.codeBlockStyle
    val framed = style.pack != null && style.components.assistantStyle in setOf(
        ThemeAssistantStyle.card,
        ThemeAssistantStyle.quote,
        ThemeAssistantStyle.glass,
    )
    // A code panel is often inside an already shaded answer. Keep the header a
    // separator, not a second opaque coat over the body.
    val codeOpacity = when {
        !surfaces.hasWallpaper -> 1f
        !surfaces.wallpaperGuarded || surfaces.wallpaperMoving -> .62f
        framed || style.components.assistantStyle == ThemeAssistantStyle.leftRule -> .38f
        else -> .48f
    }
    val wellBg = colors.codeWellBg.copy(alpha = colors.codeWellBg.alpha * codeOpacity)
    val wellBorder = if (surfaces.hasWallpaper) colors.codeWellBorder.copy(alpha = 0.55f) else colors.codeWellBorder
    val boxFill = when (codeStyle) {
        ThemeCodeBlockStyle.well -> wellBg
        ThemeCodeBlockStyle.outlined -> if (framed || surfaces.hasWallpaper) wellBg else scheme.surface.copy(alpha = 0.72f)
        ThemeCodeBlockStyle.card -> surfaces.card.effectiveFill(surfaces.blurEnabled)
    }
    val headerFill = when {
        style.components.codeHeaderStyle == ThemeCodeHeaderStyle.plain -> Color.Transparent
        surfaces.hasWallpaper -> colors.codeWellHeader.copy(alpha = colors.codeWellHeader.alpha * .20f)
        codeStyle == ThemeCodeBlockStyle.well -> colors.codeWellHeader
        codeStyle == ThemeCodeBlockStyle.outlined -> colors.codeWellHeader.copy(alpha = 0.45f)
        else -> colors.codeWellHeader.copy(alpha = 0.70f)
    }
    val boxBorderColor = if (codeStyle == ThemeCodeBlockStyle.outlined) scheme.outlineVariant else wellBorder
    val boxBorderWidth = if (style.pack == null) 0.5.dp else if (codeStyle == ThemeCodeBlockStyle.outlined) {
        style.borderWidth.value.coerceIn(1f, 2f).dp
    } else {
        style.borderWidth.value.coerceIn(0.5f, 2f).dp
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("markdown_code_block"),
        shape = DshShapeTokens.cornerShape(style.codeRadius, style = style.shapes.cornerStyle),
        color = boxFill,
        border = BorderStroke(boxBorderWidth, boxBorderColor),
        tonalElevation = 0.dp,
    ) {
        TimelinePinnedBlock(expanded, Modifier.fillMaxWidth(), header = {
            val beforeToggle = rememberTimelineBlockToggle()
            val toggleLabel = if (expanded) labels.strings?.commonCollapse else labels.strings?.chatDockSpread
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerFill)
                    .heightIn(min = 40.dp)
                    .testTag("markdown_code_header")
                    .padding(end = DshSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 40.dp).testTag("markdown_code_toggle")
                        .clickable(role = Role.Button, onClickLabel = toggleLabel) {
                            feedback.emit(DshBeat.Tick)
                            beforeToggle(expanded)
                            disclosure = if (expanded) CodeDisclosure.Closed else CodeDisclosure.Open
                        }.padding(start = DshSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(DshIcons.ChevronRight, toggleLabel, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
                        tint = colors.textTertiary)
                    if (block.isMermaid) ChatGlyph(0xe09c, size = 14, color = colors.textTertiary)
                    Text(
                        text = if (block.isMermaid) labels.strings?.chatMermaidChart ?: block.language
                            else block.language.ifBlank { "text" },
                        style = codeTextStyle.copy(fontSize = 12.sp, color = colors.textTertiary),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!expanded && labels.strings != null) {
                        Text(labels.strings.pluginsLineCount(lineCount.toLong()), color = colors.textTertiary,
                            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (preview != null) {
                    TextButton(onClick = { preview(block.code) }, shape = style.pillShape(36f),
                        modifier = Modifier.testTag("markdown_mermaid_preview")) {
                        ChatGlyph(0xe02e, size = 18, color = colors.textTertiary)
                        Text(checkNotNull(labels.strings).chatPreview, Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                    }
                } else if (disclosure != CodeDisclosure.Closed) IconButton(
                    onClick = {
                        feedback.emit(DshBeat.Tap)
                        wrap = !wrap
                    },
                    modifier = Modifier.size(36.dp).clip(style.pillShape(36f)).testTag("markdown_code_wrap"),
                ) {
                    Icon(
                        imageVector = MarkdownIcons.WrapText,
                        contentDescription = (if (wrap) labels.unwrap else labels.wrap).ifEmpty { null },
                        tint = if (wrap) MaterialTheme.colorScheme.primary else colors.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                val copyLabel = if (copied) labels.copied else labels.copy
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(block.code))
                        feedback.emit(DshBeat.Tap)
                        copies++
                    },
                    shape = style.pillShape(36f),
                    modifier = Modifier.testTag("markdown_code_copy"),
                ) {
                    Icon(
                        imageVector = if (copied) MarkdownIcons.Check else MarkdownIcons.Copy,
                        contentDescription = copyLabel.ifEmpty { null },
                        tint = if (copied) colors.success else colors.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    if (copyLabel.isNotEmpty()) Text(copyLabel, Modifier.padding(start = 4.dp),
                        color = if (copied) colors.success else colors.textTertiary,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }, body = {
            if (disclosure == CodeDisclosure.Closed) return@TimelinePinnedBlock
            val codeModifier = if (wrap) {
                Modifier.fillMaxWidth().padding(DshSpace.md)
            } else {
                Modifier
                    .fillMaxWidth()
                    .preferHorizontalChild().horizontalScroll(rememberScrollState())
                    .padding(DshSpace.md)
            }
            if (diff) ChatCodeDiff(displayedCode, wrap, codeTextStyle) else {
                // Add the source positions after highlighting. Copy still gets block.code,
                // and a wrapped continuation never acquires an extra line number.
                val lines = remember(highlighted, firstLine, colors.lineNumberFg) {
                    if (firstLine == null) highlighted
                    else numberedCode(highlighted, firstLine, colors.lineNumberFg)
                }
                Text(
                    text = lines, style = codeTextStyle, softWrap = wrap,
                    modifier = if (firstLine == null) codeModifier else codeModifier.testTag("markdown_numbered_code"),
                )
            }
        })
    }
}

internal fun numberedCode(code: AnnotatedString, first: Int, ink: Color): AnnotatedString = buildAnnotatedString {
    val width = (first + code.text.count { it == '\n' }).toString().length
    val number = SpanStyle(color = ink)
    var start = 0
    var line = first
    for (end in 0..code.length) {
        if (end < code.length && code[end] != '\n') continue
        if (start != 0) append('\n')
        withStyle(number) { append((line++).toString().padStart(width) + "  ") }
        append(code, start, end)
        start = end + 1
    }
}

@Composable
private fun MarkdownAlertBlock(
    alert: MarkdownBlock.Alert,
    onLink: (String) -> Unit,
    onImage: (MarkdownBlock.Image, Boolean) -> Unit,
    labels: ChatMarkdownLabels,
    useReadingFont: Boolean,
    tableScrollStateFor: (Int) -> ScrollState,
) {
    val colors = DshThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val (tone, fill, icon) = when (alert.kind) {
        MarkdownAlertKind.NOTE -> Triple(colors.info, colors.infoContainer.copy(alpha = 0.55f), MarkdownIcons.Info)
        MarkdownAlertKind.TIP -> Triple(colors.success, colors.successContainer.copy(alpha = 0.55f), MarkdownIcons.Tip)
        MarkdownAlertKind.IMPORTANT -> Triple(
            scheme.tertiary,
            scheme.tertiaryContainer.copy(alpha = 0.55f),
            MarkdownIcons.Important,
        )
        MarkdownAlertKind.WARNING -> Triple(
            colors.warning,
            colors.warningContainer.copy(alpha = 0.55f),
            MarkdownIcons.Warning,
        )
        MarkdownAlertKind.CAUTION -> Triple(
            colors.danger,
            colors.dangerContainer.copy(alpha = 0.55f),
            MarkdownIcons.Caution,
        )
    }

    val style = DshThemeTokens.style
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("markdown_alert_${alert.kind.name}"),
        shape = DshShapeTokens.cornerShape(style.scaleRadius(DshShapeTokens.sm.value), style = style.shapes.cornerStyle),
        color = fill,
        tonalElevation = 0.dp,
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(tone),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tone,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = labels.alertTitle(alert.kind),
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = tone,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                if (alert.blocks.isNotEmpty()) {
                    MarkdownBlockList(
                        blocks = alert.blocks,
                        onLink = onLink,
                        onImage = onImage,
                        labels = labels,
                        secondary = false,
                        useReadingFont = useReadingFont,
                        tableScrollStateFor = tableScrollStateFor,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableBlock(
    table: MarkdownBlock.Table,
    scrollState: ScrollState,
    bodyStyle: TextStyle,
    onLink: (String) -> Unit,
) {
    val fills = LocalChatPreferences.current.tableTint.tableFills()
    val scheme = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val colCount = table.alignments.size
    if (colCount == 0) return
    val minTableWidth = 148.dp * colCount
    val borderWidth = style.borderWidth.coerceAtLeast(0.5.dp)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DshShapeTokens.cornerShape(style.scaleRadius(DshShapeTokens.sm.value), style = style.shapes.cornerStyle),
        color = Color.Transparent,
        border = BorderStroke(borderWidth, scheme.outlineVariant),
        tonalElevation = 0.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().preferHorizontalChild().horizontalScroll(scrollState)
                // horizontalScroll preserves the viewport as minWidth but removes maxWidth.
                // Fix the inner width once for all rows, including intrinsically sized quotes.
                .layout { measurable, constraints ->
                    val width = constraints.constrainWidth(minTableWidth.roundToPx())
                    val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                }
                .testTag("markdown_table_scroll_${table.groupId}"),
        ) {
            if (table.showHeader) {
                MarkdownTableRow(table.header, table.alignments, fills.header,
                    bodyStyle.copy(fontWeight = FontWeight.SemiBold), onLink)
                HorizontalDivider(thickness = borderWidth, color = scheme.outlineVariant)
            }
            for ((rowIndex, row) in table.rows.withIndex()) {
                val fill = if (rowIndex % 2 == 1) fills.stripe else Color.Transparent
                MarkdownTableRow(row, table.alignments, fill, bodyStyle, onLink)
                if (rowIndex < table.rows.lastIndex) {
                    HorizontalDivider(thickness = borderWidth, color = scheme.outlineVariant.copy(alpha = 0.7f))
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableRow(
    cells: List<List<MarkdownInline>>,
    alignments: List<TableAlign>,
    fill: Color,
    style: TextStyle,
    onLink: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth().background(fill)) {
        for (col in alignments.indices) {
            val cellStyle = style.copy(textAlign = alignments[col].toTextAlign())
            Text(
                text = buildInlineAnnotatedString(cells[col], cellStyle, onLink),
                style = cellStyle,
                modifier = Modifier.weight(1f).padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
            )
        }
    }
}

private fun TableAlign.toTextAlign(): TextAlign = when (this) {
    TableAlign.START -> TextAlign.Start
    TableAlign.CENTER -> TextAlign.Center
    TableAlign.END -> TextAlign.End
}

@Composable
private fun MarkdownImageBlock(
    alt: String,
    url: String,
    safe: Boolean,
    fallbackLabel: String,
    strings: L10n?,
    onLink: (String) -> Unit,
    onImage: () -> Unit,
    onHold: (() -> Unit)?,
) {
    val style = DshThemeTokens.style
    val colors = DshThemeTokens.colors
    val description = alt.ifBlank { fallbackLabel }
    val source = LocalMarkdownPictures.current[url]
    if (source != null) {
        MarkdownWorkspaceImage(source, alt, strings, onImage, onHold)
        return
    }
    val surfaces = DshThemeTokens.surfaces
    val link = safe && !url.startsWith("data:", ignoreCase = true)
    if (!safe || link) {
        Surface(
            modifier = Modifier.fillMaxWidth().then(
                if (link) Modifier.testTag("markdown_image_link").clickable { onLink(url) }
                else Modifier.testTag("markdown_image_blocked"),
            ),
            shape = style.cardShape(),
            color = if (surfaces.hasWallpaper) colors.codeWellBg.copy(alpha = 0.72f) else colors.codeWellBg,
            border = BorderStroke(style.borderWidth, if (surfaces.hasWallpaper) colors.codeWellBorder.copy(alpha = 0.55f) else colors.codeWellBorder),
            tonalElevation = 0.dp,
        ) {
            Text(
                text = if (link) alt.ifBlank { url } else description,
                style = MaterialTheme.typography.bodySmall,
                color = if (link) style.link ?: MaterialTheme.colorScheme.primary else colors.textTertiary,
                textDecoration = if (link) TextDecoration.Underline else null,
                modifier = Modifier.padding(DshSpace.md),
            )
        }
        return
    }

    // Reserve the same box while decoding. Returning to an evicted row must not
    // shrink all of its images to a single text line until the loader catches up.
    key(url) {
        val bytes by produceState<ByteArray?>(null) {
            value = withContext(Dispatchers.Default) { decodeDataImageBytes(url) }
        }
        val image = bytes
        Box(Modifier.markdownPictureFrame(360.dp), contentAlignment = Alignment.Center) {
            if (image == null) {
                Text(description, color = colors.textTertiary, modifier = Modifier.padding(DshSpace.md))
            } else {
                AsyncImage(
                    model = image,
                    contentDescription = description,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.matchParentSize().clip(style.cardShape())
                        .testTag("markdown_image")
                        .combinedClickable(onClick = onImage, onLongClick = onHold),
                )
            }
        }
    }
}

private fun decodeDataImageBytes(dataUrl: String): ByteArray? {
    val comma = dataUrl.indexOf(',')
    if (comma < 0 || comma + 1 >= dataUrl.length) return null
    return try {
        Base64.getDecoder().decode(dataUrl.substring(comma + 1))
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal object MarkdownIcons {
    val Copy: ImageVector by lazy {
        vectorIcon("MdCopy") {
            moveTo(9f, 9f); lineTo(20f, 9f); lineTo(20f, 20f); lineTo(9f, 20f); close()
            moveTo(5f, 15f); lineTo(4f, 15f); lineTo(4f, 4f); lineTo(15f, 4f); lineTo(15f, 5f)
        }
    }

    val Check: ImageVector by lazy {
        vectorIcon("MdCheck") {
            moveTo(5f, 13f); lineTo(9f, 17f); lineTo(19f, 7f)
        }
    }

    val WrapText: ImageVector by lazy {
        vectorIcon("MdWrap") {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(4f, 12f); lineTo(17f, 12f)
            curveTo(20f, 12f, 20f, 17f, 17f, 17f); lineTo(13f, 17f)
            moveTo(15f, 15f); lineTo(13f, 17f); lineTo(15f, 19f)
            moveTo(4f, 17f); lineTo(9f, 17f)
        }
    }

    val Info: ImageVector by lazy {
        vectorIcon("MdInfo") {
            moveTo(12f, 3f); arcTo(9f, 9f, 0f, true, true, 11.99f, 3f); close()
            moveTo(12f, 11f); lineTo(12f, 16f)
            moveTo(12f, 8f); lineTo(12f, 8.2f)
        }
    }

    val Tip: ImageVector by lazy {
        vectorIcon("MdTip") {
            moveTo(9f, 18f); lineTo(15f, 18f)
            moveTo(10f, 21f); lineTo(14f, 21f)
            moveTo(12f, 3f); curveTo(8f, 3f, 6f, 6f, 6f, 9f)
            curveTo(6f, 12f, 8f, 13f, 9f, 15f); lineTo(15f, 15f)
            curveTo(16f, 13f, 18f, 12f, 18f, 9f); curveTo(18f, 6f, 16f, 3f, 12f, 3f); close()
        }
    }

    val Important: ImageVector by lazy {
        vectorIcon("MdImportant") {
            moveTo(12f, 4f); lineTo(20f, 12f); lineTo(12f, 20f); lineTo(4f, 12f); close()
            moveTo(12f, 9f); lineTo(12f, 13f)
            moveTo(12f, 15.8f); lineTo(12f, 16f)
        }
    }

    val Warning: ImageVector by lazy {
        vectorIcon("MdWarning") {
            moveTo(12f, 4f); lineTo(21f, 19f); lineTo(3f, 19f); close()
            moveTo(12f, 10f); lineTo(12f, 14f)
            moveTo(12f, 16.8f); lineTo(12f, 17f)
        }
    }

    val Caution: ImageVector by lazy {
        vectorIcon("MdCaution") {
            moveTo(8f, 3f); lineTo(16f, 3f); lineTo(21f, 8f); lineTo(21f, 16f)
            lineTo(16f, 21f); lineTo(8f, 21f); lineTo(3f, 16f); lineTo(3f, 8f); close()
            moveTo(12f, 8f); lineTo(12f, 13f)
            moveTo(12f, 16f); lineTo(12f, 16.2f)
        }
    }

    private fun vectorIcon(name: String, body: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = body,
            )
        }.build()
}

@Composable
private fun MarkdownBulletMark(bullet: ThemeBulletStyle, color: Color, body: TextStyle) {
    val density = LocalDensity.current
    val fontSize = with(density) { body.fontSize.toDp() }
    val lineHeight = with(density) { body.lineHeight.toDp() }
    val gutter = (fontSize * 0.6f).coerceAtLeast(16.dp)
    Canvas(Modifier.padding(end = 6.dp).width(gutter).height(lineHeight)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = (fontSize * 0.14f).toPx().coerceAtLeast(2f)
        when (bullet) {
            ThemeBulletStyle.dot -> drawCircle(color = color, radius = radius, center = Offset(cx, cy))
            ThemeBulletStyle.square -> drawRect(
                color = color,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
            )
            ThemeBulletStyle.diamond -> {
                val d = radius * 1.3f
                val diamond = Path().apply {
                    moveTo(cx, cy - d)
                    lineTo(cx + d, cy)
                    lineTo(cx, cy + d)
                    lineTo(cx - d, cy)
                    close()
                }
                drawPath(diamond, color = color)
            }
            ThemeBulletStyle.dash -> {
                val half = (fontSize * 0.2f).toPx()
                drawLine(color = color, start = Offset(cx - half, cy), end = Offset(cx + half, cy),
                    strokeWidth = (fontSize * 0.09f).toPx().coerceAtLeast(1.5f), cap = StrokeCap.Round)
            }
            ThemeBulletStyle.arrow -> {
                val w = (fontSize * 0.1f).toPx()
                val h = (fontSize * 0.2f).toPx()
                val chevron = Path().apply {
                    moveTo(cx - w, cy - h)
                    lineTo(cx + w, cy)
                    lineTo(cx - w, cy + h)
                }
                drawPath(chevron, color = color, style = Stroke(
                    width = (fontSize * 0.09f).toPx().coerceAtLeast(1.5f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ))
            }
        }
    }
}

// Text supplied by a model is only a preview. Controls require a host projection.
internal fun actionCardFenceSummary(source: String): String? {
    if (source.length > 32768) return null
    val data = try {
        Json.parseToJsonElement(source) as? JsonObject ?: return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    fun field(key: String) = (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (data["details"] !is JsonObject || field("action") == null) return null
    val title = field("title")?.takeIf { it.isNotBlank() } ?: return null
    val brief = field("brief")?.takeIf { it.isNotBlank() } ?: return null
    return "$title\n$brief"
}
