# UI SPEC (Jetpack Compose, Material 3)

Principles: dark-first with light option, dynamic color optional, large touch targets, one-handed use, no blocking spinners (stream everything), clear status for model/RAM/tokens-per-sec.

## Navigation
Bottom bar or drawer: **Chat**, **Agent**, **Models**, **Settings**. Single activity, Navigation Compose.

## Screens

### 1. Models
- List of installed models: name, quant, size, context default, "Load" button, loaded badge.
- Add: "Import GGUF" (file picker) and "Download" (Hugging Face URL or curated list with sizes).
- Download rows: progress, pause/resume, cancel.
- Model detail: parameters (context, threads, temperature, top-p, etc.), chat template override, RAM-fit estimate (green/amber/red), delete.

### 2. Chat (Ask mode)
- Top bar: conversation title, model chip (tap to switch), web-search toggle.
- Message list: user bubble, assistant markdown (code blocks with copy), citation chips `[1]` opening source sheet, streaming cursor.
- Composer: multiline field, send/stop button, attach (later).
- Footer stats (collapsible): tokens/sec, context used / max.
- Empty state: model loaded? if not, "Load a model" button.

### 3. Agent
- Layout: top = task thread (steps as cards); bottom sheet / tabs for **Files**, **Terminal**, **Preview**.
- Step card: tool icon, title (`write_file index.html`), collapsible args/result, status (running/ok/error).
- Permission dialog: shows exact command or file path, buttons Allow once / Allow for session / Deny.
- Files tab: tree of `/workspace`, tap to view/edit text, share/export as zip.
- Terminal tab: interactive shell in sandbox, output from agent commands mirrored.
- Preview tab: WebView of local server with reload, open in browser, port selector.
- Controls: Stop, step counter, workspace switcher (create/rename/delete projects).
- First-run sandbox setup screen: choose rootfs (Alpine/Debian), package bundle, progress, retry.

### 4. Settings
- Search providers + API keys (stored with Android Keystore-backed encryption), default provider.
- Agent: permission mode, max steps, output budget, sandbox rootfs management (reinstall, size, wipe).
- Appearance: theme, font size, code font.
- Privacy: "no telemetry" statement, clear chats, clear workspaces.
- About: versions, llama.cpp build info, licenses.

## Components to build early
`ModelChip`, `MessageBubble`, `MarkdownText`, `CodeBlock`, `ToolStepCard`, `PermissionDialog`, `FileTree`, `StatChip`, `DownloadRow`, `EmptyState`.

## States to handle everywhere
No model loaded, loading model, out-of-memory, generation cancelled, tool error, offline (search disabled), sandbox not installed, sandbox installing.

## Accessibility
Content descriptions, 48dp targets, support font scaling, sufficient contrast.
