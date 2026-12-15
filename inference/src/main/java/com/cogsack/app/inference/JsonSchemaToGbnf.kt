package com.cogsack.app.inference

/**
 * Converts a strict subset of JSON Schema (draft-07) into a llama.cpp-compatible GBNF grammar.
 *
 * Supported schema keywords:
 *   - `type`: `object`, `array`, `string`, `number`, `integer`, `boolean`, `null`
 *   - `properties`: object mapping property names to sub-schemas
 *   - `required`: array of required property names
 *   - `additionalProperties`: boolean (`false` by default)
 *   - `items`: sub-schema for array elements
 *   - `enum`: non-empty array of literal JSON values
 *   - `const`: single literal JSON value
 *
 * Ignored annotation keywords:
 *   - `title`, `description`, `$schema`, `$comment`, `default`, `examples`
 *
 * Any other keyword (for example `$ref`, `oneOf`, `anyOf`, `allOf`, `pattern`, `minLength`,
 * `minimum`, `maximum`, `minItems`, `maxItems`, etc.) is rejected explicitly with
 * [IllegalArgumentException] rather than silently emitting an invalid grammar.
 */
class JsonSchemaToGbnf {

    private val rules = LinkedHashMap<String, String>()
    private var ruleCounter = 0

    private var needsWs = false
    private var needsString = false
    private var needsNumber = false
    private var needsInteger = false
    private var needsBoolean = false
    private var needsNull = false
    private var needsValue = false
    private var needsObject = false
    private var needsArray = false

    fun convert(schema: String): String {
        rules.clear()
        ruleCounter = 0
        needsWs = false
        needsString = false
        needsNumber = false
        needsInteger = false
        needsBoolean = false
        needsNull = false
        needsValue = false
        needsObject = false
        needsArray = false

        val trimmed = schema.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("JSON Schema must not be empty")
        }

        val parser = JsonParser(trimmed)
        val rootValue = parser.parseRoot()
        if (rootValue !is JsonValue.Obj) {
            throw IllegalArgumentException("JSON Schema root must be a JSON object")
        }

        val rootExpr = emitSchema(rootValue)
        val ordered = LinkedHashMap<String, String>()
        ordered["root"] = rootExpr
        for ((name, expr) in rules) {
            ordered[name] = expr
        }
        emitHelperRules(ordered)

        return ordered.entries.joinToString("\n") { (name, expr) -> "$name ::= $expr" }
    }

    private fun newRuleName(prefix: String): String {
        ruleCounter++
        return "${prefix}_$ruleCounter"
    }

    private fun defineRule(prefix: String, expr: String): String {
        val name = newRuleName(prefix)
        rules[name] = expr
        return name
    }

    private fun emitHelperRules(target: LinkedHashMap<String, String>) {
        // Propagate transitive dependencies first.
        if (needsObject || needsArray) needsValue = true
        if (needsValue) {
            needsObject = true
            needsArray = true
            needsString = true
            needsNumber = true
            needsBoolean = true
            needsNull = true
            needsWs = true
        }
        if (needsObject) {
            needsString = true
            needsWs = true
        }
        if (needsArray) {
            needsWs = true
        }

        if (needsValue) {
            target["value"] = "object | array | string | number | boolean | null"
        }
        if (needsObject) {
            target["object"] = "\"{\" ws (string ws \":\" ws value (ws \",\" ws string ws \":\" ws value)*)? ws \"}\""
        }
        if (needsArray) {
            target["array"] = "\"[\" ws (value (ws \",\" ws value)*)? ws \"]\""
        }
        if (needsString) {
            // Matches standard JSON strings with control chars excluded and valid JSON escapes.
            target["string"] = "\"\\\"\" ([^\"\\\\\\x7F\\x00-\\x1F] | \"\\\\\" ([\"\\\\bfnrt/] | \"u\" [0-9a-fA-F]{4}))* \"\\\"\""
        }
        if (needsNumber) {
            target["number"] = "\"-\"? (\"0\" | [1-9] [0-9]*) (\".\" [0-9]+)? ([eE] [-+]? [0-9]+)?"
        }
        if (needsInteger) {
            target["integer"] = "\"-\"? (\"0\" | [1-9] [0-9]*)"
        }
        if (needsBoolean) {
            target["boolean"] = "\"true\" | \"false\""
        }
        if (needsNull) {
            target["null"] = "\"null\""
        }
        if (needsWs) {
            target["ws"] = "[ \\t\\n\\r]*"
        }
    }

    private fun emitSchema(schema: JsonValue.Obj): String {
        val entries = schema.entries
        for (key in entries.keys) {
            if (key !in SUPPORTED_KEYWORDS && key !in IGNORED_ANNOTATION_KEYWORDS) {
                throw IllegalArgumentException("Unsupported JSON Schema keyword: '$key'")
            }
        }

        // Handle const first (exact literal match).
        if (entries.containsKey("const")) {
            val constVal = entries.getValue("const")
            return emitLiteralValue(constVal)
        }

        // Handle enum (non-empty list of literal values).
        if (entries.containsKey("enum")) {
            val enumVal = entries.getValue("enum")
            if (enumVal !is JsonValue.Arr || enumVal.items.isEmpty()) {
                throw IllegalArgumentException("'enum' must be a non-empty JSON array")
            }
            val alternatives = enumVal.items.map { emitLiteralValue(it) }.distinct()
            return if (alternatives.size == 1) {
                alternatives.single()
            } else {
                "(${alternatives.joinToString(" | ")})"
            }
        }

        val typeVal = entries["type"]
        val typeName = when {
            typeVal == null -> when {
                entries.containsKey("properties") || entries.containsKey("required") || entries.containsKey("additionalProperties") -> "object"
                entries.containsKey("items") -> "array"
                else -> null
            }
            typeVal is JsonValue.Str -> typeVal.value
            else -> throw IllegalArgumentException("'type' must be a string (union type arrays are not supported)")
        }

        if (typeName == null) {
            needsValue = true
            return "value"
        }

        return when (typeName) {
            "object" -> emitObjectSchema(entries)
            "array" -> emitArraySchema(entries)
            "string" -> {
                needsString = true
                "string"
            }
            "number" -> {
                needsNumber = true
                "number"
            }
            "integer" -> {
                needsInteger = true
                "integer"
            }
            "boolean" -> {
                needsBoolean = true
                "boolean"
            }
            "null" -> {
                needsNull = true
                "null"
            }
            else -> throw IllegalArgumentException("Unsupported JSON Schema type: '$typeName'")
        }
    }

    private fun emitObjectSchema(entries: Map<String, JsonValue>): String {
        val properties = LinkedHashMap<String, JsonValue.Obj>()
        val propsVal = entries["properties"]
        if (propsVal != null) {
            if (propsVal !is JsonValue.Obj) {
                throw IllegalArgumentException("'properties' must be a JSON object")
            }
            for ((propName, propSchema) in propsVal.entries) {
                if (propSchema !is JsonValue.Obj) {
                    throw IllegalArgumentException("Schema for property '$propName' must be a JSON object")
                }
                properties[propName] = propSchema
            }
        }

        val requiredSet = LinkedHashSet<String>()
        val reqVal = entries["required"]
        if (reqVal != null) {
            if (reqVal !is JsonValue.Arr) {
                throw IllegalArgumentException("'required' must be an array of property names")
            }
            for (item in reqVal.items) {
                if (item !is JsonValue.Str) {
                    throw IllegalArgumentException("'required' entries must be strings")
                }
                requiredSet += item.value
            }
        }

        val allowAdditional = when (val addl = entries["additionalProperties"]) {
            null -> false
            is JsonValue.Bool -> addl.value
            else -> throw IllegalArgumentException(
                "Unsupported 'additionalProperties' value: only boolean true/false is supported"
            )
        }

        if (!allowAdditional) {
            val missing = requiredSet.filter { it !in properties }
            if (missing.isNotEmpty()) {
                throw IllegalArgumentException(
                    "Required properties not declared in 'properties' while additionalProperties=false: $missing"
                )
            }
        }

        needsWs = true
        val requiredEntries = properties.entries.filter { it.key in requiredSet }
        val optionalEntries = properties.entries.filter { it.key !in requiredSet }

        if (properties.isEmpty()) {
            return if (allowAdditional) {
                needsObject = true
                "object"
            } else {
                "\"{\" ws \"}\""
            }
        }

        // Build key-value sub-rules for deterministic, readable GBNF.
        val requiredKvRules = requiredEntries.map { (key, propSchema) ->
            val valueExpr = emitSchema(propSchema)
            defineRule("kv", "${gbnfJsonStringLiteral(key)} ws \":\" ws $valueExpr")
        }
        val optionalKvRules = optionalEntries.map { (key, propSchema) ->
            val valueExpr = emitSchema(propSchema)
            defineRule("kv", "${gbnfJsonStringLiteral(key)} ws \":\" ws $valueExpr")
        }

        val extraKvRule = if (allowAdditional) {
            needsString = true
            needsValue = true
            defineRule("kv", "string ws \":\" ws value")
        } else {
            null
        }

        val body = if (requiredKvRules.isNotEmpty()) {
            val sb = StringBuilder()
            sb.append(requiredKvRules.joinToString(" ws \",\" ws "))
            for (opt in optionalKvRules) {
                sb.append(" (ws \",\" ws ").append(opt).append(")?")
            }
            if (extraKvRule != null) {
                sb.append(" (ws \",\" ws ").append(extraKvRule).append(")*")
            }
            sb.toString()
        } else {
            // No required properties: allow empty object, or any non-empty suffix of optional/extra keys.
            val allOptional = optionalKvRules
            if (allOptional.isEmpty()) {
                check(extraKvRule != null)
                "($extraKvRule (ws \",\" ws $extraKvRule)*)?"
            } else {
                val alternatives = mutableListOf<String>()
                for (i in allOptional.indices) {
                    val sb = StringBuilder(allOptional[i])
                    for (j in i + 1 until allOptional.size) {
                        sb.append(" (ws \",\" ws ").append(allOptional[j]).append(")?")
                    }
                    if (extraKvRule != null) {
                        sb.append(" (ws \",\" ws ").append(extraKvRule).append(")*")
                    }
                    alternatives += sb.toString()
                }
                if (extraKvRule != null) {
                    alternatives += "$extraKvRule (ws \",\" ws $extraKvRule)*"
                }
                "(${alternatives.joinToString(" | ")})?"
            }
        }

        return "\"{\" ws $body ws \"}\""
    }

    private fun emitArraySchema(entries: Map<String, JsonValue>): String {
        val itemsVal = entries["items"] ?: run {
            needsArray = true
            return "array"
        }
        if (itemsVal !is JsonValue.Obj) {
            throw IllegalArgumentException("'items' must be a JSON object schema (tuple schemas are not supported)")
        }
        needsWs = true
        val itemExpr = emitSchema(itemsVal)
        val itemRule = defineRule("item", itemExpr)
        return "\"[\" ws ($itemRule (ws \",\" ws $itemRule)*)? ws \"]\""
    }

    private fun emitLiteralValue(value: JsonValue): String = when (value) {
        is JsonValue.Str -> gbnfJsonStringLiteral(value.value)
        is JsonValue.Num -> "\"${escapeGbnfLiteralContent(value.raw)}\""
        is JsonValue.Bool -> if (value.value) "\"true\"" else "\"false\""
        is JsonValue.Null -> "\"null\""
        is JsonValue.Arr -> {
            needsWs = true
            if (value.items.isEmpty()) {
                "\"[\" ws \"]\""
            } else {
                val parts = value.items.joinToString(" ws \",\" ws ") { emitLiteralValue(it) }
                "\"[\" ws $parts ws \"]\""
            }
        }
        is JsonValue.Obj -> {
            needsWs = true
            if (value.entries.isEmpty()) {
                "\"{\" ws \"}\""
            } else {
                val parts = value.entries.entries.joinToString(" ws \",\" ws ") { (k, v) ->
                    "${gbnfJsonStringLiteral(k)} ws \":\" ws ${emitLiteralValue(v)}"
                }
                "\"{\" ws $parts ws \"}\""
            }
        }
    }

    /**
     * Emits a GBNF string literal that matches the exact JSON-encoded representation of [raw].
     * Handles quotes, backslashes, control characters, and Unicode escapes.
     */
    private fun gbnfJsonStringLiteral(raw: String): String {
        val jsonEncoded = buildString {
            append('"')
            for (ch in raw) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            append("\\u")
                            append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
            append('"')
        }
        return "\"${escapeGbnfLiteralContent(jsonEncoded)}\""
    }

    private fun escapeGbnfLiteralContent(content: String): String = buildString {
        for (ch in content) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private sealed interface JsonValue {
        data class Obj(val entries: LinkedHashMap<String, JsonValue>) : JsonValue
        data class Arr(val items: List<JsonValue>) : JsonValue
        data class Str(val value: String) : JsonValue
        data class Num(val raw: String) : JsonValue
        data class Bool(val value: Boolean) : JsonValue
        data object Null : JsonValue
    }

    /** Strict minimal JSON parser with clear syntax error messages. */
    private class JsonParser(private val s: String) {
        private var pos = 0

        fun parseRoot(): JsonValue {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != s.length) {
                throw IllegalArgumentException("Unexpected trailing content at index $pos in JSON Schema")
            }
            return value
        }

        private fun parseValue(): JsonValue {
            skipWs()
            if (pos >= s.length) {
                throw IllegalArgumentException("Unexpected end of JSON Schema at index $pos")
            }
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonValue.Str(parseString())
                't' -> {
                    expectLiteral("true")
                    JsonValue.Bool(true)
                }
                'f' -> {
                    expectLiteral("false")
                    JsonValue.Bool(false)
                }
                'n' -> {
                    expectLiteral("null")
                    JsonValue.Null
                }
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Invalid token '${s[pos]}' at index $pos in JSON Schema")
            }
        }

        private fun parseObject(): JsonValue.Obj {
            expectChar('{')
            skipWs()
            val map = LinkedHashMap<String, JsonValue>()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return JsonValue.Obj(map)
            }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at index $pos in JSON Schema object")
                }
                val key = parseString()
                skipWs()
                expectChar(':')
                val value = parseValue()
                map[key] = value
                skipWs()
                when {
                    pos >= s.length -> throw IllegalArgumentException("Unterminated object in JSON Schema")
                    s[pos] == ',' -> pos++
                    s[pos] == '}' -> {
                        pos++
                        return JsonValue.Obj(map)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos in JSON Schema object")
                }
            }
        }

        private fun parseArray(): JsonValue.Arr {
            expectChar('[')
            skipWs()
            val list = mutableListOf<JsonValue>()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return JsonValue.Arr(list)
            }
            while (true) {
                list += parseValue()
                skipWs()
                when {
                    pos >= s.length -> throw IllegalArgumentException("Unterminated array in JSON Schema")
                    s[pos] == ',' -> pos++
                    s[pos] == ']' -> {
                        pos++
                        return JsonValue.Arr(list)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos in JSON Schema array")
                }
            }
        }

        private fun parseString(): String {
            expectChar('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= s.length) {
                            throw IllegalArgumentException("Unterminated escape sequence in JSON string")
                        }
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) {
                                    throw IllegalArgumentException("Incomplete unicode escape at index ${pos - 1}")
                                }
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode escape '\\u$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' in JSON string")
                        }
                    }
                    c.code < 0x20 -> throw IllegalArgumentException("Unescaped control character in JSON string")
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string in JSON Schema")
        }

        private fun parseNumber(): JsonValue.Num {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length) throw IllegalArgumentException("Invalid number at index $start")
            if (s[pos] == '0') {
                pos++
            } else if (s[pos] in '1'..'9') {
                while (pos < s.length && s[pos].isDigit()) pos++
            } else {
                throw IllegalArgumentException("Invalid number at index $start")
            }
            if (pos < s.length && s[pos] == '.') {
                pos++
                if (pos >= s.length || !s[pos].isDigit()) {
                    throw IllegalArgumentException("Invalid fractional number at index $start")
                }
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || !s[pos].isDigit()) {
                    throw IllegalArgumentException("Invalid exponent in number at index $start")
                }
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            return JsonValue.Num(s.substring(start, pos))
        }

        private fun expectChar(expected: Char) {
            if (pos >= s.length || s[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at index $pos in JSON Schema")
            }
            pos++
        }

        private fun expectLiteral(literal: String) {
            if (!s.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at index $pos in JSON Schema")
            }
            pos += literal.length
        }

        private fun skipWs() {
            while (pos < s.length && s[pos] in " \t\n\r") pos++
        }
    }

    private companion object {
        val SUPPORTED_KEYWORDS = setOf(
            "type",
            "properties",
            "required",
            "additionalProperties",
            "items",
            "enum",
            "const"
        )

        val IGNORED_ANNOTATION_KEYWORDS = setOf(
            "title",
            "description",
            "\$schema",
            "\$comment",
            "default",
            "examples"
        )
    }
}
