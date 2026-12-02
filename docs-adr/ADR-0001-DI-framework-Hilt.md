# ADR-0001: Dependency Injection framework — Hilt

## Status
Accepted (Phase 0)

## Context
Multiple Gradle modules (:app, :core, :inference, :agent, :tools-web, :sandbox, :data) each needing injection. TECH_STACK listed Hilt or Koin as an open decision. Hilt is the official Android DI framework with first-class ViewModel/Compose integration and compile-time graph validation; Koin is lighter but has no compile-time checks.

## Decision
Use **Hilt** for all modules from Phase 0 onward. Every module declares its `@Module`/`@EntryPoint`; `:app` owns the Hilt component. Keep DI modules per module, no global service locator.

## Consequences
- Compile-time validation catches graph errors early.
- Koin remains viable if Hilt's annotation processing overhead becomes a problem — the abstraction is behind constructor injection only, so switching is mechanical but touches every module.
- Recorded here because reversing it later would rewrite every module's wiring.
