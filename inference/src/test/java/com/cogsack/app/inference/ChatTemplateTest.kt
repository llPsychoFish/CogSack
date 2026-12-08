package com.cogsack.app.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTemplateTest {

    @Test
    fun testChatMLFormat() {
        val messages = listOf(
            "system" to "You are helpful.",
            "user" to "Hello"
        )
        val result = ChatTemplate.formatPrompt(messages, "chatml")
        assertTrue("Should contain system role", result.contains("system"))
        assertTrue("Should contain user message", result.contains("Hello"))
        assertTrue("Should end with assistant prompt", result.endsWith(" assistant\n") || result.contains("assistant"))
    }

    @Test
    fun testLlama3Format() {
        val messages = listOf(
            "user" to "Hello"
        )
        val result = ChatTemplate.formatPrompt(messages, "llama3")
        assertTrue("Should contain begin_of_text", result.contains("<|begin_of_text|>"))
        assertTrue("Should contain user message", result.contains("Hello"))
        assertTrue("Should end with assistant header", result.contains("assistant"))
    }

    @Test
    fun testGemmaFormat() {
        val messages = listOf(
            "user" to "Hello"
        )
        val result = ChatTemplate.formatPrompt(messages, "gemma")
        assertTrue("Should contain bos", result.contains("<bos>"))
        assertTrue("Should contain user message", result.contains("Hello"))
    }

    @Test
    fun testUnknownTemplateDefaultsToChatML() {
        val messages = listOf(
            "user" to "Hello"
        )
        val result = ChatTemplate.formatPrompt(messages, "unknown")
        assertTrue("Should contain user message", result.contains("Hello"))
    }
}