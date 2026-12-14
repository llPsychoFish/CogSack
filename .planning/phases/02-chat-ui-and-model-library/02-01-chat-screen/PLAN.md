# PLAN — 02-01: Chat Screen, Streaming, Markdown/Code Rendering, Room History

## Phase Context
- **Parent Phase**: 02-chat-ui-and-model-library
- **Depends on**: Phase 1 (Inference Core — COMPLETE)
- **Feeds**: 02-02 (Models Screen), Phase 3 (Ask Mode)
- **Module**: `:app` (UI), `:data` (Room), `:inference` (LlamaEngine)

## Objective
Build a fully functional offline chat screen with:
1. Streaming token display from `LlamaEngine.generateStreaming()`
2. Markdown + fenced code block rendering with syntax highlighting
3. Room-backed conversation/message history (persists across rotation/process death)
4. Friendly OOM handling with user-facing error (no crash)

## Integration Points (Existing Phase 1 Code)

| Component | Location | Usage in This Plan |
|-----------|----------|-------------------|
| `LlamaEngine` | `inference/src/main/java/com/cogsack/app/inference/LlamaEngine.kt` | `generateStreaming()`, `loadModel()`, `unload()`, `cancel()`, `stats()` |
| `ModelManager` | `inference/src/main/java/com/cogsack/app/inference/ModelManager.kt` | `listModels()`, `estimateRamFitWithMetadata()`, `getAvailableRam()` |
| `ModelInfo` / `SamplerParams` / `EngineState` | `LlamaEngine.kt` | Passed to engine; drive UI state |
| `NativeBridge` | `inference/src/main/java/com/cogsack/app/inference/NativeBridge.kt` | Called by `LlamaEngine` (no direct UI dependency) |

## Prerequisites found during plan review (2026-12-08)

These gaps exist in the Phase 1 code and must be closed inside this plan:

1. **No Hilt bindings for inference.** `:core` only has `DispatchersModule`; `LlamaEngine(Context)` and `ModelManager(Context)` are plain classes. Add `app/src/main/java/com/cogsack/app/di/InferenceModule.kt` (`@Module @InstallIn(SingletonComponent::class)`, `@Provides @Singleton`) before `ChatViewModel` can be `@HiltViewModel`.
2. **`:data` has no Room dependencies** and `libs.versions.toml` lacks `room-compiler` (only `androidx-room-runtime` is defined). See T01.
3. **No streaming entry point in native code.** `NativeBridge` exposes `generate(prompt, maxTokens): String` only, and `LlamaEngine.generateStreaming()` emits one chunk. See T06.
4. **No `GenEvent` / `Done(stats)` type exists.** ARCHITECTURE.md describes `Flow<GenEvent>`; the implemented API is `Flow<String>` plus `LlamaEngine.stats()`. This plan uses the implemented API: collect the token Flow, call `stats()` after the flow completes, and do not invent a new event type in Phase 2.
5. **`ChatTemplate.formatPrompt()` takes a template *name* (`"chatml" | "llama3" | "gemma"`), not GGUF template text**, and `ModelManager.parseGgufHeader()` is private and never reads `tokenizer.chat_template`. See T07.
6. **`:app` has no markdown dependency** — T04 pins one (verified 2026-12-08).

## Task Breakdown

### T01: Room Database Setup (in `:data` module)
**Description**: Add Room entities, DAOs, and database for conversations and messages.

**Files to Create/Modify**:
- `data/src/main/java/com/cogsack/app/data/db/ConversationEntity.kt`
- `data/src/main/java/com/cogsack/app/data/db/MessageEntity.kt`
- `data/src/main/java/com/cogsack/app/data/db/ConversationDao.kt`
- `data/src/main/java/com/cogsack/app/data/db/MessageDao.kt`
- `data/src/main/java/com/cogsack/app/data/db/AppDatabase.kt`
- `data/src/main/java/com/cogsack/app/data/db/AppDatabaseModule.kt` (Hilt module)
- Update `data/build.gradle.kts` and `gradle/libs.versions.toml` with Room wiring

**Room wiring** (verified against the Room 2.8.5 release notes, 2026-12-08):

```toml
# gradle/libs.versions.toml — room = "2.8.5" already exists, only the compiler is missing
[libraries]
androidx-room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }
```

```kotlin
// data/build.gradle.kts
implementation(libs.androidx.room.runtime)
ksp(libs.androidx.room.compiler)
testImplementation(libs.junit)
testImplementation(libs.kotlinx.coroutines.test)
testImplementation(libs.turbine)
androidTestImplementation(libs.androidx.junit)
androidTestImplementation(libs.androidx.room.testing)
```

- Room 2.8.5 requires minSdk 23 (project is 26). Kotlin codegen goes through KSP, which `:data` already applies.
- `room-ktx` is folded into `room-runtime` since Room 2.7 — adding the old artifact does nothing, so don't.
- Export and commit schemas: `ksp { arg("room.schemaLocation", "$projectDir/schemas") }` → `data/schemas/`. Without it every build warns and migrations have no baseline.
- DAO tests run on-device (`:data:connectedDebugAndroidTest`): an in-memory Room database needs an Android runtime and the project has no Robolectric dependency. Do not plan JVM DAO tests.

**Entity Design** (matches ARCHITECTURE.md §Data Model):
```kotlin
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val mode: String,              // "chat" | "agent"
    val modelId: String,           // model path or identifier
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]  // required for the FK and for per-conversation queries
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,              // "user" | "assistant" | "system" | "tool"
    val content: String,           // raw markdown
    val toolCallsJson: String? = null,  // serialized tool calls for agent mode
    val createdAt: Long = System.currentTimeMillis()
)
```

**DAO Operations Needed**:
- `ConversationDao`: insert, update, delete, getAll (Flow), getById, updateTimestamp
- `MessageDao`: insert, deleteByConversationId, getByConversationId (Flow), getLastN

**Verification**:
- Instrumented test: DAO insert/query round-trip on `Room.inMemoryDatabaseBuilder`, Flow emissions via Turbine → `./gradlew :data:connectedDebugAndroidTest`
- Instrumented test: deleting a conversation deletes its messages (proves the FK CASCADE, which the first draft's verification assumed without declaring it)
- JVM unit test: repository logic against a fake DAO (ordering, `replaceLast`, error propagation)
- `:data:assembleDebug` passes and the generated schema is committed under `data/schemas/`

---

### T02: Repository Layer (`:data` module)
**Description**: Repository wrapping DAOs with suspend functions and Flow transformations.

**Files to Create**:
- `data/src/main/java/com/cogsack/app/data/repository/ConversationRepository.kt`
- `data/src/main/java/com/cogsack/app/data/repository/ConversationRepositoryImpl.kt`
- `data/src/main/java/com/cogsack/app/data/repository/MessageRepository.kt`
- `data/src/main/java/com/cogsack/app/data/repository/MessageRepositoryImpl.kt`
- Hilt bindings in `AppDatabaseModule.kt`

**Key Methods**:
```kotlin
interface ConversationRepository {
    fun observeAll(): Flow<List<ConversationUiModel>>  // with last message preview
    suspend fun create(title: String, mode: String, modelId: String): Long
    suspend fun updateTitle(id: Long, title: String)
    suspend fun delete(id: Long)
    suspend fun touch(id: Long)  // update updatedAt
}

interface MessageRepository {
    fun observeByConversation(conversationId: Long): Flow<List<MessageUiModel>>
    suspend fun append(message: MessageEntity)
    suspend fun replaceLast(conversationId: Long, newContent: String)  // for streaming
    suspend fun deleteAllForConversation(conversationId: Long)
}
```

**UiModels** (in `:core` or `:data`):
```kotlin
data class ConversationUiModel(
    val id: Long,
    val title: String,
    val mode: String,
    val modelId: String,
    val lastMessagePreview: String?,
    val updatedAt: Long
)

data class MessageUiModel(
    val id: Long,
    val role: String,
    val content: String,
    val toolCallsJson: String?,
    val createdAt: Long
)
```

**Verification**:
- Unit test: repository returns correct Flow emissions
- Integration test: Room + repository on real device (or Robolectric)

---

### T03: Chat ViewModel (`:app` module)
**Description**: ViewModel managing chat state, LlamaEngine lifecycle, and Room persistence.

**File**: `app/src/main/java/com/cogsack/app/ui/chat/ChatViewModel.kt`

**DI**: `@HiltViewModel` with `@Inject constructor(conversationRepository, messageRepository, llamaEngine, modelManager, savedStateHandle)`. This needs `InferenceModule` (Prerequisites item 1); bind `LlamaEngine` as `@Singleton` because native model state is process-global, and never construct a second instance.

**State** (exposed as `StateFlow`/`MutableStateFlow`):

Implemented 2026-12-08 as a single `ChatUiState` data class instead of the
`Loading`/`Ready`/`Error`/`OomError` sealed tree sketched below. Streaming rewrites
one field per token; a sealed `Ready` would be rebuilt wholesale each time, and an
error beside a finished conversation would have to drop `messages`. The fields are
`conversationId`, `messages`, `streamingMessageId`, `streamingText`, `stats`,
`error`, `oom`, with `isGenerating` derived from `streamingMessageId`. `messages` is
Room's list with the in-flight assistant row overlaid with `streamingText`.

```kotlin
// original sketch, superseded
data class OomError(val modelName: String, val estimatedRamBytes: Long, val availableRamBytes: Long)
```

**Write throttling**: the assistant row is created once (empty) and rewritten by id via
`MessageRepository.updateContent`, but at most every 200 ms during a stream — the
in-memory `streamingText` carries the rest — with a guaranteed final write on
completion, cancellation and failure.

**RAM gate seam**: `ChatViewModel` depends on `:inference`'s `ModelCatalog`
(`listModels()` + `estimateRamFit(metadata)`), implemented by `ModelManager`, so the
streaming/OOM paths are JVM-testable without `ActivityManager` or llama.cpp.

**Responsibilities**:
- Load/create conversation on start (navigation argument or new)
- Observe messages via `MessageRepository.observeByConversation()`
- Manage `LlamaEngine` lifecycle: `loadModel()` on first generate, `unload()` on conversation switch/clear
- Stream tokens: collect `LlamaEngine.generateStreaming()` → append to `currentToken` → on `Done`/complete, persist via `MessageRepository.replaceLast()`
- Handle cancellation: `LlamaEngine.cancel()` on user stop or new prompt
- RAM fit check before load: `ModelManager.estimateRamFitWithMetadata()` → if not fits, emit `OomError`
- Process death survival: ViewModel `SavedStateHandle` restores `conversationId`; messages reloaded from Room

**Key Flows**:
```kotlin
fun sendUserMessage(content: String) {
    // 1. Persist user message
    // 2. Build prompt with chat template (from GGUF via ModelManager metadata)
    // 3. Check RAM fit → if OomError, emit and return
    // 4. Load model if not loaded
    // 5. Emit isGenerating=true
    // 6. Collect generateStreaming() → update currentToken
    // 7. On complete: persist assistant message, emit isGenerating=false, stats
    // 8. On error: emit error state, unload model
}
```

**Verification**:
- Unit test: ViewModel state transitions (loading → ready → generating → ready)
- Unit test: streaming token accumulation and persistence
- Unit test: RAM fit check emits OomError for oversized model
- Unit test: cancellation stops generation and cleans up

---

### T04: Markdown + Code Block Rendering (`:app` module)
**Description**: Composable components for rendering markdown with syntax-highlighted code blocks.

**Files to Create**:
- `app/src/main/java/com/cogsack/app/ui/chat/MarkdownRenderer.kt`
- `app/src/main/java/com/cogsack/app/ui/chat/CodeBlock.kt`
- `app/src/main/java/com/cogsack/app/ui/chat/MessageBubble.kt`

__Implemented 2026-12-08 as__ `MarkdownText.kt` (wrapper over `rememberMarkdownState(markdown,
retainState = true)` + `markdownComponents(codeBlock = highlightedCodeBlock, codeFence =
highlightedCodeFence)`) and `MessageBubble.kt`. No `CodeBlock.kt`: the `-code` module's fence
already renders the language header and copy button, so a second implementation would duplicate it.

**Approach** (verified 2026-12-08 — the libraries in the first draft of this plan do not exist on Maven Central):
- Render with `com.mikepenz:multiplatform-markdown-renderer` (Apache-2.0, 0.46.0, Oct 2026). It parses with JetBrains Markdown, ships Material 3 defaults in the `-m3` module, and provides `rememberStreamingMarkdownState()` for exactly the token-append case here — no hand-written fenced-block splitter needed.
- Code highlighting is optional: `com.mikepenz:multiplatform-markdown-renderer-code` (`highlightedCodeBlock` / `highlightedCodeFence`, `showHeader = true` gives the language label and copy button).
- Support: headings, bold, italic, lists, links, inline code, blockquotes, tables (GFM, included).

**Dependencies to Add** (in `app/build.gradle.kts`):
```kotlin
implementation("com.mikepenz:multiplatform-markdown-renderer:0.46.0")
implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
implementation("com.mikepenz:multiplatform-markdown-renderer-code:0.46.0")  // optional highlighting
```

**Verification**:
- Build check first: `:app:assembleDebug` must resolve the renderer against Compose BOM 2026.09.00 / Kotlin 2.4.21. The renderer is Compose Multiplatform based, so version skew is the main risk here; if it conflicts, fall back to the `-m3` default code fence plus a copy button and drop `-code` (do not add a second markdown engine). __Done 2026-12-08:__ resolves and compiles, and `-code` is used.
- JVM unit test: the message-rendering path tolerates partial markdown during streaming (unterminated fence, half-written link) without throwing. __Dropped:__ the renderer ships Java 21 bytecode (class file 65) and this project's unit tests run on JDK 17, so `parseMarkdown` cannot be loaded on the test JVM (`UnsupportedClassVersionError`). Tolerance is therefore a library property, not a tested one — see STATE.md. Do not add a Java 21 toolchain just for this.
- UI test (Compose): render headings, a list, inline code and a fenced block → structure visible; copy action puts code on the clipboard — deferred to T10 (needs a device).

---

### T05: Chat Screen Compose UI (`:app` module)

__Implemented 2026-12-08.__ `ChatScreen` takes `hiltViewModel()`, `onChooseModel` (nav to Models)
and delegates to a stateless `ChatContent` for the previews. Included: keyed `LazyColumn` with
follow-the-stream scrolling, empty state, streaming cursor (`▌`), stats footer line, dismissable
error banner, composer (multiline, `rememberSaveable` draft, send/stop button) and the OOM dialog.
Deferred: citation chips and the web-search toggle (Phase 3 Ask mode), the collapsible stats panel
(the footer line is always visible), and an in-screen model chip — `ChatUiState` carries no title yet.
**Description**: Full chat screen with message list, composer, streaming indicator, error states.

**File**: `app/src/main/java/com/cogsack/app/ui/chat/ChatScreen.kt` (replace shell)

**Components**:
- `MessageList`: `LazyColumn` with `MessageBubble` items, auto-scroll to bottom on new message
- `MessageBubble`: role-based styling (user right, assistant left), markdown rendering, copy action
- `Composer`: `TextField` with send button, disabled during generation, shows token count
- `StreamingIndicator`: animated "▌" cursor while `isGenerating`
- `ErrorBanner`: friendly OOM error with "Try smaller model" action; generic error with retry
- `EmptyState`: "Start a conversation" when no messages

**Navigation**:
- Entry from Models screen (pass `modelPath` + `modelName` as args)
- Deep link support for conversation ID

**Verification**:
- Compose preview: all states (empty, loading, streaming, error, OOM)
- UI test: send message → appears in list → streaming tokens appear → final message persists
- UI test: rotate device → message list preserved
- UI test: process death (kill app) → reopen → conversation restored

---

### T06: LlamaEngine Streaming Enhancement (`:inference` module)
**Description**: Implement true token-by-token streaming in JNI bridge (currently emits full output).

**Files to Modify**:
- `inference/src/main/cpp/jni_bridge.cpp` — the only JNI source (there is no `native-lib.cpp`); add a token-callback generate entry point beside the existing `Java_com_cogsack_app_inference_NativeBridge_generate`
- `inference/src/main/java/com/cogsack/app/inference/NativeBridge.kt` — new `external` declaration matching the C symbol
- `inference/src/main/java/com/cogsack/app/inference/LlamaEngine.kt` — rewrite `generateStreaming()` as a `callbackFlow` over it

**Note**: Phase 1 TODO mentions "implement token-by-token streaming in JNI bridge". This plan completes it.

**JNI Signature**:
```cpp
// New callback-based API
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_generateStreaming(
    JNIEnv* env, jobject thiz,
    jstring prompt, jint maxTokens,
    jobject callback  // Kotlin function (String) -> Unit
);
```

**Native constraints (from the Phase 1 hardening pass — do not regress)**:
- The callback runs on the inference thread, not the JNI caller's thread: cache the `JavaVM` (`JNI_OnLoad` or first use), `AttachCurrentThread` before the first callback and `DetachCurrentThread` before returning.
- Keep the `std::mutex` guards and the `g_generation_in_flight` atomic so `unload()`/`loadModel()` still wait for an in-flight stream, and check `g_cancel_flag` every token.
- Keep the per-generation `llama_memory_clear` and `llama_perf_context_reset`, otherwise `stats()` reports cumulative numbers.
- Grammar-constrained generation must stream too (`llama_sampler_init_grammar` on the same loop); `generateWithGrammar()` becomes a streaming call as well.
- Failures surface through `nativeLastError()` codes, which `LlamaEngine` maps to `ERROR:` messages; the `callbackFlow` must close with that error instead of emitting a token.

**Kotlin Side** (in `LlamaEngine`):
```kotlin
fun generateStreaming(prompt: String, params: SamplerParams = SamplerParams()): Flow<String> = callbackFlow {
    NativeBridge.generateStreaming(prompt, params.maxTokens) { token ->
        trySend(token)
    }
    awaitClose { NativeBridge.cancel() }
}.flowOn(Dispatchers.IO)
```

**Verification**:
- JVM unit test: `generateStreaming` emits multiple chunks over time and completes on cancel (fake native binding injected — no device needed)
- Device test: load a 1B model → prompt → tokens arrive incrementally, not in one chunk; cancel mid-stream stops within a few tokens
- `unload()` immediately after a cancelled stream must not crash (this is what `g_generation_in_flight` exists for)

---

### T07: Chat Template Integration
**Description**: Use GGUF-embedded chat template for prompt formatting.

**Integration**: this is net-new work, not a verification — nothing in the GGUF path reads templates today.

**Current state**: `ModelManager.parseGgufHeader()` is `private` and extracts only `general.*` and `<arch>.block_count/context_length/attention.head_count*/embedding_length`; `ModelMetadata` has no template field; `ChatTemplate.formatPrompt(messages, template)` switches on a hardcoded name and ignores model content.

**Files**:
- `inference/.../ModelManager.kt` — parse `tokenizer.chat_template` (string) and expose it as `ModelMetadata.chatTemplate: String?`
- `inference/.../ChatTemplate.kt` — add `formatPrompt(messages, ggufTemplate: String?)` that renders the GGUF template for the message turns, and falls back to `chatml` when the template is absent or uses unsupported syntax. Cover the constructs present in common 1–4B models (`<|im_start|>`, llama3 headers, gemma turns, a `messages` loop over `role`/`content`); anything else must fall back cleanly rather than emit a half-rendered prompt.
- `app/.../ui/chat/ChatViewModel.kt` — build the prompt from persisted messages using the loaded model's template

**Verification**:
- Unit test: ChatML/llama3/gemma output stays byte-identical to Phase 1 (existing `ChatTemplateTest` must remain green)
- Unit test: a GGUF template string containing a `messages` loop renders role turns; unknown syntax falls back to chatml
- Unit test: `ModelManager` reads `tokenizer.chat_template` from a byte-crafted GGUF header fixture (extend `ModelManagerTest`)
- Device: a 1B model continues the conversation instead of replaying raw template markup in its answers

---

### T08: OOM Handling & Friendly Error UI
**Description**: Catch `OutOfMemoryError` in inference, show friendly dialog, offer recovery.

**Implementation**:
- The pre-flight check is the real gate: `ModelManager.estimateRamFitWithMetadata()` before `loadModel()`. When `!fits`, set `ChatUiState.OomError` and never call into native code.
- Do **not** rely on catching `OutOfMemoryError`. llama.cpp mmaps the weights, so an oversized model normally fails inside `llama_model_load_from_file` as `loadModel() == false` with a `nativeLastError()` code — or the low-memory killer ends the process. Map `false` → `OomError` when the estimate exceeded 70% of available RAM, otherwise to a generic load error. A defensive `OutOfMemoryError` catch around the native call is fine, but it is not the primary path.
- In `ChatScreen`: the `OomError` state shows a dialog:
  - "Model too large for this device (needs X GB, have Y GB)"
  - Actions: "Choose smaller model" (navigate to Models), "Close chat"
- Do not add a generation-time OOM branch: a mid-generation OOM takes the process down, and Room + T09 is the recovery path.

**Verification**:
- JVM unit test: ViewModel emits `OomError` when the fit estimate says `!fits`, with no native call made
- JVM unit test: `loadModel() == false` with an estimate above 70% maps to `OomError`, not a generic error
- Device test: attempt a 4B model on the Infinix X6728B (3.8 GB) → blocked before load, fit dialog shown, chat history intact, app alive

---

### T09: Process Death & Rotation Survival
**Description**: Ensure chat state survives configuration changes and process death.

**Implementation**:
- ViewModel uses `SavedStateHandle` for `conversationId`
- Room is source of truth for messages — no in-memory-only state
- `LlamaEngine` unloads model in `onCleared()` or when conversation changes
- Navigation `restoreState = true` (already in `CogSackNavHost`)

**Verification**:
- Rotate device during streaming → streaming resumes or shows completed message
- Kill app via `adb shell am kill` → reopen → conversation history intact
- Switch conversations → old model unloaded, new model loaded

---

### T10: Unit & Integration Tests

__Partially done 2026-12-08:__ unit tests are in place and green (16 `:data`, 45 `:inference`,
15 `:app`), and `app/src/androidTest/.../ui/chat/ChatScreenTest.kt` covers empty state, send
enablement + draft hand-off, stop button and stats while streaming, error banner, the OOM dialog's
"Choose smaller model" action, and an **unterminated code fence mid-stream** (the case the JDK 17
JVM cannot reach). The instrumented tests compile (`:app:assembleDebugAndroidTest`) but were NOT
executed — no device attached. `lintDebug` passes with no errors (only dependency-version warnings).
Still to write: `ChatScreenRotateTest` / `ChatScreenProcessDeathTest`.
**Description**: Comprehensive test coverage for all new code.

**Test Files**:
- `data/src/test/.../ConversationDaoTest.kt`
- `data/src/test/.../MessageDaoTest.kt`
- `data/src/test/.../ConversationRepositoryTest.kt`
- `data/src/test/.../MessageRepositoryTest.kt`
- `app/src/test/.../ChatViewModelTest.kt`
- `app/src/test/.../MarkdownRendererTest.kt`
- `inference/src/test/.../LlamaEngineStreamingTest.kt` (mock JNI)
- `app/src/androidTest/.../ChatScreenRotateTest.kt`
- `app/src/androidTest/.../ChatScreenProcessDeathTest.kt`

**Run Command**:
```bash
./gradlew :data:testDebugUnitTest :app:testDebugUnitTest :inference:testDebugUnitTest
```

---

## Dependencies Between Tasks

```
T01 (Room) ──┬──> T02 (Repository) ──> T03 (ViewModel) ──> T05 (Screen)
             │
             └──> T04 (Markdown) ──────> T05 (Screen)
T06 (Streaming JNI) ──────────────────> T03 (ViewModel)
T07 (Chat Template) ─────────────────> T03 (ViewModel)
T08 (OOM) ────────────────────────────> T03, T05
T09 (Survival) ──────────────────────> T03, T05
T10 (Tests) ─────────────────────────> ALL
```

**Critical Path**: T01 → T02 → T03 → T05 (with T06, T07, T08, T09 feeding T03/T05)

---

## UAT / Acceptance Criteria (Phase 2 Gate)

| # | Criterion | How Verified |
|---|-----------|--------------|
| 1 | **Full offline chat with history** | Create conversation, send 5 messages, kill app, reopen — all messages present |
| 2 | **Streaming tokens appear incrementally** | Send prompt to loaded model — tokens render one-by-one (not all at once) |
| 3 | **Markdown + code blocks render correctly** | Paste markdown with headings, lists, fenced code (Python/JS) — all styled |
| 4 | **App survives rotation** | Rotate during streaming — no message loss, no duplicate messages |
| 5 | **App survives process death** | `adb shell am kill com.cogsack.app` → reopen — conversation list + messages intact |
| 6 | **OOM shows friendly error** | Load model exceeding RAM estimate — dialog with "Choose smaller model", no crash |
| 7 | **Cancel generation works** | Tap stop during streaming — generation halts immediately, partial message shown |
| 8 | **Model unloads on conversation switch** | Switch chats with different models — old model unloaded, RAM freed |
| 9 | **All unit tests pass** | `./gradlew :data:testDebugUnitTest :app:testDebugUnitTest :inference:testDebugUnitTest` → 0 failures |
| 10 | **Lint clean** | `./gradlew lintDebug` → 0 errors |

---

## Device-Specific Considerations (Infinix X6728B, ~3.8 GB RAM)

| Concern | Mitigation |
|---------|------------|
| **Model fit estimation** | `ModelManager.estimateRamFitWithMetadata()` uses `ActivityManager.MemoryInfo.availMem` + KV cache formula (embedding × 2 × n_ctx × blocks + 200MB). Threshold: >70% = warning, >100% = block. |
| **OOM during load** | Catch `OutOfMemoryError` in `LlamaEngine.loadModel()` → emit `EngineState.Error`; ViewModel maps to `OomError` UI. |
| **OOM during generation** | Less likely (weights mmap'd), but catch in JNI generate callback → cancel + error. |
| **KV cache sizing** | Default `nCtx=2048` in `ModelInfo`; allow user to reduce in settings later (Phase 3+). |
| **Thermals / battery** | `LlamaEngine.stats()` exposes tokens/sec; UI can show warning if sustained > threshold (defer to Phase 7). |
| **Background unload** | In `ChatViewModel.onCleared()`: `llamaEngine.unload()` to free native memory. |

---

## New Dependencies to Add

Markdown renderer, direct coordinates in `app/build.gradle.kts` (Apache-2.0, verified 2026-12-08; the JitPack artifacts from the first draft do not exist):

```kotlin
implementation("com.mikepenz:multiplatform-markdown-renderer:0.46.0")
implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
implementation("com.mikepenz:multiplatform-markdown-renderer-code:0.46.0")  // optional
```

Version catalog, Room compiler only (`room = "2.8.5"` is already there):

```toml
[libraries]
androidx-room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }
```

`data/build.gradle.kts` adds `implementation(libs.androidx.room.runtime)` + `ksp(libs.androidx.room.compiler)`; `app` already has the Compose BOM and Hilt.

---

## Definition of Done
- [ ] All 10 UAT criteria met
- [ ] All unit tests pass (target: >80% coverage on new code)
- [ ] `./gradlew :app:assembleDebug :data:assembleDebug :inference:assembleDebug lintDebug` exits 0
- [ ] Manual test on Infinix X6728B (or equivalent 3.8GB device) passes all UAT
- [ ] ADR written for: Room schema decisions, streaming architecture, OOM handling strategy