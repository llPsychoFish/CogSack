package com.cogsack.app.ui.chat

import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.model.ConversationMode
import com.cogsack.app.data.model.ConversationUiModel
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import com.cogsack.app.data.repository.ConversationRepository
import com.cogsack.app.data.repository.MessageRepository
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelMetadata
import com.cogsack.app.inference.NativeApi
import com.cogsack.app.inference.RamFitEstimate
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory stand-ins: the JVM has no Room and no llama.cpp. */

class FakeConversationRepository(private val clock: Clock = Clock { 0L }) : ConversationRepository {

    val created = mutableListOf<ConversationUiModel>()
    private val rows = mutableMapOf<Long, ConversationUiModel>()
    private var nextId = 1L

    override fun observeAll(): Flow<List<ConversationUiModel>> =
        MutableStateFlow(rows.values.toList())

    override fun observe(id: Long): Flow<ConversationUiModel?> =
        MutableStateFlow(rows[id])

    override suspend fun create(title: String, mode: ConversationMode, modelId: String): Long {
        val id = nextId++
        val now = clock.nowMillis()
        val row = ConversationUiModel(id, title, mode, modelId, null, now, now)
        rows[id] = row
        created += row
        return id
    }

    override suspend fun rename(id: Long, title: String) {
        rows[id] = rows.getValue(id).copy(title = title)
    }

    override suspend fun touch(id: Long) = Unit

    override suspend fun delete(id: Long) {
        rows.remove(id)
    }

    override suspend fun getById(id: Long): ConversationUiModel? = rows[id]
}

class FakeMessageRepository(private val clock: Clock = Clock { 0L }) : MessageRepository {

    private val rows = mutableMapOf<Long, MutableStateFlow<List<MessageUiModel>>>()
    private var nextId = 1L
    private val now = MutableStateFlow(0L)

    /** Every content written by [updateContent], in order. */
    val updates = CopyOnWriteArrayList<String>()

    private fun flowFor(conversationId: Long): MutableStateFlow<List<MessageUiModel>> =
        rows.getOrPut(conversationId) { MutableStateFlow(emptyList()) }

    override fun observeByConversation(conversationId: Long): Flow<List<MessageUiModel>> =
        flowFor(conversationId)

    override suspend fun append(
        conversationId: Long,
        role: MessageRole,
        content: String,
        toolCallsJson: String?
    ): Long {
        val id = nextId++
        val message = MessageUiModel(id, conversationId, role, content, toolCallsJson, clock.nowMillis())
        flowFor(conversationId).update { it + message }
        return id
    }

    override suspend fun updateContent(messageId: Long, content: String) {
        updates += content
        rows.values.forEach { flow ->
            flow.update { list -> list.map { if (it.id == messageId) it.copy(content = content) else it } }
        }
    }

    override suspend fun latest(conversationId: Long): MessageUiModel? =
        flowFor(conversationId).value.lastOrNull()

    override suspend fun count(conversationId: Long): Int = flowFor(conversationId).value.size

    override suspend fun deleteAllForConversation(conversationId: Long) {
        flowFor(conversationId).value = emptyList()
    }
}

class FakeModelCatalog(
    var models: List<ModelMetadata> = listOf(model()),
    var fit: RamFitEstimate = RamFitEstimate(
        modelSizeBytes = 500L * 1024 * 1024,
        estimatedRamBytes = 700L * 1024 * 1024,
        availableRamBytes = 3L * 1024 * 1024 * 1024,
        fits = true,
        recommendation = "Comfortable fit"
    )
) : ModelCatalog {
    override fun listModels(): List<ModelMetadata> = models
    override fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate = fit

    companion object {
        fun model(path: String = "/models/tiny.gguf", name: String = "tiny"): ModelMetadata =
            ModelMetadata(
                path = path,
                name = name,
                sizeBytes = 500L * 1024 * 1024,
                blockCount = 16,
                embeddingLength = 1024,
                // A real ChatML GGUF template, inside the subset GgufChatTemplate renders.
                chatTemplate = "{% for message in messages %}<|im_start|>{{ message.role }}\n" +
                    "{{ message.content }}<|im_end|>\n{% endfor %}" +
                    "{% if add_generation_prompt %}<|im_start|>assistant\n{% endif %}"
            )

        fun estimate(fits: Boolean, estimated: Long, available: Long = 3L * 1024 * 1024 * 1024) =
            RamFitEstimate(
                modelSizeBytes = 500L * 1024 * 1024,
                estimatedRamBytes = estimated,
                availableRamBytes = available,
                fits = fits,
                recommendation = ""
            )
    }
}

/**
 * Streams a fixed script on the calling thread, like the real JNI callback does.
 * [blockUntilCancelled] mimics a long generation so cancellation can be observed.
 */
class FakeNative(
    private val pieces: List<String> = emptyList(),
    private val result: Int = 0,
    private val blockUntilCancelled: Boolean = false,
    private val loadSucceeds: Boolean = true,
    private val lastError: Int = 0
) : NativeApi {

    val prompts = CopyOnWriteArrayList<String>()
    val grammars = CopyOnWriteArrayList<String>()

    @Volatile
    var cancelCalled = false

    @Volatile
    var loadCalls = 0

    @Volatile
    var unloadCalls = 0

    override fun loadModel(path: String, nCtx: Int): Boolean {
        loadCalls++
        return loadSucceeds
    }

    override fun generate(prompt: String, maxTokens: Int): String = ""

    override fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String = ""

    override fun generateStreaming(
        prompt: String,
        maxTokens: Int,
        grammar: String,
        onToken: (String) -> Unit
    ): Int {
        prompts += prompt
        grammars += grammar
        if (blockUntilCancelled) {
            var index = 0
            while (!cancelCalled) {
                onToken("tok$index ")
                index++
                Thread.sleep(1)
            }
            return 0
        }
        pieces.forEach(onToken)
        return result
    }

    override fun cancel() {
        cancelCalled = true
    }

    override fun unload() {
        unloadCalls++
    }

    override fun stats(): String =
        """{"prompt_ms":12.5,"tokens_per_sec":21.0,"n_tokens":42,"n_prompt":7}"""

    override fun nativeLastError(): Int = lastError
}

/** Advances on every read, so the flush throttle is exercisable without sleeping. */
class AdvancingClock(private val stepMs: Long) : Clock {
    private var now = 0L
    override fun nowMillis(): Long {
        now += stepMs
        return now
    }
}

class FrozenClock(private val value: Long = 1_000L) : Clock {
    override fun nowMillis(): Long = value
}
