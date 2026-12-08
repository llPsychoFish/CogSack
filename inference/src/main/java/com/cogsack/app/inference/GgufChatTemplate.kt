package com.cogsack.app.inference

/**
 * Minimal renderer for the Jinja chat templates embedded in GGUF metadata.
 *
 * This is deliberately not a Jinja implementation. It supports the subset that
 * small chat models actually ship — a `messages` loop, `if`/`elif`/`else` on
 * `message.role`, `add_generation_prompt`, `{{ message.role }}` /
 * `{{ message.content }}` and the `bos_token`/`eos_token` placeholders — plus
 * Jinja's `{%- ... -%}` whitespace trimming. Anything else (string
 * concatenation inside `{{ }}`, filters, `{% set %}`, `messages[0]` indexing,
 * nested loops) makes [render] return null so the caller can fall back to a
 * hand-written formatter for the same family. A half-rendered prompt is worse
 * than a known-good approximation.
 */
internal object GgufChatTemplate {

    // (?s) = DOTALL: templates contain multi-line tag bodies.
    private val TOKEN = Regex("(?s)\\{\\{.*?\\}\\}|\\{%.*?%\\}|\\{#.*?#\\}")

    fun render(template: String, messages: List<Pair<String, String>>): String? =
        try {
            val nodes = Parser(template).parse()
            buildString { renderNodes(nodes, messages, null, this) }
        } catch (_: UnsupportedTemplate) {
            null
        }

    private class UnsupportedTemplate : Exception()

    private sealed interface Node {
        data class Text(val text: String) : Node
        data class Var(val expr: String) : Node
        data class For(val body: List<Node>) : Node
        data class If(val branches: List<Branch>) : Node
    }

    private data class Branch(val condition: String?, val body: List<Node>)

    private enum class Kind { TEXT, VAR, TAG, COMMENT }

    private data class Seg(
        val kind: Kind,
        val content: String,
        val trimLeft: Boolean,
        val trimRight: Boolean
    )

    private fun tokenize(template: String): List<Seg> {
        val segs = mutableListOf<Seg>()
        var cursor = 0
        for (match in TOKEN.findAll(template)) {
            if (match.range.first > cursor) {
                segs += Seg(Kind.TEXT, template.substring(cursor, match.range.first), false, false)
            }
            val raw = match.value
            val trimLeft = raw.length > 3 && raw[2] == '-'
            val trimRight = raw.length > 3 && raw[raw.length - 3] == '-'
            val kind = when {
                raw.startsWith("{#") -> Kind.COMMENT
                raw.startsWith("{{") -> Kind.VAR
                else -> Kind.TAG
            }
            val inner = raw.substring(2, raw.length - 2)
                .removePrefix("-")
                .removeSuffix("-")
                .trim()
            segs += Seg(kind, inner, trimLeft, trimRight)
            cursor = match.range.last + 1
        }
        if (cursor < template.length) {
            segs += Seg(Kind.TEXT, template.substring(cursor), false, false)
        }

        // Apply `{%- -%}` / `{{- -}}` whitespace control by editing neighbouring text.
        val trimmed = segs.toMutableList()
        for (i in trimmed.indices) {
            val seg = trimmed[i]
            if (seg.kind == Kind.TEXT) continue
            if (seg.trimLeft && i > 0 && trimmed[i - 1].kind == Kind.TEXT) {
                trimmed[i - 1] = trimmed[i - 1].copy(content = trimmed[i - 1].content.trimEnd())
            }
            if (seg.trimRight && i + 1 < trimmed.size && trimmed[i + 1].kind == Kind.TEXT) {
                trimmed[i + 1] = trimmed[i + 1].copy(content = trimmed[i + 1].content.trimStart())
            }
        }
        return trimmed
    }

    private class Parser(template: String) {
        private val segs = tokenize(template)
        private var index = 0

        fun parse(): List<Node> {
            val nodes = parseUntil(emptySet())
            if (index != segs.size) throw UnsupportedTemplate()
            return nodes
        }

        private fun parseUntil(stop: Set<String>): List<Node> {
            val nodes = mutableListOf<Node>()
            while (index < segs.size) {
                val seg = segs[index]
                when (seg.kind) {
                    Kind.TEXT -> {
                        nodes += Node.Text(seg.content)
                        index++
                    }
                    Kind.COMMENT -> index++
                    Kind.VAR -> {
                        nodes += Node.Var(seg.content)
                        index++
                    }
                    Kind.TAG -> {
                        val keyword = seg.content.substringBefore(' ')
                        if (keyword in stop) return nodes
                        when (keyword) {
                            "for" -> nodes += parseFor()
                            "if" -> nodes += parseIf()
                            else -> throw UnsupportedTemplate()
                        }
                    }
                }
            }
            return nodes
        }

        private fun parseFor(): Node {
            val header = segs[index].content
            val match = Regex("^for\\s+(\\w+)\\s+in\\s+(\\w+)$").find(header)
                ?: throw UnsupportedTemplate()
            if (match.groupValues[1] != "message" || match.groupValues[2] != "messages") {
                throw UnsupportedTemplate()
            }
            index++
            val body = parseUntil(setOf("endfor"))
            if (index >= segs.size) throw UnsupportedTemplate()
            index++ // consume endfor
            return Node.For(body)
        }

        private fun parseIf(): Node {
            val branches = mutableListOf<Branch>()
            var condition: String? = segs[index].content.removePrefix("if").trim()
            if (condition.isNullOrEmpty()) throw UnsupportedTemplate()
            index++
            while (true) {
                val body = parseUntil(setOf("elif", "else", "endif"))
                if (index >= segs.size) throw UnsupportedTemplate()
                branches += Branch(condition, body)
                val tag = segs[index].content
                val keyword = tag.substringBefore(' ')
                index++
                when (keyword) {
                    "elif" -> condition = tag.removePrefix("elif").trim()
                    "else" -> condition = null
                    "endif" -> return Node.If(branches)
                    else -> throw UnsupportedTemplate()
                }
            }
        }
    }

    private fun renderNodes(
        nodes: List<Node>,
        messages: List<Pair<String, String>>,
        message: Pair<String, String>?,
        out: StringBuilder
    ) {
        for (node in nodes) {
            when (node) {
                is Node.Text -> out.append(node.text)
                is Node.Var -> out.append(evaluateVar(node.expr, message))
                is Node.For -> messages.forEach { each -> renderNodes(node.body, messages, each, out) }
                is Node.If -> {
                    val branch = node.branches.firstOrNull {
                        it.condition == null || evaluateCondition(it.condition, message)
                    }
                    if (branch != null) renderNodes(branch.body, messages, message, out)
                }
            }
        }
    }

    private fun evaluateVar(expr: String, message: Pair<String, String>?): String =
        when (val normalized = normalize(expr)) {
            "message.role" -> message?.first ?: throw UnsupportedTemplate()
            "message.content" -> message?.second ?: throw UnsupportedTemplate()
            // The tokenizer adds these itself; emitting them as text would duplicate.
            "bos_token", "eos_token" -> ""
            // Filters, concatenation, indexing, `messages[0]`, any other global.
            else -> throw UnsupportedTemplate()
        }

    private fun evaluateCondition(condition: String, message: Pair<String, String>?): Boolean {
        val normalized = normalize(condition)
        val comparison = Regex("^(.+?)\\s*(==|!=)\\s*(.+)$").find(normalized)
        if (comparison != null) {
            val left = valueOf(comparison.groupValues[1].trim(), message)
            val right = comparison.groupValues[3].trim().trim('\'', '"')
            return if (comparison.groupValues[2] == "==") left == right else left != right
        }
        return when (normalized) {
            // We are always rendering a prompt for the assistant to complete.
            "add_generation_prompt" -> true
            "true" -> true
            "false" -> false
            "message.role" -> !message?.first.isNullOrEmpty()
            "message.content" -> !message?.second.isNullOrEmpty()
            else -> throw UnsupportedTemplate()
        }
    }

    private fun valueOf(atom: String, message: Pair<String, String>?): String = when (atom) {
        "message.role" -> message?.first ?: throw UnsupportedTemplate()
        "message.content" -> message?.second ?: throw UnsupportedTemplate()
        else -> throw UnsupportedTemplate()
    }

    /** `message['role']` -> `message.role`, then collapse whitespace. */
    private fun normalize(expr: String): String =
        expr.trim()
            .replace(Regex("""\[\s*['"]role['"]\s*]"""), ".role")
            .replace(Regex("""\[\s*['"]content['"]\s*]"""), ".content")
            .replace(Regex("\\s+"), " ")
}
