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
import com.cogsack.app.inference.LoadFailureReason
import com.cogsack.app.inference.LoadResult
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelLoader
import com.cogsack.app.inference.ModelMetadata
import com.cogsack.app.inference.RamFitEstimate
import com.cogsack.app.inference.SamplerParams
import com.cogsack.app.tools.web.Fetcher
import com.cogsack.app.tools.web.SearchProviderFactory
import com.cogsack.app.tools.web.SearchOutcome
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
 * Ask mode ViewModel: searches the web, injects results as context, generates with citations.
 *
 * Flow when searchEnabled:
 * 1. User sends message
 * 2. Emit SearchState.Searching(query)
 * 3. Call SearchProvider.search(query, 5) → SearchOutcome
 * 4. If success: emit SearchState.Fetching for each result (optional, for UI)
 * 5. If fallback used: emit SearchState.UsingFallback(query, provider)
 * 6. Build augmented prompt with search results as numbered citations
 * 7. Generate via LlamaEngine.generateStreaming()
 * 8. Parse [n] citations from output, validate against searchResults size
 * 9. If search fails: emit SearchState.Offline(reason), fall back to normal chat
 */
@HiltViewModel
class AskViewModel @Inject constructor(
    private val conversations: ConversationRepository,
    private val messages: MessageRepository,
    private val engine: LlamaEngine,
    private val catalog: ModelCatalog,
    private val searchFactory: SearchProviderFactory,
    private val fetcher: Fetcher,
    private val clock: Clock,
    private val savedStateHandle: SavedStateHandle,
    private val modelLoader: ModelLoader
) : ViewModel() {

    private var conversationId: Long? = savedStateHandle.get<Long>(KEY_CONVERSATION_ID)

    private val _state = MutableStateFlow(ChatUiState(conversationId = conversationId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var generationJob: Job? = null

    init {
        conversationId?.let(::observeMessages)
        viewModelScope.launch {
            modelLoader.stateFlow.collect { engineState ->
                _state.update { it.copy(modelLoaded = engineState is EngineState.Loaded) }
            }
        }
    }

    fun send(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty() || _state.value.isGenerating) return
        if (_state.value.searchEnabled) {
            generationJob = viewModelScope.launch { searchAndGenerate(text) }
        } else {
            generationJob = viewModelScope.launch { generate(text) }
        }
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

    /** Toggle search on/off for this conversation. */
    fun setSearchEnabled(enabled: Boolean) {
        _state.update { it.copy(searchEnabled = enabled) }
    }

    private fun observeMessages(id: Long) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            messages.observeByConversation(id).collect { rows ->
                _state.update { current -> current.copy(messages = rows).withStreamingText(current.streamingText) }
            }
        }
    }

    private suspend fun searchAndGenerate(userText: String) {
        val model = resolveModel()
        if (model == null) {
            _state.update { it.copy(error = NO_MODEL_MESSAGE) }
            return
        }

        if (!loadModel(model)) return

        val id = ensureConversation(userText, model)
        val history = messages.observeByConversation(id).first()
        messages.append(id, MessageRole.USER, userText)

        // Emit searching state
        _state.update { it.copy(searchState = SearchState.Searching(userText), lastSearchQuery = userText) }

        val searchOutcome = searchFactory.search(userText, 5)

        val (searchResults, citations, searchNotice) = if (searchOutcome.hits.isNotEmpty()) {
            val hits = searchOutcome.hits
            val citationMap = hits.indices.map { index -> (index + 1) to hits[index] }.toMap()
            Triple(hits, citationMap, searchOutcome.notice)
        } else if (searchOutcome.failure != null) {
            // No results and a failure occurred
            _state.update { it.copy(searchState = SearchState.Offline(searchOutcome.notice ?: "Search failed: ${searchOutcome.failure}")) }
            Triple(emptyList<SearchHit>(), emptyMap<Int, SearchHit>(), searchOutcome.notice)
        } else {
            // No results but no failure either (legitimate empty result)
            _state.update { it.copy(searchState = SearchState.Offline(searchOutcome.notice ?: "No results found")) }
            Triple(emptyList<SearchHit>(), emptyMap<Int, SearchHit>(), searchOutcome.notice)
        }

        if (searchResults.isNotEmpty()) {
            _state.update { it.copy(searchState = SearchState.Fetching(searchResults[0].url)) }
        }

        val augmentedPrompt = if (searchResults.isNotEmpty()) {
            val searchContext = searchResults.mapIndexed { index, hit ->
                "[${index + 1}] ${hit.title} — ${hit.snippet}"
            }.joinToString("\n")
            "Search results:\n$searchContext\n\nQuestion: $userText\n\nAnswer with citations using [n] format."
        } else {
            userText
        }

        val assistantId = messages.append(id, MessageRole.ASSISTANT, "")
        _state.update {
            it.copy(
                streamingMessageId = assistantId,
                streamingText = "",
                stats = null,
                error = null,
                searchResults = searchResults,
                citations = citations,
            )
        }

        val answer = StringBuilder()
        var lastFlushAt = clock.nowMillis()
        try {
            engine.generateStreaming(augmentedPrompt, SamplerParams(maxTokens = MAX_NEW_TOKENS)).collect { piece ->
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
            throw t
        } catch (t: IOException) {
            _state.update { it.copy(error = t.message ?: GENERATION_FAILED_MESSAGE) }
        } finally {
            withContext(NonCancellable) {
                messages.updateContent(assistantId, answer.toString())
            }
            _state.update {
                it.copy(streamingMessageId = null, streamingText = "", searchState = SearchState.Idle).withStreamingText("")
            }
        }
    }

    private suspend fun generate(userText: String) {
        val model = resolveModel()
        if (model == null) {
            _state.update { it.copy(error = NO_MODEL_MESSAGE) }
            return
        }

        if (!loadModel(model)) return

        val id = ensureConversation(userText, model)
        val history = messages.observeByConversation(id).first()
        messages.append(id, MessageRole.USER, userText)

        val prompt = ChatTemplate.formatGgufPrompt(
            history.toTemplateTurns() + (MessageRole.USER.storage to userText),
            model.chatTemplate
        )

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
            throw t
        } catch (t: IOException) {
            val msg = t.message ?: GENERATION_FAILED_MESSAGE
            val code = extractErrorCode(msg)
            val friendly = if (code != null) engine.errorMessage(code) else msg
            _state.update { it.copy(error = friendly) }
        } finally {
            withContext(NonCancellable) {
                messages.updateContent(assistantId, answer.toString())
            }
            _state.update {
                it.copy(streamingMessageId = null, streamingText = "").withStreamingText("")
            }
        }
    }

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

    private suspend fun loadModel(model: ModelMetadata): Boolean {
        return when (val result = modelLoader.loadModel(model)) {
            is LoadResult.Success -> {
                _state.update { it.copy(modelLoaded = true, oom = null, error = null) }
                true
            }
            is LoadResult.Failure -> {
                val estimate = result.estimate
                if ((result.reason == LoadFailureReason.INSUFFICIENT_MEMORY ||
                        result.reason == LoadFailureReason.LOW_MEMORY_STATE) &&
                    estimate != null
                ) {
                    _state.update { it.copy(oom = estimate.toOomError(model)) }
                } else {
                    _state.update { it.copy(error = result.message) }
                }
                false
            }
        }
    }

    override fun onCleared() {
        generationJob?.cancel()
        engine.cancel()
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