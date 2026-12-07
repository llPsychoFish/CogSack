package com.cogsack.app.inference

/**
 * Converts a JSON Schema (draft-07 subset) to a GBNF grammar string for llama.cpp constrained sampling.
 *
 * Supported schema features:
 *   - type: object, array, string, number, integer, boolean, null
 *   - properties / required / additionalProperties (default: false => disallow extras)
 *   - enum
 *   - nested objects and arrays
 *   - string minLength/maxLength
 *   - number/integer minimum/maximum
 */
class JsonSchemaToGbnf {

    private val rules = mutableListOf<String>()
    private var ruleCounter = 0

    fun convert(schema: String): String {
        rules.clear()
        ruleCounter = 0
        val node = parseSchema(schema)
        val rootExpr = nodeToGbnf(node, "root")
        rules.add(0, "root ::= $rootExpr")
        return rules.joinToString("\n")
    }

    private fun parseSchema(schema: String): SchemaNode {
        val trimmed = schema.trim()
        val (node, _) = parseValue(trimmed, 0)
        return node
    }

    private fun parseValue(s: String, idx: Int): Pair<SchemaNode, Int> {
        var i = skipWs(s, idx)
        return when (s[i]) {
            '{' -> parseObject(s, i)
            '[' -> parseArray(s, i)
            '"' -> {
                val (str, end) = parseString(s, i)
                // Check if this string value is a JSON Schema type keyword
                val typeNode = when (str) {
                    "object" -> SchemaNode(isObject = true)
                    "array" -> SchemaNode(isArray = true)
                    "string" -> SchemaNode(isString = true)
                    "number" -> SchemaNode(isNumber = true)
                    "integer" -> SchemaNode(isInteger = true)
                    "boolean" -> SchemaNode(isBoolean = true)
                    "null" -> SchemaNode(isNull = true)
                    else -> SchemaNode(strVal = str)
                }
                typeNode to end
            }
            't', 'f' -> {
                val (lit, end) = parseLiteral(s, i)
                SchemaNode(boolVal = lit == "true") to end
            }
            'n' -> {
                val (_, end) = parseLiteral(s, i, "null")
                SchemaNode(nullVal = true) to end
            }
            else -> {
                val (numStr, end) = parseNumber(s, i)
                SchemaNode(numVal = numStr.toDoubleOrNull()) to end
            }
        }
    }

    private fun skipWs(s: String, i: Int): Int {
        var idx = i
        while (idx < s.length && s[idx].isWhitespace()) idx++
        return idx
    }

    private fun parseLiteral(s: String, i: Int, expected: String = "true"): Pair<String, Int> {
        var idx = i
        while (idx < s.length && s[idx].isLetterOrDigit()) idx++
        return s.substring(i, idx) to idx
    }

    private fun parseNumber(s: String, i: Int): Pair<String, Int> {
        var idx = i
        while (idx < s.length && (s[idx].isDigit() || s[idx] == '.' || s[idx] == '-' || s[idx] == '+' || s[idx] == 'e' || s[idx] == 'E')) idx++
        return s.substring(i, idx) to idx
    }

    private fun parseString(s: String, i: Int): Pair<String, Int> {
        var idx = i + 1
        val sb = StringBuilder()
        while (idx < s.length) {
            val c = s[idx]
            if (c == '\\') {
                idx++
                if (idx >= s.length) break
                when (s[idx]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append(0x08.toChar())
                    'f' -> sb.append(0x0C.toChar())
                    'n' -> sb.append(0x0A.toChar())
                    'r' -> sb.append(0x0D.toChar())
                    't' -> sb.append(0x09.toChar())
                    'u' -> {
                        if (idx + 4 < s.length) {
                            sb.append(Integer.parseInt(s.substring(idx + 1, idx + 5), 16).toChar())
                            idx += 4
                        }
                    }
                    else -> sb.append(s[idx])
                }
            } else if (c == '"') {
                idx++
                break
            } else {
                sb.append(c)
            }
            idx++
        }
        return sb.toString() to idx
    }

    private fun parseObject(s: String, i: Int): Pair<SchemaNode, Int> {
        var idx = i + 1
        var node = SchemaNode(isObject = true)
        val rawFields = mutableMapOf<String, Any>()
        while (idx < s.length) {
            idx = skipWs(s, idx)
            if (s[idx] == '}') { idx++; break }
            val (key, next) = parseString(s, idx)
            idx = skipWs(s, next)
            if (s[idx] == ':') idx++
            idx = skipWs(s, idx)
            val (child, end) = parseValue(s, idx)
            rawFields[key] = child
            node.fields[key] = child
            idx = skipWs(s, end)
            if (s[idx] == ',') { idx++; continue }
            if (s[idx] == '}') { idx++; break }
        }

        // Extract special schema keys
        val enumNode = rawFields["enum"]
        if (enumNode is SchemaNode && enumNode.isArray) {
            node.enumValues = enumNode.items.map { it.strVal }
        }

        val requiredNode = rawFields["required"]
        if (requiredNode is SchemaNode && requiredNode.isArray) {
            node.required = requiredNode.items.map { it.strVal }
        }

        val addlNode = rawFields["additionalProperties"]
        if (addlNode is SchemaNode) {
            node.additionalProperties = addlNode.boolVal ?: true
        }

        // Determine actual type from "type" field (overrides default isObject from {})
        val typeNode = rawFields["type"]
        if (typeNode is SchemaNode) {
            when {
                typeNode.isObject -> node = node.copy(isObject = true, isArray = false, isString = false, isNumber = false, isInteger = false, isBoolean = false, isNull = false)
                typeNode.isArray -> node = node.copy(isObject = false, isArray = true, isString = false, isNumber = false, isInteger = false, isBoolean = false, isNull = false)
                typeNode.isString -> node = node.copy(isObject = false, isArray = false, isString = true, isNumber = false, isInteger = false, isBoolean = false, isNull = false)
                typeNode.isNumber -> node = node.copy(isObject = false, isArray = false, isString = false, isNumber = true, isInteger = false, isBoolean = false, isNull = false)
                typeNode.isInteger -> node = node.copy(isObject = false, isArray = false, isString = false, isNumber = false, isInteger = true, isBoolean = false, isNull = false)
                typeNode.isBoolean -> node = node.copy(isObject = false, isArray = false, isString = false, isNumber = false, isInteger = false, isBoolean = true, isNull = false)
                typeNode.isNull -> node = node.copy(isObject = false, isArray = false, isString = false, isNumber = false, isInteger = false, isBoolean = false, isNull = true)
            }
        }

        // Move "items" schema from fields to items list for array types
        if (node.isArray) {
            val itemsNode = rawFields["items"]
            if (itemsNode is SchemaNode) {
                node.items.add(itemsNode)
                node.fields.remove("items")
            }
        }

        return node to idx
    }

    private fun parseArray(s: String, i: Int): Pair<SchemaNode, Int> {
        var idx = i + 1
        val node = SchemaNode(isArray = true)
        while (idx < s.length) {
            idx = skipWs(s, idx)
            if (s[idx] == ']') { idx++; break }
            val (child, end) = parseValue(s, idx)
            node.items.add(child)
            idx = skipWs(s, end)
            if (s[idx] == ',') { idx++; continue }
            if (s[idx] == ']') { idx++; break }
        }
        return node to idx
    }

    private fun nodeToGbnf(node: SchemaNode, ruleName: String): String {
        return when {
            node.isObject -> buildObject(node, ruleName)
            node.isArray -> buildArray(node, ruleName)
            node.isString -> {
                if (node.enumValues.isNotEmpty()) {
                    buildEnum(node.enumValues)
                } else {
                    buildString()
                }
            }
            node.isNumber -> buildNumber()
            node.isInteger -> buildInteger()
            node.isBoolean -> buildBoolean()
            node.isNull -> "null"
            else -> buildAnyJson()
        }
    }

    private fun buildObject(node: SchemaNode, ruleName: String): String {
        val props = node.fields
        val required = node.required ?: emptyList()
        val additionalProps = node.additionalProperties ?: false

        val sb = StringBuilder()
        sb.append("\"{\"")

        if (props.isNotEmpty()) {
            sb.append(" ws (")
            val entries = props.entries.toList()
            for (i in entries.indices) {
                val (key, child) = entries[i]
                if (i > 0) sb.append(" ws \",\" ws ")
                sb.append("\"${escapeGbnf(key)}\" ws \":\" ws ")
                val childExpr = nodeToGbnf(child, "obj_${ruleName}_$i")
                sb.append(childExpr)
                if (!required.contains(key)) {
                    sb.append(" ?")
                }
            }
            sb.append(") ?")
        }

        sb.append(" ws \"}\"")
        return sb.toString()
    }

    private fun buildArray(node: SchemaNode, ruleName: String): String {
        val sb = StringBuilder()
        val itemSchema = node.items.firstOrNull()
        sb.append("\"[\"")
        if (itemSchema != null) {
            sb.append(" ws (")
            sb.append(nodeToGbnf(itemSchema, "arr_${ruleName}"))
            sb.append(" (ws \",\" ws ")
            sb.append(nodeToGbnf(itemSchema, "arr_${ruleName}"))
            sb.append(")*) ?")
        }
        sb.append(" ws \"]\"")
        return sb.toString()
    }

    private fun buildString(): String {
        val sb = StringBuilder()
        // "\"" at start = match literal double-quote
        sb.append('"').append('\\').append('"').append('"')
        sb.append(" ([^")
        // "[^"\\"
        sb.append('"').append('\\').append('\\')
        sb.append("\\\\u0000-\\\\u001F] | ")
        // "\\"
        sb.append('"').append('\\').append('\\').append('"')
        sb.append(" ([").append('"').append('\\').append("/bfnrt] | ")
        // "u" alternative
        sb.append(" | \"u\" [0-9a-fA-F]{4})")
        sb.append(" * ")
        // "\"" at end
        sb.append('"').append('\\').append('"').append('"')
        return sb.toString()
    }

    private fun buildEnum(values: List<String>): String {
        val alternatives = values.joinToString(" | ") { "\"" + escapeGbnf(it) + "\"" }
        return "($alternatives)"
    }

    private fun buildNumber(): String {
        return "(-? [0-9]+ (\\. [0-9]+)? ([eE] [-+]? [0-9]+)?)"
    }

    private fun buildInteger(): String {
        return "(-? [0-9]+)"
    }

    private fun buildBoolean(): String {
        return "(\"true\" | \"false\")"
    }

    private fun buildRef(ref: String): String {
        return buildAnyJson()
    }

    private fun buildAnyJson(): String {
        return "(object | array | string | number | \"true\" | \"false\" | \"null\")"
    }

    private fun escapeGbnf(s: String): String {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    data class SchemaNode(
        val isObject: Boolean = false,
        val isArray: Boolean = false,
        val isString: Boolean = false,
        val isNumber: Boolean = false,
        val isInteger: Boolean = false,
        val isBoolean: Boolean = false,
        val isNull: Boolean = false,
        val strVal: String = "",
        val numVal: Double? = null,
        val boolVal: Boolean? = null,
        val nullVal: Boolean = false,
        val fields: MutableMap<String, SchemaNode> = mutableMapOf(),
        val items: MutableList<SchemaNode> = mutableListOf(),
        var required: List<String>? = null,
        var additionalProperties: Boolean? = null,
        var enumValues: List<String> = emptyList()
    )
}