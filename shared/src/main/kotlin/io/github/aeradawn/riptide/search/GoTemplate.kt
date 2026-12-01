package io.github.aeradawn.riptide.search

/**
 * The small part of Go's text/template language that site definitions (Cardigann YAML, as used
 * by Jackett and Prowlarr) write their addresses and fields in:
 * `{{ .Keywords }}`, `{{ .Config.name }}`, `{{ .Result.field }}`, `{{ if … }}…{{ else if … }}…{{ else }}…{{ end }}`,
 * `{{ range .Categories }}…{{ . }}…{{ end }}`, and the functions `and or not eq ne join re_replace
 * replace len index print printf urlencode`.
 */
internal object GoTemplate {

    /** Values a template can read: nested maps, lists, strings, numbers and booleans. */
    fun render(template: String, data: Map<String, Any?>): String {
        if (!template.contains("{{")) return template
        val nodes = parse(tokenize(template))
        val sb = StringBuilder()
        exec(nodes, Scope(data, null), sb)
        return sb.toString()
    }

    // ---- Tokens: text and actions ----

    private sealed interface Tok
    private class Text(val s: String) : Tok
    private class Action(val s: String) : Tok

    private fun tokenize(t: String): List<Tok> {
        val out = mutableListOf<Tok>()
        var i = 0
        while (i < t.length) {
            val open = t.indexOf("{{", i)
            if (open < 0) { out += Text(t.substring(i)); break }
            var text = t.substring(i, open)
            var start = open + 2
            if (t.startsWith("-", start)) { text = text.trimEnd(); start++ }
            if (text.isNotEmpty()) out += Text(text)
            val close = t.indexOf("}}", start).takeIf { it >= 0 } ?: t.length
            var body = t.substring(start, close)
            var after = close + 2
            if (body.endsWith("-")) {
                body = body.dropLast(1)
                while (after < t.length && t[after].isWhitespace()) after++
            }
            out += Action(body.trim())
            i = after
        }
        return out
    }

    // ---- Tree ----

    private sealed interface Node
    private class TextNode(val s: String) : Node
    private class PrintNode(val expr: String) : Node
    private class IfNode(val branches: List<Pair<String?, List<Node>>>) : Node // null condition = else
    private class RangeNode(val expr: String, val body: List<Node>, val otherwise: List<Node>) : Node

    private fun parse(toks: List<Tok>): List<Node> {
        var pos = 0
        fun block(stopAt: Set<String>): Pair<List<Node>, String?> {
            val nodes = mutableListOf<Node>()
            while (pos < toks.size) {
                when (val t = toks[pos++]) {
                    is Text -> nodes += TextNode(t.s)
                    is Action -> {
                        val a = t.s
                        val word = a.substringBefore(' ')
                        if (a.startsWith("/*")) continue // comment
                        if (word in stopAt || (word == "else" && "else" in stopAt)) return nodes to a
                        when (word) {
                            "if" -> {
                                val branches = mutableListOf<Pair<String?, List<Node>>>()
                                var cond: String? = a.removePrefix("if").trim()
                                while (true) {
                                    val (body, end) = block(setOf("else", "end"))
                                    branches += cond to body
                                    if (end == null || end == "end") break
                                    val rest = end.removePrefix("else").trim()
                                    cond = if (rest.startsWith("if ")) rest.removePrefix("if").trim() else null
                                    if (cond == null) {
                                        val (elseBody, _) = block(setOf("end"))
                                        branches += null to elseBody
                                        break
                                    }
                                }
                                nodes += IfNode(branches)
                            }
                            "range" -> {
                                val (body, end) = block(setOf("else", "end"))
                                val other = if (end != null && end.startsWith("else")) block(setOf("end")).first else emptyList()
                                nodes += RangeNode(a.removePrefix("range").trim(), body, other)
                            }
                            "with" -> {
                                // {{ with X }}…{{ end }}: treated as if X.
                                val (body, end) = block(setOf("else", "end"))
                                val other = if (end != null && end.startsWith("else")) block(setOf("end")).first else emptyList()
                                nodes += IfNode(listOf(a.removePrefix("with").trim() to body, null to other))
                            }
                            else -> nodes += PrintNode(a)
                        }
                    }
                }
            }
            return nodes to null
        }
        return block(emptySet()).first
    }

    // ---- Execution ----

    private class Scope(val root: Map<String, Any?>, val dot: Any?)

    private fun exec(nodes: List<Node>, scope: Scope, sb: StringBuilder) {
        for (n in nodes) when (n) {
            is TextNode -> sb.append(n.s)
            is PrintNode -> sb.append(str(eval(n.expr, scope)))
            is IfNode -> for ((cond, body) in n.branches) {
                if (cond == null || truthy(eval(cond, scope))) { exec(body, scope, sb); break }
            }
            is RangeNode -> {
                val v = eval(n.expr, scope)
                val items: List<Any?> = when (v) { is List<*> -> v; is Map<*, *> -> v.values.toList(); null -> emptyList(); else -> listOf(v) }
                if (items.isEmpty()) exec(n.otherwise, scope, sb) else items.forEach { exec(n.body, Scope(scope.root, it), sb) }
            }
        }
    }

    fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is String -> v.isNotEmpty() && v != "false"
        is Number -> v.toDouble() != 0.0
        is Collection<*> -> v.isNotEmpty()
        is Map<*, *> -> v.isNotEmpty()
        else -> true
    }

    fun str(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()
        is List<*> -> v.joinToString(" ") { str(it) }
        else -> v.toString()
    }

    /** Splits an expression into words, "strings", `backquoted` strings and ( groups ). */
    private fun words(expr: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < expr.length) {
            val c = expr[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val sb = StringBuilder("\"")
                    i++
                    while (i < expr.length && expr[i] != '"') {
                        if (expr[i] == '\\' && i + 1 < expr.length) {
                            i++
                            sb.append(when (expr[i]) { 'n' -> '\n'; 't' -> '\t'; else -> expr[i] })
                        } else sb.append(expr[i])
                        i++
                    }
                    i++
                    out += sb.toString()
                }
                c == '`' -> {
                    val end = expr.indexOf('`', i + 1).takeIf { it > 0 } ?: expr.length
                    out += "\"" + expr.substring(i + 1, end)
                    i = end + 1
                }
                c == '(' -> {
                    var depth = 0
                    val start = i
                    while (i < expr.length) {
                        if (expr[i] == '(') depth++
                        if (expr[i] == ')') { depth--; if (depth == 0) break }
                        if (expr[i] == '"') { i++; while (i < expr.length && expr[i] != '"') { if (expr[i] == '\\') i++; i++ } }
                        i++
                    }
                    out += expr.substring(start, minOf(i + 1, expr.length))
                    i++
                }
                c == '|' -> { out += "|"; i++ }
                else -> {
                    val start = i
                    while (i < expr.length && !expr[i].isWhitespace() && expr[i] != '(' && expr[i] != ')' && expr[i] != '|') i++
                    out += expr.substring(start, i)
                }
            }
        }
        return out
    }

    private fun eval(expr: String, scope: Scope): Any? {
        // Pipelines: a | f b  →  f b a
        val ws = words(expr)
        if ("|" in ws) {
            val parts = mutableListOf<MutableList<String>>(mutableListOf())
            ws.forEach { if (it == "|") parts += mutableListOf<String>() else parts.last() += it }
            var v = call(parts.first(), scope, null, false)
            for (p in parts.drop(1)) v = call(p, scope, v, true)
            return v
        }
        return call(ws, scope, null, false)
    }

    private fun value(w: String, scope: Scope): Any? = when {
        w.startsWith("\"") -> w.substring(1)
        w.startsWith("(") && w.endsWith(")") -> eval(w.substring(1, w.length - 1), scope)
        w == "." -> scope.dot
        w.startsWith(".") -> {
            var cur: Any? = if (scope.dot is Map<*, *> && !scope.root.containsKey(w.removePrefix(".").substringBefore('.'))) scope.dot else scope.root
            for (part in w.removePrefix(".").split('.')) {
                cur = when (cur) {
                    is Map<*, *> -> cur[part] ?: cur.entries.firstOrNull { (it.key as? String)?.equals(part, true) == true }?.value
                    else -> null
                }
            }
            cur
        }
        w == "true" -> true
        w == "false" -> false
        w == "nil" -> null
        w.toLongOrNull() != null -> w.toLong()
        w.toDoubleOrNull() != null -> w.toDouble()
        else -> w
    }

    private fun call(ws: List<String>, scope: Scope, piped: Any?, isPiped: Boolean): Any? {
        if (ws.isEmpty()) return piped
        val f = ws[0]
        val args = ws.drop(1).map { value(it, scope) }.let { if (isPiped) it + listOf(piped) else it }
        return when (f) {
            "and" -> args.firstOrNull { !truthy(it) } ?: args.lastOrNull()
            "or" -> args.firstOrNull { truthy(it) } ?: args.lastOrNull()
            "not" -> !truthy(args.firstOrNull())
            "eq" -> args.drop(1).any { str(it) == str(args.firstOrNull()) }
            "ne" -> str(args.getOrNull(0)) != str(args.getOrNull(1))
            "lt" -> (str(args.getOrNull(0)).toDoubleOrNull() ?: 0.0) < (str(args.getOrNull(1)).toDoubleOrNull() ?: 0.0)
            "gt" -> (str(args.getOrNull(0)).toDoubleOrNull() ?: 0.0) > (str(args.getOrNull(1)).toDoubleOrNull() ?: 0.0)
            "le" -> (str(args.getOrNull(0)).toDoubleOrNull() ?: 0.0) <= (str(args.getOrNull(1)).toDoubleOrNull() ?: 0.0)
            "ge" -> (str(args.getOrNull(0)).toDoubleOrNull() ?: 0.0) >= (str(args.getOrNull(1)).toDoubleOrNull() ?: 0.0)
            "len" -> when (val a = args.firstOrNull()) { is Collection<*> -> a.size; is Map<*, *> -> a.size; else -> str(a).length }
            "join" -> (args.getOrNull(0) as? List<*>)?.joinToString(str(args.getOrNull(1))) { str(it) } ?: str(args.getOrNull(0))
            "index" -> when (val a = args.getOrNull(0)) {
                is List<*> -> a.getOrNull((args.getOrNull(1) as? Number)?.toInt() ?: 0)
                is Map<*, *> -> a[str(args.getOrNull(1))]
                else -> null
            }
            "re_replace" -> runCatching { Regex(goRegex(str(args.getOrNull(1)))).replace(str(args.getOrNull(0)), goReplacement(str(args.getOrNull(2)))) }.getOrDefault(str(args.getOrNull(0)))
            "replace" -> str(args.getOrNull(0)).replace(str(args.getOrNull(1)), str(args.getOrNull(2)))
            "print" -> args.joinToString("") { str(it) }
            "printf" -> runCatching { String.format(str(args.getOrNull(0)).replace("%v", "%s"), *args.drop(1).map { str(it) }.toTypedArray()) }.getOrDefault("")
            "urlencode", "urlquery" -> java.net.URLEncoder.encode(str(args.firstOrNull()), "UTF-8")
            "toLower", "tolower" -> str(args.firstOrNull()).lowercase()
            "toUpper", "toupper" -> str(args.firstOrNull()).uppercase()
            else -> if (ws.size == 1) value(f, scope) else value(f, scope) // a lone value
        }
    }

    /** Go (RE2) regex → Java: named groups (?P<x>…) → (?<x>…). */
    fun goRegex(r: String): String = r.replace("(?P<", "(?<")

    /** Go replacement ($1, ${1}, ${name}) → Java ($1, ${name}). */
    fun goReplacement(r: String): String =
        Regex("\\$\\{(\\d+)}").replace(r) { "\$" + it.groupValues[1] }
}
