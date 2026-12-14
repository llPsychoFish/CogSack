package com.cogsack.app.ui.chat

import androidx.lifecycle.SavedStateHandle
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.inference.DefaultModelLoader
import com.cogsack.app.inference.LlamaEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    @Before
    fun setUp() {
        // Unconfined keeps the VM's work on the test thread up to the engine's
        // flowOn(IO), which the fakes drive synchronously.
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        native: FakeNative = FakeNative(),
        catalog: FakeModelCatalog = FakeModelCatalog(),
        clock: com.cogsack.app.core.time.Clock = FrozenClock(),
        conversations: FakeConversationRepository = FakeConversationRepository(),
        messages: FakeMessageRepository = FakeMessageRepository(),
        handle: SavedStateHandle = SavedStateHandle()
    ): ChatViewModel {
        val engine = LlamaEngine(native)
        return ChatViewModel(
            conversations = conversations,
            messages = messages,
            engine = engine,
            catalog = catalog,
            clock = clock,
            savedStateHandle = handle,
            modelLoader = DefaultModelLoader(engine, catalog)
        )
    }

    /** Waits until a non-empty assistant answer is on screen and the stream ended. */
    private fun awaitAnswer(vm: ChatViewModel): ChatUiState = runBlocking {
        withTimeout(5_000) {
            vm.state.first { state ->
                !state.isGenerating &&
                    state.messages.lastOrNull()?.role == MessageRole.ASSISTANT &&
                    state.messages.last().content.isNotEmpty()
            }
        }
    }

    @Test
    fun streamsTheAnswerAndPersistsItAsOneRow() {
        val native = FakeNative(pieces = listOf("Hel", "lo", " there"))
        val messages = FakeMessageRepository()
        val conversations = FakeConversationRepository()
        val vm = viewModel(native = native, messages = messages, conversations = conversations)

        vm.send("  Hi  ")
        val state = awaitAnswer(vm)

        assertEquals(MessageRole.USER, state.messages.first().role)
        assertEquals("Hi", state.messages.first().content)
        assertEquals("Hello there", state.messages.last().content)
        assertEquals("Hello there", messages.updates.last())
        assertEquals(42, state.stats?.nTokens)
        assertNull(state.error)
        assertEquals(1, native.loadCalls)

        // Prompt comes from the message history through the model's own template.
        val prompt = native.prompts.single()
        assertTrue(prompt, prompt.contains("<|im_start|>user"))
        assertTrue(prompt, prompt.contains("Hi"))
        assertEquals(1, conversations.created.size)
    }

    @Test
    fun oneConversationIsReusedForEveryTurn() {
        val native = FakeNative(pieces = listOf("ok"))
        val conversations = FakeConversationRepository()
        val vm = viewModel(native = native, conversations = conversations)

        vm.send("first")
        awaitAnswer(vm)
        vm.send("second")
        awaitAnswer(vm)

        assertEquals(1, conversations.created.size)
        assertEquals(2, native.prompts.size)
        // The second prompt carries the first exchange, not just the new turn.
        assertTrue(native.prompts[1], native.prompts[1].contains("first"))
        assertTrue(native.prompts[1], native.prompts[1].contains("second"))
    }

    @Test
    fun doesNotWriteRoomOnEveryToken() {
        val tokens = (1..60).map { "t$it " }
        val messages = FakeMessageRepository()
        val vm = viewModel(
            native = FakeNative(pieces = tokens),
            messages = messages,
            clock = FrozenClock()
        )

        vm.send("go")
        awaitAnswer(vm)

        // A frozen clock means no throttle window ever elapses: only the final flush.
        assertEquals(1, messages.updates.size)
        assertEquals(tokens.joinToString(""), messages.updates.single())
    }

    @Test
    fun flushesPeriodicallyWhileTheClockAdvances() {
        val tokens = (1..60).map { "t$it " }
        val messages = FakeMessageRepository()
        val vm = viewModel(
            native = FakeNative(pieces = tokens),
            messages = messages,
            clock = AdvancingClock(stepMs = 100)
        )

        vm.send("go")
        awaitAnswer(vm)

        assertTrue(messages.updates.size > 1)
        assertTrue("wrote ${messages.updates.size} times for 60 tokens", messages.updates.size < tokens.size)
        assertEquals(tokens.joinToString(""), messages.updates.last())
    }

    @Test
    fun oversizedModelShowsOomWithoutTouchingNative() {
        val native = FakeNative()
        val messages = FakeMessageRepository()
        val conversations = FakeConversationRepository()
        val catalog = FakeModelCatalog(
            fit = FakeModelCatalog.estimate(fits = false, estimated = 5L * 1024 * 1024 * 1024)
        )
        val vm = viewModel(native = native, messages = messages, conversations = conversations, catalog = catalog)

        vm.send("hello")

        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.oom != null } } }
        assertEquals("tiny", state.oom!!.modelName)
        assertEquals(0, native.loadCalls)
        assertTrue(messages.updates.isEmpty())
        assertTrue(conversations.created.isEmpty())
    }

    @Test
    fun loadFailureAboveSeventyPercentIsReportedAsOom() {
        val catalog = FakeModelCatalog(
            fit = FakeModelCatalog.estimate(fits = true, estimated = 2_700L * 1024 * 1024)
        )
        val native = FakeNative(loadSucceeds = false, lastError = -5)
        val vm = viewModel(native = native, catalog = catalog)

        vm.send("hello")

        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.oom != null } } }
        assertNull(state.error)
        assertEquals(1, native.loadCalls)
    }

    @Test
    fun loadFailureBelowTheThresholdIsAGenericError() {
        val catalog = FakeModelCatalog(
            fit = FakeModelCatalog.estimate(fits = true, estimated = 600L * 1024 * 1024)
        )
        val vm = viewModel(
            native = FakeNative(loadSucceeds = false),
            catalog = catalog
        )

        vm.send("hello")

        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.error != null } } }
        assertNull(state.oom)
        assertFalse(state.isGenerating)
    }

    @Test
    fun stopEndsGenerationAndKeepsThePartialAnswer() {
        val native = FakeNative(blockUntilCancelled = true)
        val messages = FakeMessageRepository()
        val vm = viewModel(native = native, messages = messages)

        vm.send("count")

        runBlocking {
            withTimeout(5_000) { vm.state.first { it.streamingText.isNotEmpty() } }
        }
        vm.stop()

        val state = runBlocking {
            withTimeout(5_000) { vm.state.first { !it.isGenerating && it.streamingText.isEmpty() } }
        }
        assertTrue(native.cancelCalled)
        val answer = state.messages.last().content
        assertTrue(answer, answer.startsWith("tok0 "))
        assertEquals(answer, messages.updates.last())
    }

    @Test
    fun noModelInstalledProducesAFriendlyError() {
        val native = FakeNative()
        val vm = viewModel(native = native, catalog = FakeModelCatalog(models = emptyList()))

        vm.send("hello")

        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.error != null } } }
        assertEquals(ChatViewModel.NO_MODEL_MESSAGE, state.error)
        assertEquals(0, native.loadCalls)
    }

    @Test
    fun restoresTheConversationFromSavedStateAfterProcessDeath() {
        val messages = FakeMessageRepository()
        val conversations = FakeConversationRepository()
        val conversationId = runBlocking {
            val id = conversations.create("earlier chat", com.cogsack.app.data.model.ConversationMode.CHAT, "/models/tiny.gguf")
            messages.append(id, MessageRole.USER, "earlier question")
            messages.append(id, MessageRole.ASSISTANT, "earlier answer")
            id
        }
        val handle = SavedStateHandle(mapOf(ChatViewModel.KEY_CONVERSATION_ID to conversationId))

        val vm = viewModel(messages = messages, conversations = conversations, handle = handle)

        val state = runBlocking {
            withTimeout(5_000) { vm.state.first { it.messages.size == 2 } }
        }
        assertEquals(conversationId, state.conversationId)
        assertEquals("earlier answer", state.messages.last().content)
        assertFalse(state.isGenerating)
    }

    @Test
    fun reportsNativeStreamingFailureAndKeepsPartialText() {
        val native = FakeNative(pieces = listOf("partial"), result = -2)
        val messages = FakeMessageRepository()
        val vm = viewModel(native = native, messages = messages)

        vm.send("hello")

        // Wait for generation to fully complete (error + finally block)
        val state = runBlocking {
            withTimeout(5_000) {
                vm.state.first { it.error != null && !it.isGenerating }
            }
        }
        assertNotNull(state.error)
        assertEquals("partial", messages.updates.last())
        assertFalse(state.isGenerating)
    }

    @Test
    fun nonOomNativeLoadFailureShowsErrorInsteadOfOom() {
        val native = FakeNative(loadSucceeds = false, lastError = -6)
        val vm = viewModel(native = native)

        vm.send("hello")

        val state = runBlocking {
            withTimeout(5_000) { vm.state.first { it.error != null } }
        }
        assertNotNull(state.error)
        assertNull(state.oom)
    }
}
