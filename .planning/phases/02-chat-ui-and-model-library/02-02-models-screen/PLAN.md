# PLAN — 02-02: Models Screen — Import, Download with Resume, Delete

## Phase Context
- **Parent Phase**: 02-chat-ui-and-model-library
- **Depends on**: 02-01 (Chat Screen — for navigation context), Phase 1 (ModelManager)
- **Feeds**: Phase 3 (Ask Mode model selector), Phase 5 (Agent model selector)
- **Module**: `:app` (UI), `:inference` (ModelManager), `:data` (Room for model metadata persistence)

## Objective
Build a fully functional Models screen with:
1. List installed GGUF models with metadata (size, quant, context, RAM fit)
2. Import from file picker (SAF) with progress
3. Download from Hugging Face (or direct URL) with resume support
4. Delete with confirmation
5. RAM fit indicator per model (green/yellow/red) using `ModelManager.estimateRamFitWithMetadata()`
6. Tap model → navigate to Chat screen with that model pre-selected

## Integration Points (Existing Phase 1 Code)

| Component | Location | Usage in This Plan |
|-----------|----------|-------------------|
| `ModelManager` | `inference/src/main/java/com/cogsack/app/inference/ModelManager.kt` | `listModels()`, `importModel(uri)`, `deleteModel(path)`, `estimateRamFitWithMetadata()`, `getAvailableRam()` |
| `ModelMetadata` | Same file | Display in list; compute fit |
| `RamFitEstimate` | Same file | Drive UI badge (comfortable/warning/error) |
| `LlamaEngine` | `inference/src/main/java/com/cogsack/app/inference/LlamaEngine.kt` | Not directly used; chat screen loads model |

## Prerequisites found during plan review (2026-12-08)

1. **The manifest is bare.** `app/src/main/AndroidManifest.xml` declares only the launcher activity — no `INTERNET`, no service. Add `android.permission.INTERNET`, `android.permission.POST_NOTIFICATIONS` (runtime request on API 33+), `android.permission.FOREGROUND_SERVICE`, `android.permission.FOREGROUND_SERVICE_DATA_SYNC`, and `<service android:name=".download.DownloadService" android:exported="false" android:foregroundServiceType="dataSync" />`. targetSdk 37 requires the typed `dataSync` permission; without it `startForeground()` throws.
2. **`ModelManager.importModel(uri)` is not SAF-correct.** It names the file from `uri.lastPathSegment` (a document id, not a filename) and copies with no progress, no size check and silent overwrite. T05 replaces that with an `OpenableColumns.DISPLAY_NAME` lookup, a `*/*` picker plus `.gguf` check, progress, free-space check and collision handling.
3. **`:app` has no OkHttp on its classpath** (only `:tools-web` declares it) and no Room. See T01 and the dependency section.
4. **Room wiring is missing project-wide** (same as 02-01 T01): `libs.versions.toml` has no `room-compiler` and `:data` declares neither runtime nor compiler. Land that once, in 02-01, or as the first task here.
5. **RAM fit is time-dependent.** `RamFitEstimate` is computed from `ActivityManager.MemoryInfo` at call time, so recompute it whenever the list is read; never cache a verdict in Room.

## Implementation status (2026-12-08)

Done on the host (compiled, unit-tested, NOT device-tested): T01 (`models` table, v2 +
`MIGRATION_1_2`, schema exported and byte-compared with the generated `2.json`), T02
(`ModelRepository`), T04 (Models screen: list, fit badges, empty state, dialogs,
previews), T05 (SAF import with `DISPLAY_NAME`/`SIZE`, `.part` staging, magic + space
checks, replace prompt), T07 (delete with unload-first, permanent, explained in the
dialog), T08 (disk↔Room reconciliation on start/refresh, in-flight rows preserved),
T03/T06 partially (resumable `DownloadEngine`, OkHttp transport, typed `dataSync`
`DownloadService`, notification with cancel, pause-on-cancel, manual Resume).

**Deferred:** Hugging Face repo file browsing (`GET /api/models/{repo}/tree/main`
pagination + picker). v1 takes a direct `.gguf` link; the dialog says so, and 401/403
is reported as "needs a Hugging Face token (not supported yet)".

**Known gap:** cancelling a transfer removes the row and the `.part` file, so
"pause" is currently cancel-with-progress-retained only via the `PAUSED` state written
when a transfer is interrupted — there is no separate Pause button yet.

Decisions recorded in `docs-adr/ADR-0005-model-library-and-downloads.md`.

## Task Breakdown

### T01: Model Entity & Room Persistence (`:data` module)
**Description**: Persist model metadata in Room for offline list, download progress, and quick UI load.

**Files to Create/Modify**:
- `data/src/main/java/com/cogsack/app/data/db/ModelEntity.kt`
- `data/src/main/java/com/cogsack/app/data/db/ModelDao.kt`
- Update `AppDatabase.kt` to include `ModelEntity`
- Update `AppDatabaseModule.kt` (Hilt)
- `data/build.gradle.kts`: `implementation(libs.androidx.room.runtime)`, `ksp(libs.androidx.room.compiler)`, `androidTestImplementation(libs.androidx.junit)`, `androidTestImplementation(libs.androidx.room.testing)` (Room 2.8.5, minSdk 23 — fine at 26). DAO round-trips are instrumented tests; the project has no Robolectric.

**Entity Design**:
```kotlin
@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val path: String,          // absolute path in filesDir/models/
    val name: String,                      // display name (filename without .gguf)
    val sizeBytes: Long,
    val architecture: String,
    val modelName: String,
    val fileType: String,                  // quantization: Q4_0, Q5_K_M, etc.
    val blockCount: Int,
    val contextLength: Int,
    val headCount: Int,
    val headCountKv: Int,
    val embeddingLength: Int,
    val nCtx: Int,
    val nThreads: Int,
    val downloadedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0,
    val downloadUrl: String? = null,       // if downloaded, store source for re-download
    val downloadProgress: Int = 100,       // 0-100, 100 = complete
    val downloadStatus: String = "complete" // "complete" | "downloading" | "paused" | "failed"
)
```

**DAO Operations**:
- `getAll(): Flow<List<ModelEntity>>` — ordered by lastUsedAt desc
- `upsert(model: ModelEntity)`
- `delete(path: String)`
- `updateProgress(path: String, progress: Int, status: String)`
- `updateLastUsed(path: String)`

**Verification**:
- Unit test: DAO CRUD + Flow emissions
- Unit test: updateProgress emits new list

---

### T02: Model Repository (`:data` module)
**Description**: Repository syncing `ModelManager.listModels()` with Room, handling import/delete.

**Files to Create**:
- `data/src/main/java/com/cogsack/app/data/repository/ModelRepository.kt`
- `data/src/main/java/com/cogsack/app/data/repository/ModelRepositoryImpl.kt`
- Hilt binding in `AppDatabaseModule.kt`

**Key Methods**:
```kotlin
interface ModelRepository {
    fun observeAll(): Flow<List<ModelUiModel>>  // includes RAM fit
    suspend fun importModel(uri: Uri): Result<ModelUiModel>
    suspend fun deleteModel(path: String): Boolean
    suspend fun refreshFromDisk()  // re-scan filesDir/models/ and sync
    suspend fun updateDownloadProgress(path: String, progress: Int, status: String)
    suspend fun markDownloadComplete(path: String, url: String)
}
```

**ModelUiModel** (includes computed fit):
```kotlin
data class ModelUiModel(
    val entity: ModelEntity,
    val ramFit: RamFitEstimate,      // computed via ModelManager
    val isLoaded: Boolean = false    // if currently in LlamaEngine
)
```

**Sync Logic**:
- On `observeAll()` first emission: call `ModelManager.listModels()` → upsert any new files not in DB
- On import: copy via `ModelManager.importModel()` → parse metadata → insert to Room
- On delete: `ModelManager.deleteModel()` → Room delete

**Verification**:
- Unit test: import → appears in Flow
- Unit test: delete → removed from Flow and disk
- Unit test: refreshFromDisk picks up manually added files

---

### T03: Download Manager with Resume (`:app` or new `:data` sub-package)
**Description**: Robust HTTP download with resume, progress, cancellation, checksum verification.

**Files to Create**:
- `app/src/main/java/com/cogsack/app/download/DownloadManager.kt`
- `app/src/main/java/com/cogsack/app/download/DownloadService.kt` (foreground service for background survival)
- `app/src/main/java/com/cogsack/app/download/DownloadNotification.kt`
- `app/src/main/java/com/cogsack/app/download/DownloadState.kt`

**Requirements**:
- Use OkHttp (already in catalog) with `Range` header for resume
- `partial` files (Room row + `.part` file), so a killed download is resumable after process death
- Foreground service with notification showing progress (persists across process death)
- `DownloadService` is a typed `dataSync` FGS: call `startForeground()` within the first seconds of `onStartCommand`, stop the service when no transfer is active (Android 14+ penalises lingering FGS), and re-enqueue interrupted transfers on service restart rather than on app start
- Write with `response.body.source()` (Okio, shipped transitively with OkHttp 5) or `byteStream()` append mode — never buffer a multi-GB body in memory
- Pause/resume/cancel actions in notification
- On completion: verify SHA256 if provided (Hugging Face provides), move to `filesDir/models/`, insert to Room via `ModelRepository`
- Handle network errors, retry with exponential backoff (max 3 retries)
- Support multiple concurrent downloads (max 2)

**DownloadState** (persisted in Room or DataStore for survival):
```kotlin
data class DownloadState(
    val id: String,              // URL hash
    val url: String,
    val destinationPath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: Status,          // PENDING, DOWNLOADING, PAUSED, COMPLETE, FAILED
    val errorMessage: String?,
    val expectedSha256: String?,
    val notificationId: Int
)

enum class Status { PENDING, DOWNLOADING, PAUSED, COMPLETE, FAILED }
```

**Hugging Face Integration**:
- Accept HF repo IDs (e.g., `TheBloke/Llama-3.2-1B-GGUF`) → resolve to specific GGUF file via HF API
- Or accept direct `.gguf` URLs
- Show file size before download (HEAD request)

**Verification**:
- Unit test: DownloadManager resumes from partial file (mock OkHttp)
- Unit test: pause/resume/cancel state transitions
- Integration test: download 100MB test file → verify checksum → appears in Models list
- Manual test: kill app during download → reopen → download resumes from notification

---

### T04: Models Screen Compose UI (`:app` module)
**Description**: Full Models screen with list, import button, download dialog, delete confirmation.

**File**: `app/src/main/java/com/cogsack/app/ui/models/ModelsScreen.kt` (replace shell)

**Components**:
- `ModelList`: `LazyColumn` of `ModelItem`
- `ModelItem`: 
  - Name, quantization badge (Q4_0, etc.), size (formatted)
  - RAM fit indicator: 🟢 Comfortable / 🟡 Warning / 🔴 Too large
  - "Loaded" badge if `isLoaded`
  - Tap → navigate to Chat with model path
  - Long press / menu → Delete
- `EmptyState`: "No models yet" + Import / Download buttons
- `ImportButton`: launches SAF `ACTION_OPEN_DOCUMENT` for `.gguf` files
- `DownloadButton`: opens `DownloadDialog`
- `DownloadDialog`: text field for URL or HF repo, shows file size, starts download
- `DownloadProgressBottomSheet`: shows active downloads with pause/cancel

**Navigation**:
- Tap model → `navController.navigate("chat?modelPath=$path&modelName=$name")`
- Chat screen reads args and pre-loads model

**Verification**:
- Compose preview: empty, populated, downloading states
- UI test: import .gguf via SAF → appears in list
- UI test: download → progress shown → completes → appears in list
- UI test: delete → confirmation → removed from list and disk
- UI test: RAM fit colors match `RamFitEstimate.recommendation`

---

### T05: File Picker Import Flow (`:app` module)
**Description**: Import GGUF from Downloads, Files app, or shared storage via SAF.

**Implementation**:
- `ActivityResultContracts.OpenDocument()` launched with `arrayOf("*/*")` — `.gguf` files usually report `application/octet-stream` but providers vary, so filter on the file extension after selection instead of trusting the MIME type
- Resolve the display name via `OpenableColumns.DISPLAY_NAME` (do not use `uri.lastPathSegment`) and the size via `OpenableColumns.SIZE` for the pre-copy space check
- In `ModelsScreen`: `rememberLauncherForActivityResult` → on result, call `ModelRepository.importModel(uri)`
- Show progress dialog during copy (can be large — 2-4 GB)
- On success: model appears in list, toast "Model imported"
- On failure: error toast with reason

**Edge Cases**:
- File already exists in `modelsDir` → prompt "Replace?" or auto-rename
- Invalid GGUF (magic mismatch) → `ModelManager.importModel` returns null → show error
- OOM during copy (unlikely, streaming copy) → catch and show error

**Verification**:
- Manual: pick .gguf from Downloads → imports → appears in list
- Manual: pick non-GGUF → error toast
- Unit test: importModel copies file, parses metadata, inserts to Room

---

### T06: Download with Resume — UI Integration
**Description**: Wire DownloadManager to Models screen.

**Flow**:
1. User taps "Download" → `DownloadDialog` opens
2. User enters URL or HF repo (e.g., `bartowski/Llama-3.2-1B-GGUF`)
3. App HEAD requests URL → gets `Content-Length`, shows size confirmation
4. User confirms → `DownloadManager.enqueue()` → foreground service starts
5. Notification appears with progress; bottom sheet in app shows same
6. On complete: notification "Download complete", model appears in list
7. On failure: notification "Failed: <reason>", retry action

**HF Repo Resolution** (simplified v1):
- If input matches `owner/repo` pattern → `GET https://huggingface.co/api/models/{repo}/tree/main`, follow `Link: rel="next"` pagination for repos with many files → list `.gguf` entries with their `size` in a picker
- Download from `https://huggingface.co/{repo}/resolve/main/{file}`; that URL 302s to the CDN, so the HEAD for `Content-Length` must follow redirects
- Else treat as a direct URL. Gated/private repos need an HF token, which is out of scope for v1 — surface 401/403 as "This repo needs a Hugging Face token (not supported yet)" instead of a generic failure

**Verification**:
- Manual: download 500MB test file → pause → resume → completes
- Manual: kill app mid-download → reopen → resumes from notification
- Manual: network disconnect → auto-retry → completes

---

### T07: Delete with Confirmation
**Description**: Safe deletion with undo toast.

**Implementation**:
- `ModelItem` menu → "Delete" → `AlertDialog` naming the model and its size (re-downloading 2–4 GB is the real cost, so the dialog must say so)
- On confirm: `ModelRepository.deleteModel(path)` → `ModelManager.deleteModel()`, then the Room row; report the real `Boolean`
- No undo: GGUF files are too large to trash-copy. Snackbar "Model deleted" only, and an ADR records that deletion is permanent.
- If the model is loaded, call `LlamaEngine.unload()` first and wait for it — deleting a file that llama.cpp has mmap'd is undefined behaviour
- If a download for the same destination is in flight, cancel it before deleting

**Verification**:
- UI test: delete model → removed from list and disk
- UI test: delete loaded model → engine unloads first

---

### T08: ModelManager Integration — Sync on App Start
**Description**: Ensure Room matches filesystem on cold start.

**Implementation**:
- In `ModelRepositoryImpl` constructor or `refreshFromDisk()`: 
  - Scan `filesDir/models/` for `.gguf` files
  - For each: if not in Room, parse header via `ModelManager.parseGgufHeader()` → insert
  - For each in Room: if file missing → delete Room row (orphaned)
- Call `refreshFromDisk()` on app start (in `ModelRepositoryImpl` init block) and pull-to-refresh

**Verification**:
- Manual: add .gguf via `adb push` → open app → appears in list
- Manual: delete file via `adb shell rm` → open app → removed from list

---

### T09: Unit & Integration Tests
**Description**: Test coverage for all new download, import, delete logic.

**Test Files**:
- `data/src/test/.../ModelDaoTest.kt`
- `data/src/test/.../ModelRepositoryTest.kt`
- `app/src/test/.../DownloadManagerTest.kt` (mock OkHttp)
- `app/src/test/.../ModelsViewModelTest.kt` (if ViewModel extracted)
- `app/src/androidTest/.../ModelsScreenImportTest.kt`
- `app/src/androidTest/.../ModelsScreenDownloadTest.kt`
- `app/src/androidTest/.../ModelsScreenDeleteTest.kt`

**Run Command**:
```bash
./gradlew :data:testDebugUnitTest :app:testDebugUnitTest
```

---

## Dependencies Between Tasks

```
T01 (Room ModelEntity) ──> T02 (ModelRepository) ──> T04 (Screen), T05 (Import), T06 (Download), T07 (Delete)
T03 (DownloadManager) ───> T06 (Download UI)
T08 (Sync) ──────────────> T02 (Repository init)
T09 (Tests) ─────────────> ALL
```

**Critical Path**: T01 → T02 → T04 (with T05, T06, T07 feeding T04)

---

## UAT / Acceptance Criteria (Phase 2 Gate — Combined with 02-01)

| # | Criterion | How Verified |
|---|-----------|--------------|
| 1 | **List shows all installed models with metadata** | `adb push` 3 models → open Models screen → all 3 listed with name, size, quant, context |
| 2 | **RAM fit indicator accurate** | 1B model on 3.8GB → 🟢; 3B model → 🟡 or 🔴 per `estimateRamFitWithMetadata` |
| 3 | **Import from file picker works** | Pick .gguf from Downloads → appears in list → can open in Chat |
| 4 | **Download with resume works** | Start 500MB download → pause → resume → completes → model in list |
| 5 | **Download survives process death** | Start download → kill app → reopen → download continues from notification |
| 6 | **Delete removes file and DB entry** | Delete model → file gone from `filesDir/models/`, absent from list |
| 7 | **Tap model opens Chat with that model** | Tap model → Chat screen loads → model name in toolbar → can chat |
| 8 | **Sync picks up external changes** | `adb push` model → pull-to-refresh → appears; `adb rm` model → refresh → gone |
| 9 | **All unit tests pass** | `./gradlew :data:testDebugUnitTest :app:testDebugUnitTest` → 0 failures |
| 10 | **Lint clean** | `./gradlew lintDebug` → 0 errors |

---

## Device-Specific Considerations (Infinix X6728B, ~3.8 GB RAM)

| Concern | Mitigation |
|---------|------------|
| **Large file downloads** | Stream to disk (not memory); OkHttp `sink()` writes directly to file |
| **Storage space** | Check `StatFs` free space before download; show warning if < model size + 500MB |
| **RAM fit for downloaded models** | Compute `RamFitEstimate` immediately after download completes; show in list |
| **Background download survival** | Foreground service + `setForeground()` with notification; `START_STICKY` |
| **Notification channel** | Create "Model Downloads" channel (importance LOW) on first run |
| **Battery optimization** | Request "Unrestricted" battery usage for download service (guide user in settings) |

---

## New Dependencies

No new catalog entries beyond Room: `okhttp = "5.5.1"` already exists and brings Okio transitively (use `response.body.source()`), and `kotlinx-serialization-json = "1.13.0"` covers the Hugging Face API responses. `:app` therefore only needs `implementation(libs.okhttp)` and `implementation(libs.kotlinx.serialization.json)`, plus the `kotlin-serialization` plugin alias. Do not pin a separate Okio version — Okio/Kotlin metadata mismatches are a common build break.

---

## Definition of Done
- [ ] All 10 UAT criteria met
- [ ] All unit tests pass (target: >80% coverage on new code)
- [ ] `./gradlew :app:assembleDebug :data:assembleDebug :inference:assembleDebug lintDebug` exits 0
- [ ] Manual test on Infinix X6728B (or equivalent) passes all UAT
- [ ] ADR written for: download resume strategy, foreground service lifecycle, Room sync approach