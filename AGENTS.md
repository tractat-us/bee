# AGENTS.md

## What this is

**bee** is a shared, agent-drawn board: a communication medium for a person or a small team and
their coding agents. People talk; agents redraw the board as A2UI surfaces; every peer sees the
same thing, and the board outlives any one peer. See `README.md` for the plain-language picture
and `docs/superpowers/specs/` for the design.

**Status: v1 under construction.** It is built against the approved spec and plan in
`docs/superpowers/`. Epic #6 and `docs/project/plan.yaml` track which tasks have landed. Don't
scaffold code ahead of the plan. Build and test with `timeout 600 ./gradlew check`.

Before adding anything a person sees or does, read `docs/architecture/product.md`: bee acts like a physical, infinite whiteboard, simplicity first, no clutter (Iain).

## bee and kuilt

bee is an application built on [kuilt](https://github.com/tractat-us/kuilt). The split:

- **Generic pieces belong in kuilt**: anything a consumer other than bee could want. That covers
  surfaces on `JsonCrdt`, action records, exactly-once claims over `kuilt-raft`, a voter that never
  claims, and presence. bee proves a piece here first, then it moves to kuilt through a kuilt PR.
- **bee owns the application**: the bee client (kuilt replica plus in-page A2UI
  driver, wasm in the browser), the host (relay, backup replica, voter), the MCP bridge, the A2UI
  catalog ("Notions"), the sandboxed `Sketch` component, the phone frame, policy about who shares what, and deployment.
- **A kuilt need is a kuilt issue, not a local patch.** Never fork, vendor or monkey-patch kuilt
  here. File the gap in `tractat-us/kuilt` and hand it to the kuilt peer session, if one is
  running. Work around it in bee only behind a comment naming that issue.
- **Consume kuilt by coordinates**: the published dev build pinned in `gradle/libs.versions.toml`,
  in every checkout. Building against a clone at `../kuilt` is opt-in for side-by-side work,
  `-Pbee.kuilt.local=true`, never the default (Iain, 2026-12-07).
- Before hand-rolling networking, shared state, presence, reconnect, claims or storage, load the
  `kuilt-primitives` skill. kuilt probably ships it.

## Relation to kuilt#2869

kuilt#2869 (shared human-agent workspaces) is **paused** and stays separate. bee borrows its
input-history contract: a result keeps the record of what it was based on. Revisit #2869 for
reusable pieces after the spec, after the plan, and during execution.

## Conventions

- The project name is lowercase: **bee**, even at the start of a sentence or a heading (like
  kuilt). Identifiers follow their language's own casing rules.
- A bee board is a **🐝board** in prose: U+1F41D and `board`, no space. Headings and a section's
  first mention come first, not every repeat. Code, file names, flags, tool names (`bee_board`),
  quoted UI strings and dated specs, plans and spike notes keep `board`. The project stays **bee**.
- Kotlin Multiplatform + Gradle, JDK 25: in a non-interactive shell, run
  `source ~/.sdkman/bin/sdkman-init.sh && sdk use java 25.0.5.1+2-tem` first.
- Test methods: no `test` prefix; multi-assert tests use `assertAll()`.
- Changes go through PRs. Never use the word "chore" in commits or PR titles.
- `next-plan.md` and `morning-report*.md` are session scratch. They're gitignored and never
  committed.
- References to other public `tractat-us` projects are fine. Ask before citing third-party
  trackers.
