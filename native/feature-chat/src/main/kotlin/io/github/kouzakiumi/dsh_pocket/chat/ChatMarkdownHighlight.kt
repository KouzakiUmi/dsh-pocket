package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import io.github.kouzakiumi.dsh_pocket.core.design.MistSyntaxPalette
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSyntaxColors
import java.util.Locale

/** Syntax highlighter counterpart of Flutter `ui/chat/render/code_block.dart` + `highlight_theme.dart`. */
internal const val CODE_HIGHLIGHT_MAX_CHARS = 20_000
internal const val CODE_CHUNK_TARGET_LINES = 200
internal const val CODE_CHUNK_HARD_LINES = 400
internal const val CODE_CHUNK_CACHE_SIZE = 64
internal const val CODE_STREAM_COOLDOWN_MS = 250L

internal enum class CodeTokenKind { Keyword, String, Number, Literal, Comment, Function, Type, Attr, Meta }

private data class TokenSpan(val start: Int, val end: Int, val kind: CodeTokenKind)

private data class StringRule(
    val open: String,
    val close: String = open,
    val escapes: Boolean = true,
    val multiline: Boolean = false,
    val doubleDelimEscape: Boolean = false,
)

private class CodeGrammar(
    val lineComments: List<String> = emptyList(),
    val blockComments: List<Pair<String, String>> = emptyList(),
    val strings: List<StringRule> = emptyList(),
    val keywords: Set<String> = emptySet(),
    val literals: Set<String> = emptySet(),
    val types: Set<String> = emptySet(),
    val builtins: Set<String> = emptySet(),
    val typeDeclKeywords: Set<String> = setOf("class", "interface", "enum", "object", "struct", "trait"),
    val annotations: Boolean = false,
    val rawPrefixes: Set<Char> = emptySet(),
    val jsonKeys: Boolean = false,
    val keySeparators: String = "",
    val hashCommentBoundary: Boolean = false,
    val dollarIdentifiers: Boolean = false,
    val caseInsensitive: Boolean = false,
) {
    val sortedStrings: List<StringRule> = strings.sortedByDescending { it.open.length }
    val sortedBlockComments: List<Pair<String, String>> = blockComments.sortedByDescending { it.first.length }
    val sortedLineComments: List<String> = lineComments.sortedByDescending { it.length }
}

private val clikeBlock = listOf("/*" to "*/")
private val slashLine = listOf("//")
private val hashLine = listOf("#")
private val quoted = listOf(StringRule("\""), StringRule("'"))
private val commonCKeywords = setOf(
    "auto", "break", "case", "catch", "class", "const", "constexpr", "continue", "default", "delete",
    "do", "else", "enum", "explicit", "export", "extern", "false", "for", "friend", "goto", "if",
    "inline", "mutable", "namespace", "new", "noexcept", "nullptr", "operator", "private", "protected",
    "public", "register", "return", "sizeof", "static", "static_cast", "struct", "switch", "template",
    "this", "throw", "true", "try", "typedef", "typename", "union", "using", "virtual", "volatile", "while",
)

private val grammars: Map<String, CodeGrammar> = mapOf(
    "dart" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(
            StringRule("\"\"\"", multiline = true), StringRule("'''", multiline = true),
            StringRule("\""), StringRule("'"),
        ),
        keywords = setOf(
            "abstract", "as", "assert", "async", "await", "break", "case", "catch", "class", "const",
            "continue", "covariant", "default", "deferred", "do", "else", "enum", "export", "extends",
            "extension", "external", "factory", "final", "finally", "for", "get", "hide", "if",
            "implements", "import", "in", "interface", "is", "late", "library", "mixin", "new", "of",
            "on", "operator", "part", "required", "rethrow", "return", "set", "show", "static", "super",
            "switch", "sync", "this", "throw", "try", "typedef", "var", "while", "with", "yield",
        ),
        literals = setOf("true", "false", "null"),
        types = setOf("int", "double", "num", "String", "bool", "dynamic", "void", "Never", "List", "Map", "Set", "Iterable", "Future", "Stream", "Object"),
        annotations = true, rawPrefixes = setOf('r', 'R'),
    ),
    "kotlin" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("\"\"\"", escapes = false, multiline = true), StringRule("\"")),
        keywords = setOf(
            "abstract", "actual", "annotation", "as", "break", "by", "catch", "class", "companion",
            "const", "constructor", "continue", "crossinline", "data", "delegate", "do", "else", "enum",
            "expect", "external", "field", "file", "final", "finally", "for", "fun", "get", "if",
            "import", "in", "infix", "init", "inline", "inner", "interface", "internal", "is", "lateinit",
            "noinline", "open", "operator", "out", "override", "package", "param", "private", "protected",
            "public", "reified", "return", "sealed", "set", "setparam", "super", "suspend", "tailrec",
            "this", "throw", "try", "typealias", "val", "var", "vararg", "when", "where", "while",
        ),
        literals = setOf("true", "false", "null"),
        types = setOf("Int", "Long", "Short", "Byte", "Double", "Float", "Boolean", "Char", "String", "Unit", "Any", "Nothing", "List", "MutableList", "Map", "MutableMap", "Set", "MutableSet", "Array", "Pair", "Sequence"),
        annotations = true,
    ),
    "typescript" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("`", multiline = true), StringRule("\""), StringRule("'")),
        keywords = setOf(
            "abstract", "as", "assert", "asserts", "async", "await", "break", "case", "catch", "class",
            "const", "continue", "debugger", "declare", "default", "delete", "do", "else", "enum",
            "export", "extends", "finally", "for", "from", "function", "get", "if", "implements",
            "import", "in", "instanceof", "interface", "is", "keyof", "let", "module", "namespace", "new", "of",
            "override", "private", "protected", "public", "readonly", "return", "satisfies", "set",
            "static", "super", "switch", "this", "throw", "try", "type", "typeof", "using", "var",
            "void", "while", "with", "yield",
        ),
        literals = setOf("true", "false", "null", "undefined"),
        types = setOf("string", "number", "boolean", "any", "unknown", "never", "object", "symbol", "bigint", "Array", "Object", "String", "Number", "Boolean", "Promise", "Map", "Set", "Record", "Partial", "Required", "Readonly"),
        annotations = true, dollarIdentifiers = true,
    ),
    "javascript" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("`", multiline = true), StringRule("\""), StringRule("'")),
        keywords = setOf(
            "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
            "default", "delete", "do", "else", "export", "extends", "finally", "for", "from", "function",
            "get", "if", "import", "in", "instanceof", "let", "new", "of", "return", "set", "static",
            "super", "switch", "this", "throw", "try", "typeof", "var", "void", "while", "with", "yield",
        ),
        literals = setOf("true", "false", "null", "undefined", "NaN", "Infinity"),
        types = setOf("Array", "Object", "String", "Number", "Boolean", "Promise", "Map", "Set", "Symbol", "BigInt", "JSON", "Math", "Date", "RegExp", "Error"),
        annotations = false, dollarIdentifiers = true,
    ),
    "json" to CodeGrammar(
        strings = listOf(StringRule("\"")),
        literals = setOf("true", "false", "null"),
        jsonKeys = true,
    ),
    "python" to CodeGrammar(
        lineComments = hashLine,
        strings = listOf(
            StringRule("\"\"\"", multiline = true), StringRule("'''", multiline = true),
            StringRule("\""), StringRule("'"),
        ),
        keywords = setOf(
            "and", "as", "assert", "async", "await", "break", "case", "class", "continue", "def", "del",
            "elif", "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is",
            "lambda", "match", "nonlocal", "not", "or", "pass", "raise", "return", "try", "while",
            "with", "yield",
        ),
        literals = setOf("True", "False", "None", "NotImplemented", "Ellipsis"),
        types = setOf("int", "str", "float", "bool", "list", "dict", "set", "tuple", "bytes", "bytearray", "object", "type", "complex", "frozenset", "range"),
        builtins = setOf("print", "len", "open", "enumerate", "zip", "map", "filter", "sum", "min", "max", "abs", "input", "super", "isinstance", "issubclass", "hasattr", "getattr", "setattr", "next", "iter", "sorted", "reversed", "any", "all", "round", "repr", "id", "hash", "dir", "vars", "Exception", "ValueError", "TypeError", "KeyError", "IndexError", "RuntimeError", "OSError", "StopIteration"),
        annotations = true, rawPrefixes = setOf('r', 'R', 'b', 'B', 'f', 'F'),
    ),
    "bash" to CodeGrammar(
        lineComments = hashLine,
        strings = listOf(StringRule("\"", multiline = true), StringRule("'", escapes = false, multiline = true)),
        keywords = setOf(
            "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until", "case",
            "esac", "select", "function", "time", "coproc",
        ),
        builtins = setOf(
            "echo", "printf", "cd", "pwd", "export", "local", "readonly", "declare", "typeset", "set",
            "unset", "shift", "return", "break", "continue", "exit", "read", "source", "trap", "eval",
            "exec", "pushd", "popd", "alias", "unalias", "command", "builtin", "let", "test",
        ),
        hashCommentBoundary = true,
    ),
    "java" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("\""), StringRule("'")),
        keywords = setOf(
            "abstract", "assert", "break", "case", "catch", "class", "const", "continue", "default",
            "do", "else", "enum", "extends", "final", "finally", "for", "goto", "if", "implements",
            "import", "instanceof", "interface", "native", "new", "package", "private", "protected",
            "public", "record", "return", "sealed", "static", "strictfp", "super", "switch", "synchronized",
            "this", "throw", "throws", "transient", "try", "var", "volatile", "while", "permits", "yield",
        ),
        literals = setOf("true", "false", "null"),
        types = setOf("void", "boolean", "byte", "char", "short", "int", "long", "float", "double", "String", "Integer", "Long", "Boolean", "Object", "List", "Map", "Set"),
        annotations = true,
    ),
    "go" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("`", escapes = false, multiline = true), StringRule("\""), StringRule("'")),
        keywords = setOf(
            "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough",
            "for", "func", "go", "goto", "if", "import", "interface", "map", "package", "range",
            "return", "select", "struct", "switch", "type", "var",
        ),
        literals = setOf("true", "false", "nil", "iota"),
        types = setOf("bool", "byte", "rune", "string", "int", "int8", "int16", "int32", "int64", "uint", "uint8", "uint16", "uint32", "uint64", "float32", "float64", "error", "any"),
        builtins = setOf("make", "new", "append", "len", "cap", "copy", "close", "delete", "panic", "recover", "print", "println"),
    ),
    "rust" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        // Single quotes are lifetimes in Rust; never treat them as string delimiters.
        strings = listOf(StringRule("\"")),
        keywords = setOf(
            "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum",
            "extern", "fn", "for", "if", "impl", "in", "let", "loop", "match", "mod", "move", "mut",
            "pub", "ref", "return", "static", "struct", "super", "trait", "type", "unsafe", "use",
            "where", "while",
        ),
        literals = setOf("true", "false", "Self", "self"),
        types = setOf("i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize", "f32", "f64", "bool", "char", "str", "String", "Vec", "Option", "Result", "Box"),
        typeDeclKeywords = setOf("struct", "enum", "trait", "type"),
    ),
    "c" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("\""), StringRule("'")),
        keywords = commonCKeywords - setOf("class", "namespace", "template", "typename", "using", "new", "delete", "friend", "mutable", "noexcept", "operator", "private", "protected", "public", "static_cast", "constexpr", "explicit", "nullptr", "virtual", "catch", "try", "throw", "typeid"),
        literals = setOf("true", "false", "NULL"),
        types = setOf("void", "char", "short", "int", "long", "float", "double", "signed", "unsigned", "size_t", "bool", "_Bool"),
    ),
    "cpp" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock,
        strings = listOf(StringRule("\""), StringRule("'")),
        keywords = commonCKeywords + setOf("co_await", "co_return", "co_yield", "requires", "concept", "char8_t"),
        literals = setOf("true", "false", "nullptr"),
        types = setOf("void", "char", "short", "int", "long", "float", "double", "signed", "unsigned", "bool", "wchar_t", "size_t", "std"),
    ),
    "yaml" to CodeGrammar(
        lineComments = hashLine, hashCommentBoundary = true, strings = quoted,
        literals = setOf("true", "false", "null", "yes", "no", "on", "off"),
        caseInsensitive = true, keySeparators = ":",
    ),
    "ini" to CodeGrammar(
        lineComments = listOf("#", ";"), strings = quoted, literals = setOf("true", "false"),
        caseInsensitive = true, keySeparators = "=:",
    ),
    "xml" to CodeGrammar(
        blockComments = listOf("<!--" to "-->"), strings = quoted, keySeparators = "=",
    ),
    "css" to CodeGrammar(
        blockComments = clikeBlock, strings = quoted, annotations = true, keySeparators = ":",
        keywords = setOf("important", "inherit", "initial", "unset", "none", "auto"),
    ),
    "dockerfile" to CodeGrammar(
        lineComments = hashLine, hashCommentBoundary = true, strings = quoted,
        keywords = setOf("from", "as", "run", "cmd", "label", "expose", "env", "add", "copy",
            "entrypoint", "volume", "user", "workdir", "arg", "onbuild", "stopsignal", "healthcheck", "shell"),
        caseInsensitive = true,
    ),
    "powershell" to CodeGrammar(
        lineComments = hashLine, blockComments = listOf("<#" to "#>"), strings = quoted,
        keywords = setOf("begin", "break", "catch", "class", "continue", "data", "do", "else", "elseif", "end",
            "enum", "exit", "filter", "finally", "for", "foreach", "function", "if", "in", "param", "process",
            "return", "switch", "throw", "trap", "try", "until", "using", "while"),
        literals = setOf("\$true", "\$false", "\$null"), dollarIdentifiers = true, caseInsensitive = true,
    ),
    "csharp" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock, strings = quoted,
        keywords = setOf("abstract", "as", "async", "await", "base", "break", "case", "catch", "class",
            "const", "continue", "default", "do", "else", "enum", "event", "finally", "for", "foreach",
            "get", "if", "in", "interface", "internal", "is", "namespace", "new", "out", "override", "partial",
            "private", "protected", "public", "readonly", "record", "ref", "return", "sealed", "set", "static",
            "struct", "switch", "this", "throw", "try", "typeof", "using", "var", "virtual", "while", "yield"),
        types = setOf("void", "int", "bool", "byte", "char", "long", "short", "string", "object", "float", "double", "decimal"),
        literals = setOf("true", "false", "null"),
    ),
    "lua" to CodeGrammar(
        lineComments = listOf("--"), blockComments = listOf("--[[" to "]]"),
        strings = quoted + StringRule("[[", "]]", escapes = false, multiline = true),
        keywords = setOf("and", "break", "do", "else", "elseif", "end", "for", "function", "goto", "if",
            "in", "local", "not", "or", "repeat", "return", "then", "until", "while"),
        literals = setOf("true", "false", "nil"),
    ),
    "swift" to CodeGrammar(
        lineComments = slashLine, blockComments = clikeBlock, strings = quoted, annotations = true,
        keywords = setOf("actor", "as", "async", "await", "break", "case", "catch", "class", "continue",
            "default", "defer", "do", "else", "enum", "extension", "for", "func", "guard", "if", "import",
            "in", "init", "is", "let", "private", "protocol", "public", "return", "self", "static", "struct",
            "switch", "throw", "throws", "try", "var", "where", "while"),
        types = setOf("String", "Int", "Bool", "Double", "Float", "Void", "Any"),
        literals = setOf("true", "false", "nil"),
    ),
    "sql" to CodeGrammar(
        lineComments = listOf("--"), blockComments = clikeBlock,
        strings = listOf(StringRule("'", doubleDelimEscape = true)),
        keywords = setOf(
            "select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create",
            "table", "drop", "alter", "add", "column", "primary", "key", "foreign", "references", "join",
            "inner", "left", "right", "full", "outer", "on", "group", "by", "order", "having", "limit",
            "offset", "distinct", "as", "and", "or", "not", "in", "is", "null", "like", "between",
            "exists", "union", "all", "with", "case", "when", "then", "else", "end", "asc", "desc",
            "begin", "commit", "rollback", "transaction", "index", "view", "grant", "revoke",
        ),
        literals = emptySet(),
        types = setOf("int", "integer", "bigint", "smallint", "varchar", "char", "text", "boolean", "bool", "date", "timestamp", "datetime", "decimal", "numeric", "float", "double", "real"),
        caseInsensitive = true,
    ),
)

private val languageAliases: Map<String, String> = mapOf(
    "yml" to "yaml", "toml" to "ini", "properties" to "ini",
    "htm" to "xml", "html" to "xml", "svg" to "xml", "vue" to "xml",
    "scss" to "css", "cs" to "csharp", "c#" to "csharp",
    "ps1" to "powershell", "psm1" to "powershell", "ps" to "powershell", "pwsh" to "powershell",
    "docker" to "dockerfile", "mts" to "typescript", "cts" to "typescript",
    "kt" to "kotlin", "kts" to "kotlin",
    "ts" to "typescript", "tsx" to "typescript",
    "js" to "javascript", "jsx" to "javascript", "mjs" to "javascript", "cjs" to "javascript", "node" to "javascript",
    "py" to "python",
    "sh" to "bash", "zsh" to "bash", "fish" to "bash", "shell" to "bash", "console" to "bash",
    "jsonc" to "json", "json5" to "json", "jsonl" to "json",
    "c++" to "cpp", "cc" to "cpp", "cxx" to "cpp", "hpp" to "cpp", "hh" to "cpp", "hxx" to "cpp",
    "h" to "c",
    "golang" to "go",
    "rs" to "rust",
    "sqlite" to "sql", "sqlite3" to "sql", "mysql" to "sql", "postgresql" to "sql", "postgres" to "sql", "psql" to "sql",
)

/** Normalized language known to this highlighter, or null so callers render plain monospace text. */
internal fun normalizeCodeLanguage(language: String?): String? {
    val lower = language?.trim()?.lowercase(Locale.ROOT)?.removePrefix("language-")
        ?.removeSurrounding("{.", "}")?.takeIf { it.isNotEmpty() } ?: return null
    val resolved = languageAliases[lower] ?: lower
    return if (grammars.containsKey(resolved)) resolved else null
}

internal fun languageForCodePath(path: String): String? {
    val name = path.substringBefore('?').substringBefore('#')
        .substringAfterLast('/').substringAfterLast('\\').substringBefore(':')
    if (name.isEmpty()) return null
    if (name.equals("Dockerfile", true) || name.startsWith("Dockerfile.", true)) return "dockerfile"
    if (name == ".bashrc" || name == ".zshrc" || name == ".profile") return "bash"
    val dot = name.lastIndexOf('.')
    if (dot < 0 || dot == name.length - 1) return null
    return normalizeCodeLanguage(name.substring(dot + 1))
}

internal fun codeSpanStyle(kind: CodeTokenKind, syntax: ThemeSyntaxColors?, dark: Boolean): SpanStyle {
    val mist = MistSyntaxPalette.forBrightness(dark)
    val color = when (kind) {
        CodeTokenKind.Keyword -> syntax?.keyword ?: mist.keyword
        // Flutter maps pack keywords onto literals, while Mist uses the number colour.
        CodeTokenKind.Literal -> syntax?.keyword ?: mist.number
        CodeTokenKind.String -> syntax?.string ?: mist.string
        CodeTokenKind.Number -> syntax?.number ?: mist.number
        CodeTokenKind.Comment -> syntax?.comment ?: mist.comment
        CodeTokenKind.Function -> syntax?.function ?: mist.function
        CodeTokenKind.Type -> syntax?.type ?: mist.type
        CodeTokenKind.Attr -> mist.attribute
        CodeTokenKind.Meta -> mist.meta
    }
    return if (kind == CodeTokenKind.Comment) SpanStyle(color = color, fontStyle = FontStyle.Italic)
    else SpanStyle(color = color)
}

private fun isIdentStart(c: Char, dollar: Boolean): Boolean =
    c.isLetter() || c == '_' || (dollar && c == '$')

private fun isIdentPart(c: Char, dollar: Boolean): Boolean =
    c.isLetterOrDigit() || c == '_' || (dollar && c == '$')

private fun scanStringEnd(code: String, start: Int, rule: StringRule): Int {
    val n = code.length
    var j = start + rule.open.length
    while (j < n) {
        if (rule.escapes && code[j] == '\\') {
            j = (j + 2).coerceAtMost(n)
            continue
        }
        if (code.startsWith(rule.close, j)) {
            if (rule.doubleDelimEscape && code.startsWith(rule.close, j + rule.close.length)) {
                j += rule.close.length * 2
                continue
            }
            return (j + rule.close.length).coerceAtMost(n)
        }
        if (!rule.multiline && code[j] == '\n') return j
        j++
    }
    return n
}

private fun scanCodeTokens(code: String, lang: String): List<TokenSpan> {
    val grammar = grammars.getValue(lang)
    val tokens = ArrayList<TokenSpan>()
    val n = code.length
    var i = 0
    var typeExpected = false

    fun emit(start: Int, end: Int, kind: CodeTokenKind) {
        if (end > start) tokens.add(TokenSpan(start, end, kind))
    }

    while (i < n) {
        val c = code[i]

        // 1. Block comments (with nesting).
        var matchedBlock: Pair<String, String>? = null
        for (pair in grammar.sortedBlockComments) {
            if (code.startsWith(pair.first, i)) { matchedBlock = pair; break }
        }
        if (matchedBlock != null) {
            val (open, close) = matchedBlock
            var end = i + open.length
            var depth = 1
            while (end < n && depth > 0) {
                when {
                    code.startsWith(open, end) -> { depth++; end += open.length }
                    code.startsWith(close, end) -> { depth--; end += close.length }
                    else -> end++
                }
            }
            emit(i, end, CodeTokenKind.Comment)
            i = end
            typeExpected = false
            continue
        }

        // 2. Line comments.
        var lineEnd: Int? = null
        for (mark in grammar.sortedLineComments) {
            if (code.startsWith(mark, i)) {
                if (mark == "#" && grammar.hashCommentBoundary) {
                    val prev = code.getOrNull(i - 1)
                    if (prev != null && !prev.isWhitespace() && prev !in "([{;|&") continue
                }
                val newline = code.indexOf('\n', i)
                lineEnd = if (newline < 0) n else newline
                break
            }
        }
        if (lineEnd != null) {
            emit(i, lineEnd, CodeTokenKind.Comment)
            i = lineEnd
            typeExpected = false
            continue
        }

        // 3. Raw / prefixed strings (r"...", b"...", f"...") when r is not part of an identifier.
        if (grammar.rawPrefixes.contains(c) && (i == 0 || !isIdentPart(code[i - 1], grammar.dollarIdentifiers))) {
            val rule = grammar.sortedStrings.firstOrNull { code.startsWith(it.open, i + 1) }
            if (rule != null) {
                val end = scanStringEnd(code, i + 1, rule)
                emit(i, end, CodeTokenKind.String)
                i = end
                typeExpected = false
                continue
            }
        }

        // 4. Strings (and JSON object keys).
        val stringRule = grammar.sortedStrings.firstOrNull { code.startsWith(it.open, i) }
        if (stringRule != null) {
            val end = scanStringEnd(code, i, stringRule).coerceAtMost(n)
            val kind = if (grammar.jsonKeys || grammar.keySeparators.isNotEmpty() && lang != "xml") {
                var k = end
                while (k < n && code[k].isWhitespace()) k++
                val separators = if (grammar.jsonKeys) ":" else grammar.keySeparators
                if (k < n && code[k] in separators) CodeTokenKind.Attr else CodeTokenKind.String
            } else CodeTokenKind.String
            emit(i, end, kind)
            i = end.coerceAtLeast(i + 1).coerceAtMost(n)
            typeExpected = false
            continue
        }

        // 5. Numbers.
        val prevChar = code.getOrNull(i - 1)
        val prevNotWord = prevChar == null || (!isIdentPart(prevChar, grammar.dollarIdentifiers) && prevChar != '.')
        if (prevNotWord && (c.isDigit() || (c == '-' && i + 1 < n && code[i + 1].isDigit()))) {
            var j = if (c == '-') i + 1 else i
            when {
                code.startsWith("0x", j, ignoreCase = true) -> {
                    j += 2
                    while (j < n && (Character.digit(code[j], 16) >= 0 || code[j] == '_')) j++
                }
                code.startsWith("0b", j, ignoreCase = true) -> {
                    j += 2
                    while (j < n && (code[j] == '0' || code[j] == '1' || code[j] == '_')) j++
                }
                else -> {
                    while (j < n && (code[j].isDigit() || code[j] == '_')) j++
                    if (j + 1 < n && code[j] == '.' && code[j + 1].isDigit()) {
                        j++
                        while (j < n && (code[j].isDigit() || code[j] == '_')) j++
                    }
                    if (j < n && (code[j] == 'e' || code[j] == 'E')) {
                        var k = j + 1
                        if (k < n && (code[k] == '+' || code[k] == '-')) k++
                        if (k < n && code[k].isDigit()) {
                            j = k
                            while (j < n && (code[j].isDigit() || code[j] == '_')) j++
                        }
                    }
                    if (j < n && code[j] in "fFdDlL" && (j + 1 == n || !isIdentPart(code[j + 1], grammar.dollarIdentifiers))) j++
                }
            }
            emit(i, j, CodeTokenKind.Number)
            i = j
            typeExpected = false
            continue
        }

        // 6. Annotations / decorators.
        if (grammar.annotations && c == '@' && i + 1 < n && isIdentStart(code[i + 1], grammar.dollarIdentifiers) &&
            (prevChar == null || !isIdentPart(prevChar, grammar.dollarIdentifiers))) {
            var j = i + 1
            while (j < n && isIdentPart(code[j], grammar.dollarIdentifiers)) j++
            while (j + 1 < n && code[j] == '.' && isIdentStart(code[j + 1], grammar.dollarIdentifiers)) {
                j++
                while (j < n && isIdentPart(code[j], grammar.dollarIdentifiers)) j++
            }
            emit(i, j, CodeTokenKind.Meta)
            i = j
            typeExpected = false
            continue
        }

        // 7. Identifiers, keywords, types, literals, function names.
        if (isIdentStart(c, grammar.dollarIdentifiers)) {
            var j = i + 1
            val compoundName = grammar.keySeparators.isNotEmpty() || lang == "powershell"
            while (j < n && (isIdentPart(code[j], grammar.dollarIdentifiers) ||
                compoundName && code[j] == '-' || lang == "xml" && code[j] == ':')) j++
            val raw = code.substring(i, j)
            val word = if (grammar.caseInsensitive) raw.lowercase(Locale.ROOT) else raw
            var k = j
            while (k < n && code[k].isWhitespace()) k++
            val kind = when {
                lang == "xml" && (prevChar == '<' || prevChar == '/' && code.getOrNull(i - 2) == '<') -> CodeTokenKind.Keyword
                k < n && code[k] in grammar.keySeparators -> CodeTokenKind.Attr
                lang == "css" && (prevChar == '.' || prevChar == '#') -> CodeTokenKind.Type
                lang == "powershell" && '-' in word && c != '$' -> CodeTokenKind.Function
                word in grammar.keywords -> CodeTokenKind.Keyword
                word in grammar.literals -> CodeTokenKind.Literal
                word in grammar.types || word in grammar.builtins -> CodeTokenKind.Type
                typeExpected -> CodeTokenKind.Type
                k < n && code[k] == '(' -> CodeTokenKind.Function
                else -> null
            }
            if (kind != null) emit(i, j, kind)
            typeExpected = kind == CodeTokenKind.Keyword && word in grammar.typeDeclKeywords
            i = j
            continue
        }

        if (!c.isWhitespace()) typeExpected = false
        i++
    }
    return tokens
}

private fun highlightSingleChunk(chunk: String, lang: String, syntax: ThemeSyntaxColors?, dark: Boolean): AnnotatedString {
    val tokens = scanCodeTokens(chunk, lang)
    if (tokens.isEmpty()) return AnnotatedString(chunk)
    return buildAnnotatedString {
        append(chunk)
        for (token in tokens) addStyle(codeSpanStyle(token.kind, syntax, dark), token.start, token.end)
    }
}

private data class ChunkCacheKey(
    val chunk: String,
    val language: String,
    val syntax: ThemeSyntaxColors?,
    val dark: Boolean,
)

private val chunkCacheLock = Any()
private val chunkCache = LinkedHashMap<ChunkCacheKey, AnnotatedString>(CODE_CHUNK_CACHE_SIZE, 0.75f, true)

/** Highlighted span for one chunk, reused from a 64-entry LRU across streaming updates. */
internal fun highlightCodeChunk(chunk: String, language: String, syntax: ThemeSyntaxColors?, dark: Boolean): AnnotatedString {
    val lang = normalizeCodeLanguage(language) ?: return AnnotatedString(chunk)
    return highlightNormalizedChunk(chunk, lang, syntax, dark)
}

private fun highlightNormalizedChunk(chunk: String, lang: String, syntax: ThemeSyntaxColors?, dark: Boolean): AnnotatedString {
    if (chunk.length > CODE_HIGHLIGHT_MAX_CHARS) return AnnotatedString(chunk)
    val key = ChunkCacheKey(chunk, lang, syntax, dark)
    synchronized(chunkCacheLock) {
        val cached = chunkCache[key]
        if (cached != null) return cached
    }
    val computed = highlightSingleChunk(chunk, lang, syntax, dark)
    synchronized(chunkCacheLock) {
        val existing = chunkCache[key]
        if (existing != null) return existing
        chunkCache[key] = computed
        while (chunkCache.size > CODE_CHUNK_CACHE_SIZE) {
            val eldest = chunkCache.entries.firstOrNull() ?: break
            chunkCache.remove(eldest.key)
        }
        return computed
    }
}

/** One span per [codeChunks] part; unchanged chunks are the exact same cached instances. */
internal fun highlightCodeChunks(
    code: String,
    language: String?,
    syntax: ThemeSyntaxColors? = null,
    dark: Boolean = false,
): List<AnnotatedString> {
    val lang = normalizeCodeLanguage(language) ?: return listOf(AnnotatedString(code))
    return codeChunks(code).map { highlightNormalizedChunk(it, lang, syntax, dark) }
}

/** Language-aware highlighted code; unknown languages and oversized single chunks stay plain. */
internal fun highlightCode(
    code: String,
    language: String?,
    syntax: ThemeSyntaxColors? = null,
    dark: Boolean = false,
): AnnotatedString {
    val chunks = highlightCodeChunks(code, language, syntax, dark)
    if (chunks.size == 1) return chunks[0]
    return buildAnnotatedString { for (part in chunks) append(part) }
}

/**
 * Splits long code into independently highlightable chunks with exact concatenation.
 * Prefer a blank line near 200 lines, then enforce the 400-line and per-chunk character
 * budgets. Isolate a single oversized line so it cannot disable colouring on nearby rows.
 */
internal fun codeChunks(code: String): List<String> {
    if (code.length <= CODE_HIGHLIGHT_MAX_CHARS) {
        var at = 0
        repeat(CODE_CHUNK_TARGET_LINES) {
            val end = code.indexOf('\n', at)
            if (end < 0 || end + 1 == code.length) return listOf(code)
            at = end + 1
        }
    }
    val chunks = ArrayList<String>()
    var start = 0
    var at = 0
    var count = 0
    var comments = 0
    var quote: String? = null
    var lastBlank = false
    var safeAt = 0
    var safeCount = 0
    while (at < code.length) {
        val end = code.indexOf('\n', at)
        val next = if (end < 0) code.length else end + 1
        val safe = comments == 0 && quote == null
        if (safe) {
            safeAt = at
            safeCount = count
        }
        val tooLong = next - start > CODE_HIGHLIGHT_MAX_CHARS
        if (at > start && (tooLong || count >= CODE_CHUNK_HARD_LINES ||
            (count >= CODE_CHUNK_TARGET_LINES && safe && lastBlank && isAsciiTopLevel(code[at])))) {
            // Keep the beginning of an open comment or string with its continuation if it fits.
            if (tooLong && safeAt > start && next - safeAt <= CODE_HIGHLIGHT_MAX_CHARS) {
                chunks.add(code.substring(start, safeAt))
                start = safeAt
                count -= safeCount
            } else {
                chunks.add(code.substring(start, at))
                start = at
                count = 0
            }
        }
        val text = code.substring(at, next)
        at = next
        count++
        lastBlank = text.isBlank()
        var i = 0
        while (i < text.length) {
            val open = quote
            when {
                comments > 0 -> when {
                    text.startsWith("/*", i) -> { comments++; i += 2 }
                    text.startsWith("*/", i) -> { comments--; i += 2 }
                    else -> i++
                }
                open != null -> when {
                    text[i] == '\\' -> i += 2
                    text.startsWith(open, i) -> { quote = null; i += open.length }
                    else -> i++
                }
                text.startsWith("//", i) || text[i] == '#' -> break
                text.startsWith("/*", i) -> { comments++; i += 2 }
                text[i] == '"' || text[i] == '\'' || text[i] == '`' -> {
                    val mark = text[i]
                    quote = if (text.startsWith("$mark$mark$mark", i)) "$mark$mark$mark" else mark.toString()
                    i += quote!!.length
                }
                else -> i++
            }
        }
        // Single- and double-quoted strings do not span lines (apostrophes / lifetimes stay local).
        if (quote == "\"" || quote == "'") quote = null
    }
    chunks.add(code.substring(start))
    return chunks
}

private fun isAsciiTopLevel(c: Char): Boolean =
    c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_'

/**
 * Streaming incremental + tail-plain policy matching Flutter `_CodeBlockState`:
 * while an unclosed fence grows within the 250ms cooldown since the last full highlight,
 * the already-highlighted span is kept and only the appended delta renders plain; once
 * cooldown expires (or the fence closes) the full code is highlighted again.
 */
internal class CodeStreamHighlight(private val cooldownMs: Long = CODE_STREAM_COOLDOWN_MS) {
    private var highlighted: AnnotatedString? = null
    private var highlightedCode: String? = null
    private var shownValue: AnnotatedString = AnnotatedString("")
    private var lastLanguage: String? = null
    private var lastSyntax: ThemeSyntaxColors? = null
    private var lastDark: Boolean = false
    var cooldownUntilMs: Long = 0L
        private set
    private var latestCode: String = ""
    private var latestLanguage: String? = null
    private var latestSyntax: ThemeSyntaxColors? = null
    private var latestDark: Boolean = false

    val shown: AnnotatedString get() = shownValue

    fun render(
        code: String,
        language: String?,
        syntax: ThemeSyntaxColors?,
        dark: Boolean,
        closed: Boolean,
        nowMs: Long,
    ): AnnotatedString {
        latestCode = code
        latestLanguage = language
        latestSyntax = syntax
        latestDark = dark

        val previous = highlightedCode
        val lookOk = highlighted != null && lastLanguage == language && lastSyntax == syntax && lastDark == dark
        if (lookOk && !closed && nowMs < cooldownUntilMs && code == shownValue.text) return shownValue
        val grows = lookOk && previous != null && code.length > previous.length && code.startsWith(previous)
        when {
            !lookOk || previous != code -> {
                if (grows && !closed && nowMs < cooldownUntilMs) {
                    shownValue = buildAnnotatedString {
                        append(checkNotNull(highlighted))
                        append(code, previous.length, code.length)
                    }
                } else {
                    val next = highlightCode(code, language, syntax, dark)
                    highlighted = next
                    shownValue = next
                    highlightedCode = code
                    lastLanguage = language
                    lastSyntax = syntax
                    lastDark = dark
                    cooldownUntilMs = if (grows && !closed) nowMs + cooldownMs else 0L
                }
            }
            shownValue !== highlighted -> shownValue = checkNotNull(highlighted)
        }
        if (closed) cooldownUntilMs = 0L
        return shownValue
    }

    fun remainingCooldownMs(nowMs: Long): Long = (cooldownUntilMs - nowMs).coerceAtLeast(0L)

    /** Settles the pending tail once cooldown has elapsed; returns true when content changed. */
    fun flushDue(nowMs: Long): Boolean {
        if (cooldownUntilMs == 0L || nowMs < cooldownUntilMs) return false
        cooldownUntilMs = 0L
        if (latestCode == highlightedCode && shownValue === highlighted) return false
        val next = highlightCode(latestCode, latestLanguage, latestSyntax, latestDark)
        highlighted = next
        shownValue = next
        highlightedCode = latestCode
        lastLanguage = latestLanguage
        lastSyntax = latestSyntax
        lastDark = latestDark
        return true
    }
}
