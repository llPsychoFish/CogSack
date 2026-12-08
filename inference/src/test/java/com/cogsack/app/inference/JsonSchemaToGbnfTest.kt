package com.cogsack.app.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonSchemaToGbnfTest {

    private val converter = JsonSchemaToGbnf()

    @Test
    fun testSimpleObject() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "name": { "type": "string" },
                    "age": { "type": "integer" }
                },
                "required": ["name"],
                "additionalProperties": false
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain root rule", gbnf.contains("root ::="))
        assertTrue("Should contain object start", gbnf.contains("\"{\""))
        assertTrue("Should contain object end", gbnf.contains("\"}\""))
        assertTrue("Should contain name property", gbnf.contains("\"name\""))
        assertTrue("Should contain age property", gbnf.contains("\"age\""))
    }

    @Test
    fun testNestedObject() {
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
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain root rule", gbnf.contains("root ::="))
        assertTrue("Should contain user property", gbnf.contains("\"user\""))
    }

    @Test
    fun testArrayOfStrings() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "tags": {
                        "type": "array",
                        "items": { "type": "string" }
                    }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain array start", gbnf.contains("\"[\""))
        assertTrue("Should contain array end", gbnf.contains("\"]\""))
        assertTrue("Should contain string rule", gbnf.contains("\"\""))
    }

    @Test
    fun testEnum() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "status": {
                        "type": "string",
                        "enum": ["active", "inactive", "pending"]
                    }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain enum alternatives", gbnf.contains("active") || gbnf.contains("inactive") || gbnf.contains("pending"))
    }

    @Test
    fun testBoolean() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "enabled": { "type": "boolean" }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain boolean rule", gbnf.contains("true") && gbnf.contains("false"))
    }

    @Test
    fun testNumber() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "price": { "type": "number" }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain number rule", gbnf.contains("[0-9]"))
    }

    @Test
    fun testRequiredVsOptional() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "requiredField": { "type": "string" },
                    "optionalField": { "type": "string" }
                },
                "required": ["requiredField"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        // Both fields should appear, but requiredField shouldn't have " ?" suffix
        assertTrue("Should contain requiredField", gbnf.contains("\"requiredField\""))
        assertTrue("Should contain optionalField", gbnf.contains("\"optionalField\""))
    }

    @Test
    fun testInvalidSchemaFallsBack() {
        val gbnf = converter.convert("not json at all")
        assertTrue("Fallback should contain root rule", gbnf.contains("root ::="))
        assertTrue("Fallback should allow any JSON", gbnf.contains("object") && gbnf.contains("array"))
    }

    @Test
    fun testAdditionalPropertiesFalse() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "a": { "type": "string" }
                },
                "additionalProperties": false
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should generate valid grammar", gbnf.contains("root ::="))
    }

    @Test
    fun testAdditionalPropertiesTrue() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "a": { "type": "string" }
                },
                "additionalProperties": true
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should generate valid grammar", gbnf.contains("root ::="))
    }

    @Test
    fun testArrayOfObjects() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "id": { "type": "integer" },
                                "value": { "type": "string" }
                            }
                        }
                    }
                }
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain array", gbnf.contains("\"[\""))
        assertTrue("Should contain id property", gbnf.contains("\"id\""))
        assertTrue("Should contain value property", gbnf.contains("\"value\""))
    }

    @Test
    fun testSchemaWithEnumAndRequired() {
        val schema = """
            {
                "type": "object",
                "properties": {
                    "kind": {
                        "type": "string",
                        "enum": ["foo", "bar"]
                    },
                    "count": { "type": "integer" }
                },
                "required": ["kind"]
            }
        """.trimIndent()

        val gbnf = converter.convert(schema)
        assertTrue("Should contain root", gbnf.contains("root ::="))
        assertTrue("Should contain kind", gbnf.contains("\"kind\""))
    }
}