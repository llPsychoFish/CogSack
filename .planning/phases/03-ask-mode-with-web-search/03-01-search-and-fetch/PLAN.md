# PLAN — 03-01: SearchProvider + keyed provider + DuckDuckGo fallback, fetcher + HTML cleaner

## Phase Context
- **Parent Phase**: 03-ask-mode-with-web-search
- **Depends on**: Phase 2 (Chat UI & Model Library — CODE-COMPLETE, device verification pending)
- **Feeds**: 03-02 (Search UI, citations, settings), Phase 3 Acceptance Gate
- **Module**: `:tools-web` (new module), `:core` (result types), `:app` (consumes via `SearchProvider` interface)

## Objective
Build the web search foundation for Ask mode (Phase 3):
1. `SearchProvider` interface in `:core` (or `:tools-web`) — `suspend fun search(q: String, n: Int): Result<List<SearchHit>>`
2. Keyed provider (Tavily default — 1,000 credits/month free, no card) with user API key stored via Android Keystore-backed encryption
3. Keyless DuckDuckGo HTML fallback (best-effort, degrades gracefully on bot challenges)
4. Fetcher + HTML cleaner (Jsoup + flexmark-java pipeline) returning compact markdown with source URL
5. Unit tests on JVM for all providers and the fetcher

## Research Summary (2026-12-09)
**Search providers (2026 pricing, verified against vendor docs):**

| Provider | Free Tier | Card Required | Keyless | Best For |
|----------|-----------|---------------|---------|----------|
| Tavily | 1,000 credits/month (1 credit = basic search) | No | Yes (`X-Tavily-Access-Mode: keyless`, unpublished limits) | Default keyed provider; good free allowance |
| Exa | $10/month + $10 onboarding bonus (first team only) | No | No | Alternative if Tavily unavailable |
| Brave | $5/month credit (~1,000 searches), then $5/1K | Yes | No | Production if user pays |
| Serper | 2,500 one-time queries (6 months) | No | No | Fallback keyed option |
| DuckDuckGo HTML scraping | Free, unofficial | No | Yes | Keyless fallback — **unreliable** (bot challenges, 202/captcha, rate-limited) |

**HTML-to-markdown cleaning:**
- Jsoup is NOT an HTML-to-Markdown converter; it parses/repairs/cleans HTML only.
- Pipeline: Jsoup fetch + cleanup (remove `script, style, nav, footer, .cookie-banner`; select `article`/`main`) → `flexmark-java` `flexmark-html2md-converter` 0.64.8 for actual HTML→Markdown.
- jsoup does not execute JavaScript; accept server-rendered content gaps.

**API key storage:**
- **DEPRECATED**: `androidx.security:security-crypto` (EncryptedSharedPreferences, MasterKey) — deprecated since 1.1.0 (July 2025).
- **Use instead**: Jetpack Preferences DataStore + Google Tink AEAD (AES-256-GCM) + Android Keystore master key. See ADR-0006 (to be written).

## Integration Points (Existing Code)
| Component | Location | Usage in This Plan |
|-----------|----------|-------------------|
| `SearchProvider` interface | `:tools-web/src/main/java/com/cogsack/app/tools/web/SearchProvider.kt` (new) | Implemented by `TavilySearchProvider` and `DuckDuckGoHtmlSearchProvider` |
| `SearchHit` data class | `:core/src/main/java/com/cogsack/app/core/model/SearchHit.kt` (new) | `title`, `url`, `snippet`, `source` |
| `Fetcher` interface | `:tools-web/src/main/java/com/cogsack/app/tools/web/Fetcher.kt` (new) | `suspend fun fetch(url: String): Result<FetchResult>` |
| `FetchResult` | `:core/.../FetchResult.kt` (new) | `url`, `markdown`, `title`, `fetchedAt` |
| `EncryptedStorage` | `:core/.../security/EncryptedApiKeyStore.kt` (new) | Android Keystore-backed key storage |
| `LlamaEngine` | `:inference` | Consumes search results as context (wired in 03-02) |

## Prerequisites found during plan review
1. **`:tools-web` module does not exist** — create it with Kotlin, OkHttp, jsoup, flexmark-html2md-converter dependencies; depends on `:core` only.
2. **No `SearchProvider` interface exists** — ARCHITECTURE.md §Key interfaces declares it but it was never implemented.
3. **No security/crypto module exists** — need `androidx.security:security-crypto` for EncryptedSharedPreferences.
4. **No `libs.versions.toml` entries** for OkHttp, jsoup, flexmark, security-crypto — add them.
5. **`:app` has no dependency on `:tools-web`** — add it in `app/build.gradle.kts`.
6. **Internet permission** — already in manifest (required for model downloads and search).

## Task Breakdown

### T01: Create `:tools-web` module and dependencies
**Description**: New Gradle module for web search/fetch tools. Depends on `:core` only. Direction: `:app` → `:tools-web` → `:core`.

**Files to Create/Modify**:
- `tools-web/build.gradle.kts` (new)
- `settings.gradle.kts` — add `:tools-web` project
- `gradle/libs.versions.toml` — add `okhttp`, `okhttp-logging-interceptor`, `jsoup`, `flexmark-html2md-converter`, `androidx-security-crypto`
- `tools-web/src/main/java/com/cogsack/app/tools/web/ToolsWebModule.kt` (new) — Hilt `@Module` bindings

**Dependencies** (in `tools-web/build.gradle.kts`):
```kotlin
implementation(projects(":core"))
implementation(libs.okhttp)
implementation(libs.okhttp.logging.interceptor)
implementation(libs.jsoup)
implementation("com.vladsch.flexmark:flexmark-html2md-converter:0.64.8")
implementation(libs.androidx.datastore.preferences)
implementation(libs.tink.android)
```

**Verification**:
- `:tools-web:assembleDebug` exits 0
- Module appears in `./gradlew projects`

### T02: Core model types (`:core` module)
**Description**: `SearchHit`, `FetchResult`, and `Result`-based error types shared across modules.

**Files to Create**:
- `core/src/main/java/com/cogsack/app/core/model/SearchHit.kt`
- `core/src/main/java/com/cogsack/app/core/model/FetchResult.kt`

**Types**:
```kotlin
data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String  // provider name: "tavily", "duckduckgo"
)

data class FetchResult(
    val url: String,
    finalTitle: String?,
    val markdown: String,
    val fetchedAt: Long = System.currentTimeMillis()
)
```

**Verification**:
- JVM unit test: data class serialization/equality
- `:core:testDebugUnitTest` green

### T03: Encrypted API key store (`:core` module)
**Description**: Android Keystore-backed Tink AEAD (AES-256-GCM) + Preferences DataStore wrapper for storing user search API keys.

**Files to Create**:
- `core/src/main/java/com/cogsack/app/core/security/EncryptedApiKeyStore.kt`
- `core/src/main/java/com/cogsack/app/core/security/ApiKeyStore.kt` (interface)
- `core/src/main/java/com/cogsack/app/core/security/TinkKeysetManager.kt` (keyset handling)

**Interface**:
```kotlin
interface ApiKeyStore {
    suspend fun getKey(provider: String): String?
    suspend fun putKey(provider: String, key: String)
    suspend fun removeKey(provider: String)
    suspend fun hasKey(provider: String): Boolean
}
```

**Implementation**: Preferences DataStore stores Base64-encoded Tink-encrypted values. Tink keyset (AES-256-GCM) managed by `AndroidKeysetManager`, master key anchored in Android Keystore (`android-keystore://cogsack_master_key`). Keyset blob persisted in SharedPreferences (not DataStore) per Tink pattern. Provider names as DataStore keys: "tavily", "exa", "brave", "serper".

**Verification**:
- JVM unit test (Robolectric or mock `Context`): round-trip get/put/remove
- Instrumented test on device: key survives process death, cleared on app uninstall
- ADR-0006 records the DataStore+Tink+Keystore decision

### T04: Tavily keyed search provider (`:tools-web` module)
**Description**: Primary keyed search provider using Tavily API.

**Files to Create**:
- `tools-web/src/main/java/com/cogsack/app/tools/web/providers/TavilySearchProvider.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/providers/TavilySearchProviderTest.kt`

**API**: `POST https://api.tavily.com/search`, header `Authorization: Bearer <key>`, body `{query, search_depth: "basic", max_results: n, include_answer: false}`. Response: `results[]` with `title`, `url`, `content`.

**Auth**: key from `ApiKeyStore.getKey("tavily")`; if missing, fall back to keyless DuckDuckGo.

**Keyless eval**: `X-Tavily-Access-Mode: keyless` header (no key needed, unpublished rate limits) — useful for testing before user configures a key.

**Error handling**: 401/403 → invalid key, surface "Invalid API key"; 429 → rate limited, surface "Search rate limited"; network error → fall back to DuckDuckGo.

**Verification**:
- JVM unit test: maps Tavily JSON response to `List<SearchHit>` (mock OkHttp)
- JVM unit test: 401 → error, 429 → error, empty results → empty list
- Device test (optional): real Tavily key returns results

### T05: DuckDuckGo HTML keyless fallback (`:tools-web` module)
**Description**: Best-effort keyless search via DuckDuckGo HTML scraping. Degrades gracefully.

**Files to Create**:
- `tools-web/src/main/java/com/cogsack/app/tools/web/providers/DuckDuckGoHtmlSearchProvider.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/providers/DuckDuckGoHtmlSearchProviderTest.kt`

**Implementation**: `GET https://html.duckduckgo.com/html/?q=<query>`, parse result links with jsoup selectors (`.result__a`, `.result__snippet`). Detect bot challenge page (`id="challenge-form"` or HTTP 202) → return empty list with "Search temporarily unavailable" signal.

**Reliability**: document that this is best-effort; no SLA; rate-limited on datacenter IPs.

**Verification**:
- JVM unit test: parses a fixture HTML page into `List<SearchHit>`
- JVM unit test: bot-challenge HTML → empty list, no crash
- JVM unit test: malformed HTML → empty list, no crash

### T06: SearchProvider interface + factory (`:tools-web` module)
**Description**: The `SearchProvider` interface and a factory that selects keyed vs keyless based on configured key.

**Files to Create**:
- `tools-web/src/main/java/com/cogsack/app/tools/web/SearchProvider.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/SearchProviderFactory.kt`

**Interface**:
```kotlin
interface SearchProvider {
    val name: String
    suspend fun search(q: String, n: Int): Result<List<SearchHit>>
}
```

**Factory logic**:
- If Tavily key present → `TavilySearchProvider`
- Else → `DuckDuckGoHtmlSearchProvider`
- If Tavily fails (network/rate limit) → transparently fall back to DuckDuckGo for that call

**Verification**:
- JVM unit test: factory returns Tavily when key present, DuckDuckGo when absent
- JVM unit test: Tavily error → DuckDuckGo fallback (mock both providers)

### T07: Fetcher + HTML-to-markdown cleaner (`:tools-web` module)
**Description**: Fetch a URL, extract main content, clean to markdown, return with source URL.

**Files to Create**:
- `tools-web/src/main/java/com/cogsack/app/tools/web/Fetcher.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/FetcherImpl.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/HtmlCleaner.kt`
- `tools-web/src/main/java/com/cogsack/app/tools/web/FetcherTest.kt`

**Fetcher**: OkHttp GET with timeout (10s), user-agent "CogSackFetcher/1.0", follow redirects. Max response size cap (2 MB).

**HtmlCleaner pipeline**:
1. jsoup parse (`Jsoup.connect(url).get()` or `Jsoup.parseBodyFragment(html)`)
2. Remove `script, style, noscript, nav, footer, header, .cookie-banner, .ad, iframe, form`
3. Select content: `article` → `main` → `body` fallback
4. flexmark-java `FlexmarkHtmlConverter` → markdown
5. Truncate to token budget (~2000 chars ≈ 500 tokens for context injection)
6. Return `FetchResult(url, title, markdown, fetchedAt)`

**Verification**:
- JVM unit test: cleans a fixture article HTML → markdown with headings, links, no nav clutter
- JVM unit test: script/style tags removed
- JVM unit test: oversized HTML truncated to budget
- JVM unit test: 404/500 → error result, no crash

### T08: Unit & integration tests for `:tools-web`
**Description**: Comprehensive test coverage for all new `:tools-web` code.

**Run Command**:
```bash
./gradlew :tools-web:testDebugUnitTest :core:testDebugUnitTest lintDebug
```

**Verification**:
- All unit tests pass (>80% coverage on new code)
- `:tools-web:assembleDebug` and `:core:assembleDebug` green
- `lintDebug` passes with 0 errors

---

## Dependencies Between Tasks

```
T01 (module) ──> T02 (core types) ──> T04 (Tavily) ──┐
T01 (module) ──> T03 (key store) ──> T06 (factory) ──┼─> T08 (tests)
T01 (module) ──> T05 (DuckDuckGo) ──> T06 (factory) ─┘
T01 (module) ──> T07 (fetcher) ─────────────────────┘
T03 (key store) ───────────────────────────────────> T04 (Tavily auth)
```

**Critical Path**: T01 → T02 → T04/T05/T07 → T06 → T08

---

## UAT / Acceptance Criteria (Phase 3 Gate — Part 1)

| # | Criterion | How Verified |
|---|-----------|--------------|
| 1 | **SearchProvider interface exists** | `SearchProvider.search()` compiles and returns `Result<List<SearchHit>>` |
| 2 | **Tavily keyed provider works** | Mock OkHttp returns JSON → mapped to `SearchHit` list; 401/429 handled |
| 3 | **DuckDuckGo keyless fallback works** | Fixture HTML parsed into `SearchHit`; bot challenge → empty list |
| 4 | **Factory selects provider by key** | Key present → Tavily; absent → DuckDuckGo; Tavily error → fallback |
| 5 | **Fetcher returns markdown** | Fixture article HTML → clean markdown, source URL preserved |
| 6 | **HTML cleaner strips clutter** | script/style/nav/footer removed from output |
| 7 | **API key stored encrypted** | EncryptedSharedPreferences round-trip; key not in plaintext |
| 8 | **All unit tests pass** | `./gradlew :tools-web:testDebugUnitTest :core:testDebugUnitTest` → 0 failures |
| 9 | **Lint clean** | `./gradlew lintDebug` → 0 errors |

---

## Device-Specific Considerations (Infinix X6728B)

| Concern | Mitigation |
|---------|------------|
| **Network on device** | OkHttp with 10s timeout; search/fetch run on `Dispatchers.IO`, never main thread |
| **Keyless DuckDuckGo on mobile IP** | May work better than datacenter IPs; still treat as best-effort |
| **API key entry** | Settings screen (03-02) prompts for Tavily key; stored via Android Keystore |
| **No device attached yet** | All T01–T07 verified on JVM; device test deferred to 03-02 / Phase 3 gate |

---

## New Dependencies to Add

```toml
# gradle/libs.versions.toml
[libraries]
okhttp = { group = "com.squareup.okhttp3", name = "okhttp", version = "4.12.0" }
okhttp-logging-interceptor = { group = "com.squareup.okhttp3", name = "logging-interceptor", version.ref = "okhttp" }
jsoup = { group = "org.jsoup", name = "jsoup", version = "1.21.1" }
flexmark-html2md-converter = { group = "com.vladsch.flexmark", name = "flexmark-html2md-converter", version = "0.64.8" }
androidx-datastore-preferences = { group = "androidx.datastore", name = "datastore-preferences", version = "1.1.4" }
tink-android = { group = "com.google.crypto.tink", name = "tink-android", version = "1.21.0" }
```

`tools-web/build.gradle.kts` adds all above as `implementation`; `:app` adds `implementation(projects(":tools-web"))`.

---

## Security Notes (from routing requirements)

### 1. Untrusted Data Delimiters
All fetched page content MUST be wrapped in explicit untrusted-data delimiters before being passed to the model context. This prevents prompt injection from fetched content.

**Format**: Prepend `<<<UNTRUSTED_FETCHED_CONTENT>>>` and append `<<<END_UNTRUSTED_FETCHED_CONTENT>>>` to the markdown returned by `Fetcher.fetch()`. The Agent loop (Phase 5) will strip these before passing to the model, but they must be present at the Fetcher boundary.

### 2. Phase 5 Bash Permission Note
In the Phase 5 plan (Agent mode), record that any `bash` tool call after a fetch operation requires a permission prompt — the fetched content may contain commands intended to escape the sandbox.

### 3. Tavily Key Error Handling
Show clear errors for:
- Missing key → "No Tavily API key configured. Add one in Settings to enable web search."
- Invalid/expired key (401/403) → "Invalid Tavily API key. Please update it in Settings."
- Exhausted key (429) → "Tavily rate limit reached. Using DuckDuckGo fallback." + visible fallback indicator in UI (03-02)

---

## Definition of Done
- [ ] All 9 UAT criteria met
- [ ] All unit tests pass (>80% coverage on new `:tools-web` code)
- [ ] `./gradlew :tools-web:assembleDebug :core:assembleDebug :app:assembleDebug lintDebug` exits 0
- [ ] `SearchProvider` interface + Tavily + DuckDuckGo + Fetcher all unit-tested on JVM
- [ ] ADR written for: search provider selection, keyless fallback reliability, HTML→markdown pipeline, API key encryption
