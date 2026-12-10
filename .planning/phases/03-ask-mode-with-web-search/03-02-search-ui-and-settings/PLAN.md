# PLAN — 03-02: Search toggle, citations, source sheet, settings for API keys

## Phase Context
- **Parent Phase**: 03-ask-mode-with-web-search
- **Depends on**: 03-01 (SearchProvider + Fetcher — CODE-COMPLETE, JVM-tested), Phase 2 (Chat UI — CODE-COMPLETE, device verification pending)
- **Feeds**: Phase 3 Acceptance Gate, Phase 4 (Sandbox — agent web tools reuse search)
- **Module**: `:app` (UI), `:tools-web` (SearchProvider, Fetcher), `:core` (result types), `:data` (Room — search result citations optional)

## Objective
Build the Ask mode UX on top of 03-01:
1. Search toggle in ChatScreen (opt-in per conversation)
2. Ask mode: search results injected as context with numbered citations ([1], [2], …)
3. Source sheet: tap a citation to view source URL + snippet
4. Settings screen: add/remove/search API keys for Tavily (and future providers), encrypted storage
5. Offline handling: search unavailable → answer from model memory, show "offline" chip

## Research Summary (carried from 03-01)
- Tavily: 1,000 credits/month free, no card; basic search = 1 credit; `X-Tavily-Access-Mode: keyless` for eval
- DuckDuckGo HTML: keyless fallback, unreliable (bot challenges), best-effort only
- HTML→markdown: Jsoup cleanup + flexmark-java converter
- API key storage: Android Keystore-backed EncryptedSharedPreferences

## Integration Points
| Component | Location | Usage in This Plan |
|-----------|----------|-------------------|
| `SearchProvider` | `:tools-web/.../SearchProvider.kt` | Called by `AskViewModel` to fetch search results |
| `Fetcher` | `:tools-web/.../Fetcher.kt` | Fetch citation URLs for source sheet |
| `ApiKeyStore` | `:core/.../security/ApiKeyStore.kt` | Store/retrieve Tavily key in Settings |
| `ChatScreen` | `app/.../ui/chat/ChatScreen.kt` | Add search toggle + citation rendering |
| `ChatViewModel` | `app/.../ui/chat/ChatViewModel.kt` | Extend with Ask mode: search before generate, inject citations |
| `LlamaEngine` | `:inference/.../LlamaEngine.kt` | Generate with search-augmented prompt |

## Prerequisites found during plan review
1. **No Ask mode exists yet** — ChatScreen is chat-only; need search toggle + Ask-mode prompt builder.
2. **No Settings screen exists** — shell placeholder (WINDOWS.md id 4); build real Settings with API key forms.
3. **No citation rendering in markdown** — need `[n]` citation links in MarkdownText + source sheet.
4. **`ChatUiState` has no search-related fields** — add `searchEnabled`, `searchResults`, `citations`, `offlineChip`.
5. **No `:app` dependency on `:tools-web`** — must add (03-01 T01 notes it; confirm).

## Task Breakdown

### T01: Add `:app` → `:tools-web` dependency
**Description**: Wire `:app` to depend on `:tools-web` so `ChatViewModel` can call `SearchProvider` and `Fetcher`.

**Files to Modify**:
- `app/build.gradle.kts` — add `implementation(projects(":tools-web"))`

**Verification**:
- `:app:assembleDebug` resolves `:tools-web` classes

### T02: Search toggle in ChatScreen + Ask-mode ViewModel
**Description**: Add per-conversation search toggle and `AskViewModel` that searches before generating.

**Files to Create/Modify**:
- `app/src/main/java/com/cogsack/app/ui/chat/AskViewModel.kt` (new) — extends ChatViewModel pattern with search
- `app/src/main/java/com/cogsack/app/ui/chat/ChatScreen.kt` — add search toggle chip/button
- `app/src/main/java/com/cogsack/app/ui/chat/ChatUiState.kt` — add `searchEnabled: Boolean`, `searchResults: List<SearchHit>?`, `citations: Map<Int, SearchHit>`

**AskViewModel behavior**:
- On `sendUserMessage()` with search enabled:
  1. Call `SearchProvider.search(query, n=5)` → `List<SearchHit>`
  2. Build augmented prompt: user question + "Search results: [1] title — snippet\n[2] …\nAnswer with citations using [n] format."
  3. Generate via `LlamaEngine.generateStreaming()`
  4. Parse `[n]` citations from generated text → map to `SearchHit` for citation chips
- On search disabled: normal chat path (Phase 2 behavior)
- Search failure: fall back to normal chat, show "Search unavailable" chip

**Verification**:
- JVM unit test: AskViewModel calls SearchProvider when enabled, skips when disabled
- JVM unit test: search error → falls back to normal chat, emits offline chip
- Compose preview: search toggle on/off states

### T03: Numbered citation rendering ([1], [2], …)
**Description**: Render citation markers in assistant messages as tappable chips linking to source sheet.

**Files to Create/Modify**:
- `app/src/main/java/com/cogsack/app/ui/chat/CitationChip.kt` (new) — composable `[n]` chip
- `app/src/main/java/com/cogsack/app/ui/chat/MarkdownText.kt` — extend to recognize `[n]` citation markers and render as `CitationChip`
- `app/src/main/java/com/cogsack/app/ui/chat/SourceSheet.kt` (new) — bottom sheet showing citation list with title, URL, snippet; tap opens URL in browser/custom tab

**Citation format**: Model generates `[1]`, `[2]` inline. `AskViewModel` maps `1 → SearchHit(0)` etc. `CitationChip` shows `[n]` and opens `SourceSheet` on tap.

**Verification**:
- JVM unit test: citation markers parsed from generated text, mapped to SearchHit indices
- Compose preview: citation chip renders `[1]` with source link
- UI test (device): tap citation → source sheet opens with title + URL

### T04: Settings screen — search API keys
**Description**: Settings form to add/edit/remove Tavily (and future provider) API keys, stored encrypted via `ApiKeyStore`.

**Files to Create**:
- `app/src/main/java/com/cogsack/app/ui/settings/SettingsScreen.kt` (replace shell)
- `app/src/main/java/com/cogsack/app/ui/settings/SettingsViewModel.kt` (new)
- `app/src/main/java/com/cogsack/app/ui/settings/ApiKeyForm.kt` (new) — provider selector + key input + save/delete

**Settings content**:
- Search provider selection: Tavily (default), Exa, Brave, Serper (future stubs)
- API key input field (masked, `visiblePassword` toggle)
- "Save key" → `ApiKeyStore.putKey("tavily", key)` → encrypted
- "Test key" → call `SearchProvider.search("test", 1)` → success/error toast
- "Remove key" → `ApiKeyStore.removeKey("tavily")`
- Keyless fallback status chip: "DuckDuckGo fallback: available (best-effort)"

**Verification**:
- JVM unit test: SettingsViewModel saves/removes key via ApiKeyStore
- Compose preview: settings form states (empty, key saved, invalid)
- Device test (optional): save Tavily key → survives process death → search works

### T05: Offline handling + search-unavailable UX
**Description**: When search is unavailable (no key, network down, rate limited), degrade gracefully.

**Files to Modify**:
- `app/src/main/java/com/cogsack/app/ui/chat/AskViewModel.kt` — offline chip logic
- `app/src/main/java/com/cogsack/app/ui/chat/ChatScreen.kt` — offline chip UI

**Behavior**:
- No key configured → search disabled by default, prompt user to add key in Settings
- Network error → "Search unavailable — answering from model knowledge" chip
- Rate limited (429) → "Search rate limited — try again later" chip
- Model answers from memory; no citations shown

**Verification**:
- JVM unit test: no key → searchDisabled=true, offline chip shown
- JVM unit test: network error → fallback to normal chat, offline chip emitted

### T06: Unit & integration tests for `:app` Ask mode
**Description**: Comprehensive test coverage for Ask mode UI and ViewModel.

**Run Command**:
```bash
./gradlew :app:testDebugUnitTest :tools-web:testDebugUnitTest :core:testDebugUnitTest lintDebug
```

**Verification**:
- All unit tests pass (>80% coverage on new `:app` Ask mode code)
- `:app:assembleDebug` and `:tools-web:assembleDebug` green
- `lintDebug` passes with 0 errors

---

## Dependencies Between Tasks

```
T01 (dep) ──> T02 (AskViewModel) ──> T03 (citations) ──┐
                                                       ├─> T06 (tests)
T01 (dep) ──> T04 (Settings) ──────────────────────────┘
T01 (dep) ──> T05 (offline UX) ────────────────────────┘
T03 (citations) ─────────────────────────────────────> T04 (source sheet in settings context)
```

**Critical Path**: T01 → T02 → T03/T04/T05 → T06

---

## UAT / Acceptance Criteria (Phase 3 Gate — Part 2)

| # | Criterion | How Verified |
|---|-----------|--------------|
| 1 | **Search toggle works** | Toggle on/off in ChatScreen; search enabled → AskViewModel calls SearchProvider |
| 2 | **Numbered citations render** | Model answer contains [1], [2]; rendered as tappable citation chips |
| 3 | **Source sheet opens** | Tap citation → bottom sheet with title, URL, snippet; tap URL opens browser |
| 4 | **API key settings** | Save Tavily key → encrypted storage; test key → search succeeds; remove key → falls back to DuckDuckGo |
| 5 | **Offline degradation** | No key / network down → "Search unavailable" chip, model answers from memory, no crash |
| 6 | **Citation answer quality** | Question needing fresh info → answer with working numbered citations (on small model, device test) |
| 7 | **All unit tests pass** | `./gradlew :app:testDebugUnitTest :tools-web:testDebugUnitTest :core:testDebugUnitTest` → 0 failures |
| 8 | **Lint clean** | `./gradlew lintDebug` → 0 errors |

---

## Device-Specific Considerations (Infinix X6728B)

| Concern | Mitigation |
|---------|------------|
| **Search on device** | Tavily API call on `Dispatchers.IO`; 10s timeout; show loading state |
| **Citation rendering** | Compose `CitationChip` inside `MarkdownText`; tap opens `SourceSheet` bottom sheet |
| **API key entry** | Settings screen with masked input; stored via Android Keystore (EncryptedSharedPreferences) |
| **No device attached yet** | All T01–T05 verified on JVM; device test (citation answer quality) requires Infinix X6728B |
| **Keyless DuckDuckGo on mobile** | May work on residential/mobile IP; still best-effort, show degradation chip |

---

## New Dependencies to Add
None beyond 03-01 (OkHttp, jsoup, flexmark, security-crypto already added). `:app` adds `implementation(projects(":tools-web"))`.

---

## Definition of Done
- [ ] All 8 UAT criteria met
- [ ] All unit tests pass (>80% coverage on new `:app` Ask mode code)
- [ ] `./gradlew :app:assembleDebug :tools-web:assembleDebug :core:assembleDebug lintDebug` exits 0
- [ ] Search toggle + citations + source sheet + settings all unit-tested
- [ ] ADR written for: Ask mode search augmentation, citation format, offline degradation strategy
