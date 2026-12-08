package com.cogsack.app.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GgufChatTemplateTest {

    private val messages = listOf(
        "system" to "You are helpful.",
        "user" to "Hello"
    )

    @Test
    fun rendersTemplateThatMatchesChatMl() {
        val template = "{% for message in messages %}<|im_start|>{{ message.role }}\n" +
            "{{ message.content }}<|im_end|>\n{% endfor %}" +
            "{% if add_generation_prompt %}<|im_start|>assistant\n{% endif %}"

        assertEquals(
            ChatTemplate.formatPrompt(messages, "chatml"),
            ChatTemplate.formatGgufPrompt(messages, template)
        )
        assertEquals(
            ChatTemplate.formatPrompt(messages, "chatml"),
            GgufChatTemplate.render(template, messages)
        )
    }

    @Test
    fun supportsBracketSyntaxAndRoleConditionals() {
        val template = "{% for message in messages %}" +
            "{% if message['role'] == 'user' %}U:{{ message['content'] }}\n" +
            "{% else %}S:{{ message.content }}\n{% endif %}{% endfor %}"

        assertEquals("S:You are helpful.\nU:Hello\n", GgufChatTemplate.render(template, messages))
    }

    @Test
    fun trimMarkersRemoveSurroundingNewlines() {
        val template = "{% for message in messages -%}\n{{ message.content }}\n{%- endfor %}"

        assertEquals("You are helpful.Hello", GgufChatTemplate.render(template, messages))
    }

    @Test
    fun ignoresCommentsAndEmptyBosEos() {
        val template = "{# header #}{{ bos_token }}{% for message in messages %}" +
            "{{ message.content }}{% endfor %}{{ eos_token }}"

        assertEquals("You are helpful.Hello", GgufChatTemplate.render(template, messages))
    }

    @Test
    fun unsupportedConstructsReturnNull() {
        // String concatenation inside an expression is beyond the supported subset.
        val concatenation = "{% for message in messages %}{{ '<|x|>' + message['role'] }}{% endfor %}"
        // `set`/`messages[0]`/filters are equally unsupported.
        val setAndIndex = "{% set x = 1 %}{{ messages[0]['content'] }}"
        val filter = "{% for message in messages %}{{ message.content | upper }}{% endfor %}"

        assertNull(GgufChatTemplate.render(concatenation, messages))
        assertNull(GgufChatTemplate.render(setAndIndex, messages))
        assertNull(GgufChatTemplate.render(filter, messages))
    }

    @Test
    fun unsupportedTemplateFallsBackToTheFamilyItBelongsTo() {
        val llama3Template = "{% set x = 1 %}<|begin_of_text|>" +
            "<|start_header_id|>user<|end_header_id|>\n\n{{ messages[0]['content'] }}"

        assertEquals(
            ChatTemplate.formatPrompt(messages, "llama3"),
            ChatTemplate.formatGgufPrompt(messages, llama3Template)
        )
    }

    @Test
    fun gemmaTemplatesAreDetected() {
        val gemmaTemplate = "{% set x = 1 %}<bos><start_of_turn>user\n{{ messages[0]['content'] }}"

        assertEquals(
            ChatTemplate.formatPrompt(messages, "gemma"),
            ChatTemplate.formatGgufPrompt(messages, gemmaTemplate)
        )
    }

    @Test
    fun unknownTemplateFallsBackToChatMl() {
        assertEquals(
            ChatTemplate.formatPrompt(messages, "chatml"),
            ChatTemplate.formatGgufPrompt(messages, "{% set x = 1 %}nothing recognisable")
        )
    }

    @Test
    fun missingTemplateUsesChatMl() {
        assertEquals(
            ChatTemplate.formatPrompt(messages, "chatml"),
            ChatTemplate.formatGgufPrompt(messages, null)
        )
    }

    @Test
    fun emptyMessageListStillEmitsGenerationPrompt() {
        val template = "{% for message in messages %}{{ message.content }}{% endfor %}" +
            "{% if add_generation_prompt %}ASSISTANT:{% endif %}"

        assertEquals("ASSISTANT:", GgufChatTemplate.render(template, emptyList()))
    }
}
