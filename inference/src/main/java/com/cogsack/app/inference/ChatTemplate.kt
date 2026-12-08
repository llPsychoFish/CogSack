package com.cogsack.app.inference

object ChatTemplate {

    fun formatPrompt(
        messages: List<Pair<String, String>>,
        template: String = "chatml"
    ): String {
        return when (template) {
            "chatml" -> formatChatML(messages)
            "llama3" -> formatLlama3(messages)
            "gemma" -> formatGemma(messages)
            else -> formatChatML(messages)
        }
    }

    /**
     * Renders the GGUF's own template when it uses the subset [GgufChatTemplate]
     * supports, otherwise falls back to the built-in formatter for the family the
     * template belongs to (sniffed from its special-token markers), and finally to
     * ChatML. Never half-renders a prompt.
     */
    fun formatGgufPrompt(messages: List<Pair<String, String>>, ggufTemplate: String?): String {
        if (ggufTemplate == null) return formatPrompt(messages)
        GgufChatTemplate.render(ggufTemplate, messages)?.let { return it }
        return formatPrompt(messages, detectFamily(ggufTemplate))
    }

    internal fun detectFamily(template: String?): String = when {
        template == null -> "chatml"
        template.contains("<|start_header_id|>") -> "llama3"
        template.contains("<start_of_turn>") -> "gemma"
        else -> "chatml"
    }

    private fun formatChatML(messages: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        for ((role, content) in messages) {
            sb.append("<|im_start|>$role\n$content<|im_end|>\n")
        }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    private fun formatLlama3(messages: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        sb.append("<|begin_of_text|>")
        for ((role, content) in messages) {
            sb.append("<|start_header_id|>$role<|end_header_id|>\n\n$content<|eot_id|>")
        }
        sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
        return sb.toString()
    }

    private fun formatGemma(messages: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        sb.append("<bos>")
        for ((role, content) in messages) {
            sb.append("<start_of_turn>$role\n$content<end_of_turn>\n")
        }
        sb.append("<start_of_turn>model\n")
        return sb.toString()
    }
}