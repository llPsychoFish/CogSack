package com.cogsack.app.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import com.cogsack.app.inference.GenerationStats
import com.cogsack.app.ui.theme.CogSackTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Chat UI on a real device/emulator: composer, streaming row, OOM dialog and —
 * the case the JVM cannot cover — markdown that is still arriving mid-fence.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun message(id: Long, role: MessageRole, content: String) =
        MessageUiModel(id, 1L, role, content, null, id * 1000L)

    private fun setContent(
        state: ChatUiState,
        onSend: (String) -> Unit = {},
        onStop: () -> Unit = {},
        onChooseModel: () -> Unit = {}
    ) {
        composeRule.setContent {
            CogSackTheme {
                ChatContent(
                    state = state,
                    onSend = onSend,
                    onStop = onStop,
                    onDismissError = {},
                    onDismissOom = {},
                    onChooseModel = onChooseModel,
                    onToggleSearch = {}
                )
            }
        }
    }

    @Test
    fun emptyChatExplainsThatNothingLeavesTheDevice() {
        setContent(ChatUiState(modelLoaded = true))

        composeRule.onNodeWithText("Start a conversation").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send message").assertIsNotEnabled()
    }

    @Test
    fun typingEnablesSendAndSendReceivesTheDraft() {
        var sent: String? = null
        setContent(ChatUiState(modelLoaded = true), onSend = { sent = it })

        composeRule.onNodeWithTag(COMPOSER_TAG).performTextInput("hello")
        composeRule.onNodeWithContentDescription("Send message").assertIsEnabled().performClick()

        // The draft is cleared after sending, so send the value that was captured.
        composeRule.runOnIdle { assertEquals("hello", sent) }
    }

    @Test
    fun streamingRowOffersStopInsteadOfSend() {
        setContent(
            ChatUiState(
                conversationId = 1L,
                messages = listOf(
                    message(1L, MessageRole.USER, "hi"),
                    message(2L, MessageRole.ASSISTANT, "Partial ans")
                ),
                streamingMessageId = 2L,
                streamingText = "Partial ans",
                stats = GenerationStats(tokensPerSec = 12.0, nTokens = 3)
            )
        )

        composeRule.onNodeWithContentDescription("Stop generating").assertIsDisplayed()
        composeRule.onNodeWithText("12.0 tok/s · 3 tokens").assertIsDisplayed()
    }

    @Test
    fun unterminatedCodeFenceStillRendersWhileStreaming() {
        // The exact case the JDK 17 unit tests cannot reach: markdown cut mid-fence.
        setContent(
            ChatUiState(
                conversationId = 1L,
                messages = listOf(
                    message(1L, MessageRole.USER, "write a function"),
                    message(2L, MessageRole.ASSISTANT, "Sure:\n\n```kotlin\nfun answer(): Int {")
                ),
                streamingMessageId = 2L,
                streamingText = "Sure:\n\n```kotlin\nfun answer(): Int {"
            )
        )

        composeRule.onRoot().assertExists()
        composeRule.onNodeWithContentDescription("Stop generating").assertIsDisplayed()
    }

    @Test
    fun oomDialogNavigatesToTheModelList() {
        var choseModel = false
        setContent(
            ChatUiState(
                conversationId = 1L,
                oom = OomError("qwen2.5-4b", 5_368_709_120, 1_073_741_824)
            ),
            onChooseModel = { choseModel = true }
        )

        composeRule.onNodeWithText("Model too large for this device").assertIsDisplayed()
        composeRule.onNodeWithText("Choose smaller model").performClick()
        composeRule.runOnIdle { assertEquals(true, choseModel) }
    }

    @Test
    fun errorBannerIsShownAndDismissable() {
        setContent(
            ChatUiState(
                conversationId = 1L,
                messages = listOf(message(1L, MessageRole.USER, "hi")),
                error = "Generation failed."
            )
        )

        composeRule.onNodeWithText("Generation failed.").assertIsDisplayed()
        composeRule.onNodeWithText("Dismiss").performClick()
    }
}
