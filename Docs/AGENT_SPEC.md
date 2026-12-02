# AGENT SPEC

## Modes
### Ask mode
- Chat with the loaded model.
- Optional web toggle (default on when a provider is configured). Flow: model decides or user forces a search -> search -> fetch top pages if needed -> answer with numbered citations.
- Simple approach for small models: heuristic or one constrained "need search? + query" step, then inject results. No multi-step tool use.

### Agent mode
- Workspace-bound conversation (project folder in sandbox `/workspace`).
- Full loop with tools below. Shows each step as a card (thought summary, tool call, result).
- User can stop at any time; step limit and token budget enforced.

## Tools (v1)
| Tool | Args | Notes |
|---|---|---|
| `bash` | `command`, `cwd?`, `timeout_s?` | Runs in sandbox, output truncated (head+tail) |
| `read_file` | `path`, `start?`, `end?` | Line ranges to save context |
| `write_file` | `path`, `content` | Creates dirs; overwrite needs confirmation setting |
| `edit_file` | `path`, `old`, `new` | Exact-match replace; fail if not unique |
| `list_dir` | `path` | Depth-limited |
| `web_search` | `query`, `n?` | Uses configured provider |
| `fetch_url` | `url` | Cleaned markdown, truncated |
| `final` | `message` | Ends the loop with the answer |

## Tool-call format (small-model friendly)
One JSON object per turn, enforced with GBNF/JSON-schema grammar:
```json
{"thought": "short reasoning", "tool": "write_file", "args": {"path": "index.html", "content": "..."}}
```
- `tool` is an enum of registered tools; `args` schema is per tool.
- Keep `thought` short (cap length in grammar).
- On parse/tool error: return the error as the tool result and let the model retry (max 3 consecutive errors, then stop and report).
- Large file writes: allow `write_file` in chunks (`append: true`) so small context windows can build big files.

## Loop rules
- Max steps default 25; max wall time; stop on repeated identical calls (loop detection).
- Context management: keep system prompt + task + last N steps in full; summarize or drop older tool outputs; always keep file tree summary.
- Truncate tool outputs to a budget (default ~2k tokens) with a note showing how to read more.
- Every step persisted to Room so runs survive app restarts.

## System prompt principles
- Short and concrete. List tools with one-line descriptions and 1 example each.
- Tell the model it works in `/workspace`, which tools exist, and to finish with `final`.
- Tune per model size: smaller models get fewer tools and stricter instructions.
- Prompts live in `agent/prompts/` as versioned files, not inline strings.

## Permissions
- Modes: **Ask each time** (default), **Auto for read-only**, **Auto-approve in workspace**.
- Always confirm: commands matching a danger list (`rm -rf`, writing outside `/workspace`, network installs if user disabled), and first use of web tools per session.
- Sandbox is the security boundary; never expose app private data to it except the workspace mount.

## Later (not v1)
Skills (folder with `SKILL.md` loaded on demand), MCP-style external tools, cloud model providers, document generation helpers (PDF/DOCX/PPTX via Python libs inside the sandbox).
