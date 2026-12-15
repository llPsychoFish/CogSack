package com.cogsack.app.inference

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsonSchemaToGbnfTest {

    private val converter = JsonSchemaToGbnf()

    /**
     * Validates structural invariants of generated GBNF:
     * - `root` rule exists
     * - every referenced rule identifier is defined
     * - parentheses and brackets are balanced outside string literals/character classes
     * - no empty alternatives (`||`, `(|`, `|)`)
     */
    private fun assertValidGbnf(gbnf: String) {
        val defined = linkedMapOf<String, String>()
        for (rawLine in gbnf.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val sep = line.indexOf("::=")
            assertTrue("Rule line missing '::=': $line", sep > 0)
            val name = line.substring(0, sep).trim()
            val body = line.substring(sep + 3).trim()
            assertTrue("Rule '$name' has empty body", body.isNotEmpty())
            defined[name] = body
        }

        assertTrue("Grammar must define 'root'", defined.containsKey("root"))

        for ((name, body) in defined) {
            var inQuote = false
            var inClass = false
            var inBrace = false
            var escaped = false
            var parenDepth = 0
            val ident = StringBuilder()
            val strippedForAlts = StringBuilder()

            fun flushIdent() {
                if (ident.isNotEmpty()) {
                    val ref = ident.toString()
                    assertTrue("Rule '$name' references undefined rule '$ref' in:\n$gbnf", defined.containsKey(ref))
                    ident.clear()
                }
            }

            for (ch in body) {
                if (escaped) {
                    escaped = false
                    continue
                }
                if (inQuote) {
                    if (ch == '\\') escaped = true
                    else if (ch == '"') {
                        inQuote = false
                        strippedForAlts.append("LIT")
                    }
                    continue
                }
                if (inClass) {
                    if (ch == '\\') escaped = true
                    else if (ch == ']') {
                        inClass = false
                        strippedForAlts.append("CLS")
                    }
                    continue
                }
                if (inBrace) {
                    if (ch == '}') {
                        inBrace = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> {
                        flushIdent()
                        inQuote = true
                    }
                    '[' -> {
                        flushIdent()
                        inClass = true
                    }
                    '{' -> {
                        flushIdent()
                        inBrace = true
                    }
                    '(' -> {
                        flushIdent()
                        parenDepth++
                        strippedForAlts.append(ch)
                    }
                    ')' -> {
                        flushIdent()
                        parenDepth--
                        assertTrue("Unbalanced ')' in rule '$name': $body", parenDepth >= 0)
                        strippedForAlts.append(ch)
                    }
                    '|' -> {
                        flushIdent()
                        strippedForAlts.append(ch)
                    }
                    else -> {
                        if (ch.isLetterOrDigit() || ch == '_' || ch == '-') {
                            ident.append(ch)
                            strippedForAlts.append('x')
                        } else {
                            flushIdent()
                            strippedForAlts.append(ch)
                        }
                    }
                }
            }
            flushIdent()
            assertFalse("Unclosed string literal in rule '$name': $body", inQuote)
            assertFalse("Unclosed character class in rule '$name': $body", inClass)
            assertFalse("Unclosed repetition brace in rule '$name': $body", inBrace)
            assertTrue("Unbalanced '(' in rule '$name': $body", parenDepth == 0)

            val compact = strippedForAlts.toString().replace(Regex("\\s+"), "")
            assertFalse("Empty alternative '||' in rule '$name': $body", compact.contains("||"))
            assertFalse("Empty alternative '(|' in rule '$name': $body", compact.contains("(|"))
            assertFalse("Empty alternative '|)' in rule '$name': $body", compact.contains("|)"))
        }
    }

    private fun assertNoSchemaKeywordsAsKeys(gbnf: String) {
        for (kw in listOf("type", "properties", "required", "additionalProperties", "items", "enum", "const")) {
            assertFalse(
                "Schema keyword '$kw' must not be emitted as a literal JSON key:\n$gbnf",
                gbnf.contains("\\\"$kw\\\"")
            )
        }
    }

    private fun assertThrowsIllegalArg(schema: String, reason: String) {
        try {
            val gbnf = converter.convert(schema)
            fail("Expected IllegalArgumentException ($reason), but got:\n$gbnf")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun simpleObjectWithRequiredProperties() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "name": { "type": "string" },
                    "age": { "type": "integer" }
                },
                "required": ["name", "age"],
                "additionalProperties": false
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue(gbnf.contains("\\\"name\\\""))
        assertTrue(gbnf.contains("\\\"age\\\""))
        val rootLine = gbnf.lines().first { it.startsWith("root ::=") }
        assertFalse("Required-only object must not wrap body in optional group", rootLine.contains(")?"))
    }

    @Test
    fun objectWithRequiredAndOptionalProperties() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "answer": { "type": "string" },
                    "note": { "type": "string" },
                    "ok": { "type": "boolean" }
                },
                "required": ["answer", "ok"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        val rootLine = gbnf.lines().first { it.startsWith("root ::=") }
        assertTrue("Optional property should be wrapped in (ws \",\" ws kv_X)?", rootLine.contains(")?"))
        assertTrue(gbnf.contains("kv_1 ::=") && gbnf.contains("kv_2 ::=") && gbnf.contains("kv_3 ::="))
    }

    @Test
    fun objectWithOnlyOptionalProperties() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "a": { "type": "string" },
                    "b": { "type": "integer" }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        val rootLine = gbnf.lines().first { it.startsWith("root ::=") }
        assertTrue(rootLine.contains(")?"))
    }

    @Test
    fun nestedObjects() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "user": {
                        "type": "object",
                        "properties": {
                            "name": { "type": "string" },
                            "email": { "type": "string" }
                        },
                        "required": ["name"]
                    }
                },
                "required": ["user"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue(gbnf.contains("\\\"user\\\""))
        assertTrue(gbnf.contains("\\\"name\\\""))
        assertTrue(gbnf.contains("\\\"email\\\""))
    }

    @Test
    fun arraysAndArrayItems() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "tags": {
                        "type": "array",
                        "items": { "type": "string" }
                    },
                    "rows": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "id": { "type": "integer" },
                                "value": { "type": "number" }
                            },
                            "required": ["id"]
                        }
                    }
                },
                "required": ["tags", "rows"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue(gbnf.contains("\\\"tags\\\""))
        assertTrue(gbnf.contains("\\\"rows\\\""))
        assertTrue(gbnf.contains("\\\"id\\\""))
        assertTrue(gbnf.contains("\\\"value\\\""))
    }

    @Test
    fun stringsWithEscapedCharacters() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "quote\"key": { "type": "string" }
                },
                "required": ["quote\"key"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue("Escaped quote in key should be preserved", gbnf.contains("quote\\\\\\\"key"))
        assertTrue("String rule must handle escapes", gbnf.contains("bfnrt"))
    }

    @Test
    fun primitiveTypesNumberIntegerBooleanNull() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "n": { "type": "number" },
                    "i": { "type": "integer" },
                    "b": { "type": "boolean" },
                    "z": { "type": "null" }
                },
                "required": ["n", "i", "b", "z"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue(gbnf.contains("number ::="))
        assertTrue(gbnf.contains("integer ::="))
        assertTrue(gbnf.contains("boolean ::= \"true\" | \"false\""))
        assertTrue(gbnf.contains("null ::= \"null\""))
    }

    @Test
    fun enumAndConst() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "status": { "type": "string", "enum": ["active", "inactive", "pending"] },
                    "kind": { "const": "ping\n\"ok\"" },
                    "version": { "const": 2 },
                    "enabled": { "const": true },
                    "empty": { "const": null }
                },
                "required": ["status", "kind", "version", "enabled", "empty"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue(gbnf.contains("active") && gbnf.contains("inactive") && gbnf.contains("pending"))
        assertTrue(gbnf.contains("\"2\""))
        assertTrue(gbnf.contains("\"true\""))
        assertTrue(gbnf.contains("\"null\""))
    }

    @Test
    fun emptyObjects() {
        val closed = converter.convert("""{ "type": "object", "properties": {}, "additionalProperties": false }""")
        assertValidGbnf(closed)
        assertTrue(closed.contains("\"{\" ws \"}\""))

        val open = converter.convert("""{ "type": "object", "additionalProperties": true }""")
        assertValidGbnf(open)
        assertTrue(open.contains("object ::="))
    }

    @Test
    fun additionalPropertiesTrueAllowsExtraKeys() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "a": { "type": "string" }
                },
                "required": ["a"],
                "additionalProperties": true
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertValidGbnf(gbnf)
        assertNoSchemaKeywordsAsKeys(gbnf)
        assertTrue("Expected repetition for additionalProperties=true", gbnf.contains(")*"))
    }

    @Test
    fun rejectsUnsupportedSchemaFeatures() {
        assertThrowsIllegalArg("""{ "${'$'}ref": "#/definitions/Foo" }""", "\$ref")
        assertThrowsIllegalArg("""{ "oneOf": [ { "type": "string" } ] }""", "oneOf")
        assertThrowsIllegalArg("""{ "type": "string", "minLength": 1 }""", "minLength")
        assertThrowsIllegalArg("""{ "type": "string", "pattern": "^a+$" }""", "pattern")
        assertThrowsIllegalArg("""{ "type": "integer", "minimum": 0 }""", "minimum")
        assertThrowsIllegalArg("""{ "type": "object", "additionalProperties": { "type": "string" } }""", "additionalProperties schema")
        assertThrowsIllegalArg("""{ "type": ["string", "null"] }""", "union type array")
    }

    @Test
    fun rejectsInvalidSchemaInput() {
        assertThrowsIllegalArg("", "empty")
        assertThrowsIllegalArg("not json at all", "invalid json")
        assertThrowsIllegalArg("[]", "non-object root")
        assertThrowsIllegalArg("""{ "type": "object", "properties": {}, "required": ["missing"] }""", "undeclared required")
        assertThrowsIllegalArg("""{ "type": "string", "enum": [] }""", "empty enum")
        assertThrowsIllegalArg("""{ "type": "object", "properties": { "a": "string" } }""", "property schema not object")
    }
}
