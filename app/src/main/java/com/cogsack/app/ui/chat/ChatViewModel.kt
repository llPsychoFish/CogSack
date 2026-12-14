package com.cogsack.app.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cogsack.app.core.model.SearchHit
import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.model.ConversationMode
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import com.cogsack.app.data.repository.ConversationRepository
import com.cogsack.app.data.repository.MessageRepository
import com.cogsack.app.inference.ChatTemplate
import com.cogsack.app.inference.EngineState
import com.cogsack.app.inference.GenerationStats
import com.cogsack.app.inference.LlamaEngine
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelInfo
import com.cogsack.app.inference.ModelMetadata
import com.cogsack.app.inference.RamFitEstimate
import com.cogsack.app.inference.SamplerParams
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the chat screen draws.
 *
 * The plan sketched a sealed Loading/Ready/Error/Oom hierarchy; a single state
 * object is used instead because streaming updates one field per token and a
 * sealed tree would rebuild `Ready` from scratch each time (and lose `messages`
 * whenever an error banner is shown next to a finished conversation).
 *
 * [messages] is Room's list with the in-flight assistant row overlaid with
 * [streamingText], so the UI never has to merge the two itself.
 */
data class ChatUiState(
    val conversationId: Long? = null,
    val messages: List<MessageUiModel> = emptyList(),
    val streamingMessageId: Long? = null,
    val streamingText: String = "",
    val stats: GenerationStats? = null,
    /** Transient, user-dismissable failure (load error, native error, …). */
    val error: String? = null,
    val oom: OomError? = null,
    /** Whether a model is currently loaded in the engine. */
    val modelLoaded: Boolean = false,
    /** Whether web search is enabled for this conversation. */
    val searchEnabled: Boolean = false,
    /** Search results from the last search (for citations). */
    val searchResults: List<SearchHit> = emptyList(),
    /** Mapping from citation number (1-based) to SearchHit. */
    val citations: Map<Int, SearchHit> = emptyMap(),
    /** Current search state for UI indicator. */
    val searchState: SearchState = SearchState.Idle,
    /** The query used for the current/last search. */
    val lastSearchQuery: String? = null,
) {
    val isGenerating: Boolean get() = streamingMessageId != null
}

/** A model that cannot be loaded without exhausting this device's memory. */
data class OomError(
    val modelName: String,
    val estimatedRamBytes: Long,
    val availableRamBytes: Long
)

/** Search state for the Ask mode UI indicator. */
sealed interface SearchState {
    data class Searching(val query: String) : SearchState
    data class Fetching(val url: String) : SearchState
    data class UsingFallback(val query: String, val provider: String) : SearchState
    data class Offline(val reason: String) : SearchState
    object Idle : SearchState
}

/**
 * Owns one chat: conversation creation, prompt assembly, streaming and persistence.
 *
 * Streaming is written to Room on a throttle instead of once per token: at 20–30
 * tok/s a write per token keeps the SQLite writer busy and shows up as jank. The
 * text lives in [ChatUiState.streamingText] between flushes, and the last write is
 * guaranteed on completion, cancellation and failure.
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val conversations: ConversationRepository,
    private val messages: MessageRepository,
    private val engine: LlamaEngine,
    private val catalog: ModelCatalog,
    private val clock: Clock,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    private var conversationId: Long? = savedStateHandle.get<Long>(KEY_CONVERSATION_ID)

    private val _state = MutableStateFlow(ChatUiState(conversationId = conversationId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var generationJob: Job? = null

    init {
        conversationId?.let(::observeMessages)
    }

    fun send(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty() || _state.value.isGenerating) return
        generationJob = viewModelScope.launch { generate(text) }
    }

    /** Stops the native decode loop; the partial answer is kept. */
    fun stop() {
        engine.cancel()
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun dismissOom() {
        _state.update { it.copy(oom = null) }
    }

    private fun observeMessages(id: Long) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            messages.observeByConversation(id).collect { rows ->
                _state.update { current -> current.copy(messages = rows).withStreamingText(current.streamingText) }
            }
        }
    }

    private suspend fun generate(userText: String) {
        val model = resolveModel()
        if (model == null) {
            _state.update { it.copy(error = NO_MODEL_MESSAGE) }
            return
        }

        // Pre-flight gate: never hand an oversized model to llama.cpp. A failed
        // load normally surfaces as the low-memory killer on a 3.8 GB device.
        val fit = catalog.estimateRamFit(model)
        if (!fit.fits) {
            _state.update { it.copy(oom = fit.toOomError(model)) }
            return
        }

        val id = ensureConversation(userText, model)
        // Read history before appending, so the prompt is "everything said so far"
        // and does not include this turn twice.
        val history = messages.observeByConversation(id).first()
        messages.append(id, MessageRole.USER, userText)

        val prompt = ChatTemplate.formatGgufPrompt(
            history.toTemplateTurns() + (MessageRole.USER.storage to userText),
            model.chatTemplate
        )

        if (!loadModel(model, fit)) return

        val assistantId = messages.append(id, MessageRole.ASSISTANT, "")
        _state.update {
            it.copy(streamingMessageId = assistantId, streamingText = "", stats = null, error = null)
        }

        val answer = StringBuilder()
        var lastFlushAt = clock.nowMillis()
        try {
            engine.generateStreaming(prompt, SamplerParams(maxTokens = MAX_NEW_TOKENS)).collect { piece ->
                answer.append(piece)
                val partial = answer.toString()
                _state.update { it.withStreamingText(partial) }
                val now = clock.nowMillis()
                if (now - lastFlushAt >= STREAM_FLUSH_INTERVAL_MS) {
                    lastFlushAt = now
                    messages.updateContent(assistantId, partial)
                }
            }
            _state.update { it.copy(stats = engine.stats()) }
        } catch (t: CancellationException) {
            // stop()/onCleared: keep what the model produced before we tear down.
            throw t
        } catch (t: IOException) {
            val msg = t.message ?: GENERATION_FAILED_MESSAGE
            val code = extractErrorCode(msg)
            val friendly = if (code != null) engine.errorMessage(code) else msg
            _state.update { it.copy(error = friendly) }
        } finally {
            // Runs on cancellation too, where the scope is already dead.
            withContext(NonCancellable) {
                messages.updateContent(assistantId, answer.toString())
            }
            _state.update {
                it.copy(streamingMessageId = null, streamingText = "").withStreamingText("")
            }
        }
    }

    /**
     * Prefers the conversation's own model, then the one the Models screen passed
     * in, then whatever is installed (single-model devices are the Phase 2 case).
     */
    private suspend fun resolveModel(): ModelMetadata? {
        val installed = catalog.listModels()
        if (installed.isEmpty()) return null
        val wanted = conversationId?.let { conversations.getById(it)?.modelId }
            ?: savedStateHandle.get<String>(KEY_MODEL_PATH)
        return installed.firstOrNull { it.path == wanted }
            ?: installed.first().also { savedStateHandle[KEY_MODEL_PATH] = it.path }
    }

    private suspend fun ensureConversation(titleSeed: String, model: ModelMetadata): Long {
        conversationId?.let { return it }
        val id = conversations.create(
            title = titleSeed.replace(WHITESPACE, " ").trim().take(TITLE_MAX_CHARS),
            mode = ConversationMode.CHAT,
            modelId = model.path
        )
        conversationId = id
        savedStateHandle[KEY_CONVERSATION_ID] = id
        _state.update { it.copy(conversationId = id) }
        observeMessages(id)
        return id
    }

    private suspend fun loadModel(model: ModelMetadata, fit: RamFitEstimate): Boolean {
        val loaded = engine.state as? EngineState.Loaded
        if (loaded?.modelPath == model.path) {
            _state.update { it.copy(modelLoaded = true) }
            return true
        }
        if (loaded != null) engine.unload()

        val ok = try {
            engine.loadModel(ModelInfo(path = model.path, nCtx = model.nCtx, nThreads = model.nThreads))
        } catch (e: OutOfMemoryError) {
            // Defensive only: llama.cpp mmaps, so a too-large model normally fails inside loadModel().
            false
        }
        if (ok) {
            _state.update { it.copy(modelLoaded = true) }
            return true
        }

        if (fit.estimatedRamBytes * 10 > fit.availableRamBytes * 7) {
            _state.update { it.copy(oom = fit.toOomError(model)) }
        } else {
            _state.update { it.copy(error = "Could not load ${model.name}. The file may be incomplete or corrupt.") }
        }
        return false
    }

    override fun onCleared() {
        generationJob?.cancel()
        engine.cancel()
        _state.update { it.copy(modelLoaded = false) }
        // viewModelScope is already cancelled here, so unloading needs its own scope.
        // The native model is process-global; leaving it resident would keep the RAM.
        CoroutineScope(Dispatchers.IO).launch { engine.unload() }
    }

    private fun RamFitEstimate.toOomError(model: ModelMetadata) = OomError(
        modelName = model.name,
        estimatedRamBytes = estimatedRamBytes,
        availableRamBytes = availableRamBytes
    )

    private fun List<MessageUiModel>.toTemplateTurns(): List<Pair<String, String>> =
        filter { it.role != MessageRole.TOOL && it.content.isNotBlank() }
            .map { it.role.storage to it.content }

    private fun ChatUiState.withStreamingText(text: String): ChatUiState {
        val id = streamingMessageId ?: return copy(streamingText = text)
        return copy(
            streamingText = text,
            messages = messages.map { if (it.id == id) it.copy(content = text) else it }
        )
    }

    companion object {
        const val KEY_CONVERSATION_ID = "conversationId"
        const val KEY_MODEL_PATH = "modelPath"

        /** Token text is flushed to Room at most this often during a stream. */
        internal const val STREAM_FLUSH_INTERVAL_MS = 200L
        private const val MAX_NEW_TOKENS = 512
        private const val TITLE_MAX_CHARS = 60
        internal const val NO_MODEL_MESSAGE =
            "No GGUF model is available. Import one on the Models tab first."
        internal const val GENERATION_FAILED_MESSAGE = "Generation failed."
        private val WHITESPACE = Regex("\\s+")

        /** Extracts error code from "native generateStreaming failed (code=-4)" format. */
        private fun extractErrorCode(msg: String): Int? {
            val match = Regex("\\(code=(-?\\d+)\\)").matchEntire(msg)
                ?: Regex("code=(-?\\d+)").find(msg)
            return match?.groupValues?.get(1)?.toIntOrNull()
        }
    }
}
