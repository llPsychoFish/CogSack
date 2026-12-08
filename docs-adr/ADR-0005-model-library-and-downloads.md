# ADR-0005 — Model library storage, resumable downloads and deletion

Status: **accepted** (2026-12-08, Phase 2)

## Context

Phase 2 needs a model library: list installed GGUFs with their RAM verdict, import a
file through SAF, download a 1–4 GB model over HTTP with resume, and delete models.
Three decisions are expensive to reverse: where model metadata lives, how a partial
download survives process death, and how deletion behaves.

Constraints: `minSdk 26`, `targetSdk 37`, no telemetry, the only allowed network use
is model download, `:data` must not depend on `:inference` (ARCHITECTURE.md), and the
target device has 3.8 GB RAM and slow storage.

## Decisions

### 1. Room stores *a projection*; the file is the source of truth

`models` (Room v2) holds the GGUF header fields, `downloadStatus`, byte counters and
`lastUsedAt`, so the list renders without touching multi-gigabyte files and a paused
transfer can be described after a restart. The AppDatabase v2 migration
(`MIGRATION_1_2`) creates the table with the exact SQL Room exports to
`data/schemas/.../2.json`.

`ModelsViewModel.refreshFromDisk()` reconciles on every start/refresh: files on disk
that have no row are inserted, complete rows whose file is gone are deleted, and rows
for in-flight downloads (`.part`, not a model yet) are kept.

**RAM fit is never stored.** `RamFitEstimate` depends on `ActivityManager` free memory
at read time; a cached "fits" would be a lie after the user opens another app. It is
recomputed per list emission.

### 2. Resume state is the `.part` file, not a database column

A download writes to `<name>.gguf.part`; its **length is the resume offset**. The
engine opens the URL with `Range: bytes=<len>-` and appends. Consequences:

- No separate "downloaded bytes" authority to get out of sync — the DB counters are
  display/progress only.
- Process death loses nothing: the service is restarted, or the user taps Resume, and
  the transfer continues from disk.
- A server that ignores `Range` (answers 200) makes resume unsafe, so the engine
  detects that and restarts the file instead of appending a duplicate.
- Free space is checked before an import; downloads check on the fly via IOException.
- SHA-256 is verified after completion when a digest is supplied (Hugging Face
  provides one for `resolve` URLs), computed by streaming the finished file.

### 3. Transfers run in a typed `dataSync` foreground service

A multi-gigabyte write must survive backgrounding, and Android 14+/15 requires the
declared `foregroundServiceType="dataSync"` plus the matching manifest permission —
without it `startForeground()` throws on `targetSdk 37`.

The service starts foreground immediately in `onStartCommand` (before any network
work), keeps one queue, updates its notification at most every 500 ms, and calls
`ServiceCompat.stopForeground(STOP_FOREGROUND_DETACH)` as soon as the queue drains so
the completion/error notification survives but nothing lingers (Android 14+ penalises
long-lived FGS). `POST_NOTIFICATIONS` is requested from the Models screen before the
first download; if denied, the transfer still runs — only the notification is lost.

**Rejected:** WorkManager. It is the usual answer for background HTTP, but it needs a
new dependency, its own retry/backoff semantics and a database of jobs, while the
`dataSync` FGS already survives the cases that matter here, and the resume offset
already lives on disk.

### 4. Deletion is permanent, and unloads first

GGUFs are gigabytes, so there is no trash copy and no undo: the confirmation dialog
names the file and its size instead. Before deleting, if `LlamaEngine` has that path
loaded it is unloaded — removing a file llama.cpp has mmap'd is undefined behaviour.
A cancel action in the notification deletes the `.part` file and the row.

### 5. Download sources: direct `.gguf` links in v1

The download dialog accepts a direct `https://…/file.gguf` URL, including Hugging Face
`/resolve/main/…` links (redirects are followed, so the CDN 302 works). Browsing a
repository's file list via the HF API is **not** implemented; the dialog says so
rather than failing on a repo id. 401/403 is surfaced as "needs a Hugging Face token
(not supported yet)".

## Consequences

- Two sources of truth (file + row) require the reconciliation step; skipping it shows
  ghosts after `adb rm` or a failed import.
- The download service is not unit-testable end to end (foreground services need a
  device); the resumable core (`DownloadEngine`) is unit-tested against a fake
  transport instead, and the service is verified only by compilation until hardware is
  available.
- Deleting a model cannot be undone; the alternative (copy-then-delete) would need
  double the free space on a 3.8 GB device.
- Adding HF repo browsing later only touches the dialog + a metadata client; the
  storage and transfer decisions above do not change.
