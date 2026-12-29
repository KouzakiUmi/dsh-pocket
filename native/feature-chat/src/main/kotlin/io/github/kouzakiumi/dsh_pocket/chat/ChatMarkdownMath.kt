package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens

/** Lightweight structured representation for native Compose math rendering without WebView. */
sealed interface MathNode {
    data class Text(val text: String) : MathNode
    data class Fraction(val numerator: List<MathNode>, val denominator: List<MathNode>) : MathNode
    data class Sqrt(val body: List<MathNode>) : MathNode
    data class Script(val base: String, val value: List<MathNode>, val superscript: Boolean) : MathNode
}

/** Pure Kotlin LaTeX-to-Unicode / structured math helper (also used for accessibility descriptions). */
object ChatMarkdownMath {
    private val SYMBOLS = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ",
        "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
        "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ",
        "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "sum" to "∑", "prod" to "∏", "int" to "∫", "oint" to "∮",
        "infty" to "∞", "partial" to "∂", "nabla" to "∇",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥",
        "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡",
        "pm" to "±", "mp" to "∓", "times" to "×", "div" to "÷", "cdot" to "·",
        "rightarrow" to "→", "to" to "→", "leftarrow" to "←", "leftrightarrow" to "↔",
        "Rightarrow" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔",
        "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆",
        "supset" to "⊃", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩",
        "forall" to "∀", "exists" to "∃", "emptyset" to "∅", "land" to "∧", "lor" to "∨",
        "quad" to " ", "qquad" to "  ", "ldots" to "…", "cdots" to "⋯",
    )

    private val SUPERSCRIPTS = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'n' to 'ⁿ', 'i' to 'ⁱ',
    )

    private val SUBSCRIPTS = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
    )

    private const val MAX_DEPTH = 12

    /** Converts inline LaTeX into readable Unicode text for inline spans and screen readers. */
    fun formatReadable(tex: String, depth: Int = 0): String {
        if (depth >= MAX_DEPTH) return tex
        val sb = StringBuilder()
        var i = 0
        val n = tex.length
        while (i < n) {
            val c = tex[i]
            if (c == '\\' && i + 1 < n) {
                if (!tex[i + 1].isLetter()) {
                    sb.append(tex[i + 1])
                    i += 2
                    continue
                }
                val start = i + 1
                var end = start
                while (end < n && tex[end].isLetter()) end++
                val cmd = tex.substring(start, end)
                i = end
                when (cmd) {
                    "left", "right" -> Unit
                    "frac" -> {
                        val num = readGroup(tex, i)
                        if (num != null) {
                            val den = readGroup(tex, num.second)
                            if (den != null) {
                                sb.append('(').append(formatReadable(num.first, depth + 1)).append(")/(")
                                    .append(formatReadable(den.first, depth + 1)).append(')')
                                i = den.second
                            } else {
                                sb.append(formatReadable(num.first, depth + 1))
                                i = num.second
                            }
                        }
                    }
                    "sqrt" -> {
                        val body = readGroup(tex, i)
                        if (body != null) {
                            sb.append("√(").append(formatReadable(body.first, depth + 1)).append(')')
                            i = body.second
                        } else {
                            sb.append('√')
                        }
                    }
                    "text", "mathrm", "mathbf", "mathit", "operatorname" -> {
                        val body = readGroup(tex, i)
                        if (body != null) {
                            sb.append(body.first)
                            i = body.second
                        }
                    }
                    else -> sb.append(SYMBOLS[cmd] ?: "\\$cmd")
                }
                continue
            }
            if ((c == '^' || c == '_') && i + 1 < n) {
                val map = if (c == '^') SUPERSCRIPTS else SUBSCRIPTS
                val group = readGroup(tex, i + 1)
                if (group != null) {
                    val mapped = group.first.map { map[it] }
                    if (mapped.all { it != null }) {
                        mapped.forEach { sb.append(it!!) }
                    } else {
                        sb.append(c).append('(').append(formatReadable(group.first, depth + 1)).append(')')
                    }
                    i = group.second
                    continue
                }
            }
            if (c != '{' && c != '}') sb.append(c)
            i++
        }
        return sb.toString().trim()
    }

    /** Parses display math into structured nodes supporting visual fractions, roots, and scripts. */
    fun parseDisplay(tex: String, depth: Int = 0): List<MathNode> {
        if (depth >= MAX_DEPTH) return listOf(MathNode.Text(tex))
        val nodes = mutableListOf<MathNode>()
        val text = StringBuilder()

        fun flush() {
            if (text.isNotEmpty()) {
                nodes.add(MathNode.Text(text.toString()))
                text.clear()
            }
        }

        var i = 0
        val n = tex.length
        while (i < n) {
            val c = tex[i]
            if (c == '\\' && i + 1 < n) {
                if (!tex[i + 1].isLetter()) {
                    text.append(tex[i + 1])
                    i += 2
                    continue
                }
                val start = i + 1
                var end = start
                while (end < n && tex[end].isLetter()) end++
                val cmd = tex.substring(start, end)
                i = end
                when (cmd) {
                    "left", "right" -> Unit
                    "frac" -> {
                        val num = readGroup(tex, i)
                        val den = num?.let { readGroup(tex, it.second) }
                        if (num != null && den != null) {
                            flush()
                            nodes.add(MathNode.Fraction(parseDisplay(num.first, depth + 1), parseDisplay(den.first, depth + 1)))
                            i = den.second
                        } else {
                            text.append("frac")
                        }
                    }
                    "sqrt" -> {
                        val body = readGroup(tex, i)
                        if (body != null) {
                            flush()
                            nodes.add(MathNode.Sqrt(parseDisplay(body.first, depth + 1)))
                            i = body.second
                        } else {
                            text.append('√')
                        }
                    }
                    "text", "mathrm", "mathbf", "mathit", "operatorname" -> {
                        val body = readGroup(tex, i)
                        if (body != null) {
                            text.append(body.first)
                            i = body.second
                        }
                    }
                    else -> text.append(SYMBOLS[cmd] ?: "\\$cmd")
                }
                continue
            }
            if ((c == '^' || c == '_') && i + 1 < n) {
                val group = readGroup(tex, i + 1)
                if (group != null) {
                    val base = if (text.isNotEmpty()) {
                        val last = text[text.length - 1]
                        text.deleteCharAt(text.length - 1)
                        last.toString()
                    } else {
                        ""
                    }
                    flush()
                    nodes.add(MathNode.Script(base, parseDisplay(group.first, depth + 1), superscript = c == '^'))
                    i = group.second
                    continue
                }
            }
            if (c != '{' && c != '}') text.append(c)
            i++
        }
        flush()
        return nodes
    }

    private fun readGroup(input: String, from: Int): Pair<String, Int>? {
        var i = from
        while (i < input.length && input[i].isWhitespace()) i++
        if (i >= input.length) return null
        if (input[i] != '{') return input[i].toString() to (i + 1)
        var depth = 0
        val start = i + 1
        while (i < input.length) {
            if (input[i] == '{') depth++
            if (input[i] == '}') {
                depth--
                if (depth == 0) return input.substring(start, i) to (i + 1)
            }
            i++
        }
        return null
    }
}

/** Native Compose horizontally scrollable display math card (no WebView / PlatformView). */
@Composable
internal fun ChatMarkdownDisplayMath(
    tex: String,
    formulaLabelPrefix: String,
    modifier: Modifier = Modifier,
) {
    val colors = DshThemeTokens.colors
    val style = DshThemeTokens.style
    val readable = remember(tex) { ChatMarkdownMath.formatReadable(tex) }
    val nodes = remember(tex) { ChatMarkdownMath.parseDisplay(tex) }
    val description = if (formulaLabelPrefix.isNotBlank()) "$formulaLabelPrefix: $readable" else readable

    val surfaces = DshThemeTokens.surfaces
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        shape = style.cardShape(),
        color = if (surfaces.hasWallpaper) colors.codeWellBg.copy(alpha = 0.72f) else colors.codeWellBg,
        border = BorderStroke(
            style.borderWidth,
            if (surfaces.hasWallpaper) colors.codeWellBorder.copy(alpha = 0.55f) else colors.codeWellBorder,
        ),
        tonalElevation = 0.dp,
    ) {
        SelectionContainer {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .preferHorizontalChild().horizontalScroll(rememberScrollState())
                    .padding(horizontal = DshSpace.lg, vertical = DshSpace.md),
                contentAlignment = Alignment.Center,
            ) {
                MathNodeRow(nodes = nodes, sizeSp = 17f)
            }
        }
    }
}

@Composable
private fun MathNodeRow(
    nodes: List<MathNode>,
    sizeSp: Float,
) {
    val color = DshThemeTokens.colors.codeWellFg
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (node in nodes) {
            when (node) {
                is MathNode.Text -> Text(
                    text = node.text,
                    fontSize = sizeSp.sp,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Normal,
                    color = color,
                )
                is MathNode.Fraction -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(IntrinsicSize.Max).padding(horizontal = 4.dp),
                ) {
                    MathNodeRow(nodes = node.numerator, sizeSp = (sizeSp * 0.85f).coerceAtLeast(12f))
                    HorizontalDivider(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        thickness = 1.dp,
                        color = color,
                    )
                    MathNodeRow(nodes = node.denominator, sizeSp = (sizeSp * 0.85f).coerceAtLeast(12f))
                }
                is MathNode.Sqrt -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "√", fontSize = sizeSp.sp, color = color)
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .padding(start = 1.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(color),
                        )
                        MathNodeRow(nodes = node.body, sizeSp = sizeSp)
                    }
                }
                is MathNode.Script -> Row(verticalAlignment = Alignment.CenterVertically) {
                    if (node.base.isNotEmpty()) {
                        Text(
                            text = node.base,
                            fontSize = sizeSp.sp,
                            fontStyle = FontStyle.Italic,
                            color = color,
                        )
                    }
                    Box(
                        modifier = Modifier.padding(
                            bottom = if (node.superscript) (sizeSp * 0.45f).dp else 0.dp,
                            top = if (node.superscript) 0.dp else (sizeSp * 0.45f).dp,
                        ),
                    ) {
                        MathNodeRow(nodes = node.value, sizeSp = (sizeSp * 0.72f).coerceAtLeast(10f))
                    }
                }
            }
        }
    }
}
