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
3. **Citations must be real**: only render `[n]` markers that map to an actual retrieved source; invalid `[n]` (e.g., `[7]` when only 4 results) render as plain text, never as clickable links. Unit-tested.
4. Source sheet: tap a citation to view source URL + snippet
5. Settings screen: add/remove/search API keys for Tavily (and future providers), encrypted storage
6. **Block unsafe URLs in fetcher**: allow only `http`/`https`; reject loopback (`127.0.0.0/8`, `::1`), link-local (`169.254.0.0/16`, `fe80::/10`), private ranges (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7`). Validate **after redirects** — a public URL may redirect to a private one.
7. **Keep API keys out of everything**: Settings field masked (`visiblePassword` toggle); never log keys or include in error messages; exclude encrypted keystore from Android backup/device transfer (`dataExtractionRules`, `android:allowBackup=false` for the encrypted store file).
8. **Show search state**: visible indicator for "searching", "fetching", "using fallback", "offline"; show the exact query the model searched for so bad answers can be traced.
9. Offline handling: search unavailable → answer from model memory, show "offline" chip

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
4. **`ChatUiState` has no search-related fields** — add `searchEnabled`, `searchResults`, `citations`, `offlineChip`, **`searchState` (searching/fetching/fallback/offline), `lastSearchQuery`**.
5. **No `:app` dependency on `:tools-web`** — must add (03-01 T01 notes it; confirm).
6. **Fetcher lacks IP-range validation** — add check for private/loopback/link-local IPs after redirects (new T07).
7. **No backup exclusion for encrypted key store** — add `dataExtractionRules` + `allowBackup=false` for the keystore file (new T08).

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

### T03: Numbered citation rendering ([1], [2], …) — **validated against real sources**
**Description**: Render citation markers in assistant messages as tappable chips linking to source sheet. **Only render `[n]` as a link if it maps to an actual retrieved `SearchHit`; invalid indices (e.g., `[7]` when only 4 results) render as plain text.**

**Files to Create/Modify**:
- `app/src/main/java/com/cogsack/app/ui/chat/CitationChip.kt` (new) — composable `[n]` chip
- `app/src/main/java/com/cogsack/app/ui/chat/MarkdownText.kt` — extend to recognize `[n]` citation markers and render as `CitationChip` **with bounds checking**
- `app/src/main/java/com/cogsack/app/ui/chat/SourceSheet.kt` (new) — bottom sheet showing citation list with title, URL, snippet; tap opens URL in browser/custom tab

**Citation format**: Model generates `[1]`, `[2]` inline. `AskViewModel` maps `1 → SearchHit(0)` etc. `CitationChip` shows `[n]` and opens `SourceSheet` on tap. **If index >= citations.size, render as plain text `[n]`**.

**Verification**:
- JVM unit test: citation markers parsed from generated text, mapped to SearchHit indices
- **JVM unit test: citation index out of bounds → plain text, not clickable**
- Compose preview: citation chip renders `[1]` with source link
- UI test (device): tap citation → source sheet opens with title + URL

### T04: Settings screen — search API keys (masked, no-log, backup-excluded)
**Description**: Settings form to add/edit/remove Tavily (and future provider) API keys, stored encrypted via `ApiKeyStore`.

**Files to Create**:
- `app/src/main/java/com/cogsack/app/ui/settings/SettingsScreen.kt` (replace shell)
- `app/src/main/java/com/cogsack/app/ui/settings/SettingsViewModel.kt` (new)
- `app/src/main/java/com/cogsack/app/ui/settings/ApiKeyForm.kt` (new) — provider selector + key input + save/delete
- `app/src/main/res/xml/data_extraction_rules.xml` (new) — exclude encrypted keystore from backup/device transfer
- `app/src/main/AndroidManifest.xml` — add `android:allowBackup="false"` for the encrypted store file, reference `dataExtractionRules`

**Settings content**:
- Search provider selection: Tavily (default), Exa, Brave, Serper (future stubs)
- API key input field (**masked**, `visiblePassword` toggle, `inputType = textPassword | textVisiblePassword`)
- **"Save key" → `ApiKeyStore.putKey("tavily", key)` → encrypted; never logged; never in error messages**
- "Test key" → call `SearchProvider.search("test", 1)` → success/error toast (**key redacted in any log**)
- "Remove key" → `ApiKeyStore.removeKey("tavily")`
- Keyless fallback status chip: "DuckDuckGo fallback: available (best-effort)"
- **Backup exclusion**: `data_extraction_rules.xml` excludes `files/keystore/*` (or the specific encrypted prefs file); `AndroidManifest.xml` sets `android:fullBackupContent="@xml/data_extraction_rules"` and `android:allowBackup="false"` for the encrypted store

**Verification**:
- JVM unit test: SettingsViewModel saves/removes key via ApiKeyStore
- **JVM unit test: key never appears in logs or error messages (grep test)**
- **JVM unit test: data_extraction_rules.xml excludes the encrypted keystore path**
- Compose preview: settings form states (empty, key saved, invalid)
- Device test (optional): save Tavily key → survives process death → search works

### T05: Offline handling + search-unavailable UX + **search state indicator**
**Description**: When search is unavailable (no key, network down, rate limited), degrade gracefully. **Show a visible state indicator for searching/fetching/fallback/offline, and display the exact query the model searched for.**

**Files to Modify**:
- `app/src/main/java/com/cogsack/app/ui/chat/AskViewModel.kt` — offline chip logic + search state flow
- `app/src/main/java/com/cogsack/app/ui/chat/ChatScreen.kt` — offline chip UI + **search state indicator + last query display**
- `app/src/main/java/com/cogsack/app/ui/chat/ChatUiState.kt` — add `searchState: SearchState`, `lastSearchQuery: String?`

**SearchState enum** (new in `ChatUiState.kt`):
```kotlin
sealed interface SearchState {
    data class Searching(val query: String) : SearchState
    data class Fetching(val url: String) : SearchState
    data class UsingFallback(val query: String, val provider: String) : SearchState
    data class Offline(val reason: String) : SearchState
    object Idle : SearchState
}
```

**Behavior**:
- No key configured → search disabled by default, prompt user to add key in Settings
- Network error → "Search unavailable — answering from model knowledge" chip
- Rate limited (429) → "Search rate limited — try again later" chip
- **When search enabled: emit `Searching(query)` → `Fetching(url)` per result → `UsingFallback(query, "DuckDuckGo")` if fallback triggered → `Offline(reason)` on failure**
- Model answers from memory; no citations shown when offline/fallback
- **UI shows current `SearchState` as a small chip/badge; `lastSearchQuery` shown when in Searching/Fetching/Fallback state**

**Verification**:
- JVM unit test: no key → searchDisabled=true, offline chip shown
- JVM unit test: network error → fallback to normal chat, offline chip emitted
- **JVM unit test: AskViewModel emits Searching → Fetching → UsingFallback → Offline state sequence**
- **JVM unit test: lastSearchQuery populated with the query sent to SearchProvider**

### T07: Fetcher IP-range validation (SSRF protection)
**Description**: Extend `HttpFetcher` to reject URLs resolving to loopback, link-local, or private IP ranges. Validate **after redirects** — a public URL may redirect to an internal address.

**Files to Modify**:
- `tools-web/src/main/java/com/cogsack/app/tools/web/Fetcher.kt` — add IP validation logic
- `tools-web/src/test/java/com/cogsack/app/tools/web/HttpFetcherTest.kt` — add tests for IP blocking

**Validation logic**:
1. Parse initial URL → check scheme (http/https only, already done)
2. After each redirect, resolve the final URL's host to IP(s) via `InetAddress.getAllByName()`
3. Reject if any IP matches:
   - Loopback: `127.0.0.0/8` (IPv4), `::1/128` (IPv6)
   - Link-local: `169.254.0.0/16` (IPv4), `fe80::/10` (IPv6)
   - Private: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` (IPv4), `fc00::/7` (IPv6)
4. Also reject hostnames that resolve to these ranges (covers sandbox preview server, localhost, etc.)

**Verification**:
- JVM unit test: `http://127.0.0.1:8080` → rejected
- JVM unit test: `http://192.168.1.100` → rejected
- JVM unit test: `http://10.0.0.5` → rejected
- JVM unit test: `http://172.16.0.1` → rejected
- JVM unit test: `http://169.254.169.254` (AWS metadata) → rejected
- JVM unit test: `http://[::1]` → rejected
- JVM unit test: `http://[fe80::1]` → rejected
- JVM unit test: `http://[fc00::1]` → rejected
- JVM unit test: public URL `https://example.com` → allowed
- JVM unit test: public URL redirecting to `http://127.0.0.1` → rejected after redirect
- JVM unit test: hostname resolving to private IP → rejected

### T08: Backup/device-transfer exclusion for encrypted key store
**Description**: Ensure the encrypted API key store file is excluded from Android backup and device-to-device transfer. Keystore keys don't survive a restore, so a restored encrypted file would be unreadable and confuse users.

**Files to Create/Modify**:
- `app/src/main/res/xml/data_extraction_rules.xml` (new) — exclude the encrypted prefs/keystore path
- `app/src/main/AndroidManifest.xml` — add `android:fullBackupContent="@xml/data_extraction_rules"` and ensure `android:allowBackup="false"` for the encrypted store context

**Exclusion target**: The encrypted preferences file used by `DataStoreApiKeyStore` (typically `datastore/preferences_*.xml` in app files dir) and any Tink keyset blob in SharedPreferences.

**Verification**:
- XML inspection: `data_extraction_rules.xml` contains `<exclude domain="file" path="datastore/.../preferences_*.xml" />` and `<exclude domain="sharedpref" path="tink_keyset_*.xml" />`
- Manifest inspection: `android:fullBackupContent="@xml/data_extraction_rules"` present
- **JVM unit test (or Robolectric): backup agent respects exclusions**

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
T01 (dep) ──> T05 (offline UX + search state) ─────────┘
T01 (dep) ──> T07 (fetcher IP validation) ─────────────┘
T04 (Settings) ──> T08 (backup exclusion) ─────────────┘
T03 (citations) ─────────────────────────────────────> T04 (source sheet in settings context)
```

**Critical Path**: T01 → T02 → T03/T04/T05/T07 → T08 → T06

---

## UAT / Acceptance Criteria (Phase 3 Gate — Part 2)

| # | Criterion | How Verified |
|---|-----------|--------------|
| 1 | **Search toggle works** | Toggle on/off in ChatScreen; search enabled → AskViewModel calls SearchProvider |
| 2 | **Numbered citations render (validated)** | Model answer contains [1], [2]; rendered as tappable chips; **invalid [n] (e.g., [7] with 4 results) render as plain text** |
| 3 | **Source sheet opens** | Tap citation → bottom sheet with title, URL, snippet; tap URL opens browser |
| 4 | **API key settings (masked, no-log, backup-excluded)** | Save Tavily key → encrypted storage; **field masked**; test key → search succeeds; remove key → falls back to DuckDuckGo; **key never in logs/errors**; **backup exclusion verified** |
| 5 | **Offline degradation + search state indicator** | No key / network down → "Search unavailable" chip; **search state chip shows searching/fetching/fallback/offline**; **last search query shown**; model answers from memory, no crash |
| 6 | **Fetcher blocks unsafe URLs** | `http://127.0.0.1`, `http://192.168.x.x`, `http://10.x.x.x`, redirect to private IP → rejected; public URLs allowed |
| 7 | **Citation answer quality** | Question needing fresh info → answer with working numbered citations (on small model, device test) |
| 8 | **All unit tests pass** | `./gradlew :app:testDebugUnitTest :tools-web:testDebugUnitTest :core:testDebugUnitTest` → 0 failures |
| 9 | **Lint clean** | `./gradlew lintDebug` → 0 errors |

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
- [ ] All 9 UAT criteria met
- [ ] All unit tests pass (>80% coverage on new `:app` Ask mode code, `:tools-web` fetcher IP tests)
- [ ] `./gradlew :app:assembleDebug :tools-web:assembleDebug :core:assembleDebug lintDebug` exits 0
- [ ] Search toggle + citations (validated) + source sheet + settings (masked, backup-excluded) + search state + fetcher IP validation all unit-tested
- [ ] ADR written for: Ask mode search augmentation, citation format, offline degradation strategy, SSRF protection, backup exclusion
