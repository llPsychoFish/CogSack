# ADR-0002: Terminal approach — Termux-based library evaluated in Phase 6, plain Compose fallback

## Status
Accepted (Phase 0)

## Context
UI_SPEC requires an interactive terminal tab (Phase 6). TECH_STACK listed two options: Termux terminal-view/terminal-emulator library (license/fit unverified) or a custom Compose view. A terminal is not needed until Phase 6, so the decision can be deferred, but the Phase-0 scaffold must leave room for it either way.

## Decision
Defer the final choice to **Phase 6**. Build the Agent screen's terminal tab behind a `TerminalView` Compose interface in Phase 5/6 so the swap is contained. Default implementation: a **plain Compose view** rendering the sandbox's stdout (simple, no license risk). Evaluate the **Termux terminal-view/terminal-emulator** library in Phase 6; adopt it only if its license is compatible and it beats the plain view on input handling (keyboard, cursor, colors).

## Consequences
- Phase 5/6 does not block on a terminal-library choice.
- If Termux lib is rejected on license grounds, the Compose fallback is already the plan — no rework.
- Record the Phase-6 evaluation result in a follow-up ADR if the Termux path is chosen (license check mandatory per AGENT_RULES).
