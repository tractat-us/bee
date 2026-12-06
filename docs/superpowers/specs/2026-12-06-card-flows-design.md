# Card flows: work that moves across the board by itself

**Date:** 2026-12-06 · **Status:** draft for approval · **Owner:** Iain Keddie ·
**Issues:** [#356](https://github.com/tractat-us/bee/issues/356),
[#357](https://github.com/tractat-us/bee/issues/357) · **Research:**
[prior art for cards that flow through stops](../../research/2026-12-06-card-flows-prior-art.md)

Decisions are marked **(Iain)** when they came from Iain in the design conversation of
2026-12-06, and **(design call)** when the writer made them. Push back on any design call.

## 1. The idea

You type a card onto the board and walk away. Nobody files it, moves it or tracks it: the card
knows where it is in its flow, and the people and agents around the board only say what happened
("I'll take this", "here's a quick answer", "it's a duplicate of #312"). The board redraws itself
from that, live, in whichever view you're looking at.

The case that started this was a live Q&A at a talk. It worked, and the audience liked it, but
the agents had to move and track the cards themselves, which every board rebuilt and every bug
broke (#356). The case Iain wants most is his **development workflow**: potential issues
typed on the board, refined by agents, filed on GitHub, dispatched to agent peers, and the whole
of his work watched live as an overview, a Gantt chart or a dependency network, switching
between them while the agents work **(Iain)**.

Q&A, retros and brainstorms are the same thing with different stops. So bee builds one
foundation, a **card flow**, and each use is a flow drawn on top of it.

## 2. Goals, non-goals, anti-goals

**Goals**

1. **A solid foundation before anything is built on it (Iain).** In his words: "I don't want to
   build on top of foundations that are not well laid out and have to fix a ton of stuff later."
   The flow's rules are written down and **model-checked** before the format freezes **(Iain)**:
   "a good experiment".
2. **The first thing Iain sees: all his GitHub work, live, in switchable views (Iain).** Overview,
   Gantt and dependency network over one model, updating while agents work. GitHub data only:
   "the github stuff is enough" **(Iain)**.
3. Then, on the same foundation: potential issues typed and refined on the board, tiers of
   answers streaming onto one card (#357), and moving work between peers by dragging.

**Non-goals for the first slice**

- Typing and refining potential issues, tiers, and moving work between peers. They come later,
  on the same model; the foundation must not need reworking for them.
- Live agent sessions that haven't opened a PR. A worker claims by Draft PR, so GitHub already
  shows who has what **(design call)**.
- Q&A and retro flows. They prove the foundation is generic and come after the dev flow.

**Anti-goals**

- **Agents moving and tracking cards.** The reason this exists. An agent states an intent; the
  flow decides what it does to the board.
- **Clutter.** [Product invariant 1](../../architecture/product.md#invariants) binds every view:
  a view switch is drawn on the board when asked for, not a permanent toolbar.
- **A foundation shaped by its first consumer.** The views exercise it, but nothing in the flow
  runtime may know about GitHub, Gantt charts or bee's surfaces.

## 3. The model: MVI

**"The flow is the model, and the Intents are the various agent interactions" (Iain).** Iain's
style is Redux and React. The parts:

| Part | What it is |
|---|---|
| **Model** | The flow's state: every card, the stop it's at, what each handler wrote on it, and the board-level phase. Shared by every peer. |
| **Intent** | Everything that happens: a person adds a card, the host routes it, an agent claims it, a model appends an answer, GitHub reports a PR merged. People, agents and GitHub only ever send intents. |
| **Reducer** | The flow's rules, owned by the flow, never by a client. It decides what an intent does, and refuses one that breaks a rule ("answer only if you hold the claim"). |
| **View** | How the model is drawn. Separate, swappable, and many per model. |

**The representation layer is separate from the flow (Iain):** "different users will have very
different taste in how to display things." Workflow and ticketing systems (Jira, kanban, Slido,
retro tools) are "what would be modelled on top" **(Iain)**, not the foundation.

## 4. The foundation

This section is what gets model-checked. The research's
[recommendation](../../research/2026-12-06-card-flows-prior-art.md#recommendation) is the
starting point; each item below says whether it's a ruling or a design call.

### 4.1 Runtime: a Decider over kuilt

A flow is a **Decider**: `decide(state, intent) → events` holds the guards, and
`evolve(state, event) → state` is the pure fold every peer runs. Iain read the Decider as "a
CRDT-style delta, that might align well with kuilt" **(Iain)**. That holds for half the intents,
and the split is the core of the design **(design call)**:

- **Intents that commute** (add a card, upvote, append a chunk of answer, a category vote) give
  the same model in any order. They are deltas on kuilt's `JsonCrdt`, with no agreement needed.
- **Intents that need one order** (a claim, a guarded transition) go through kuilt-game's
  `SpeculativeSequencer`: applied at once on the sender's page, committed through raft, rolled
  back and replayed if the order differs. Its `apply` is `evolve(decide(…))`, and throwing
  refuses.

A delete, and a tier sealing its answer, commute if they are **tombstones that name what they
saw**, as bee's removed-surface marker already does **(design call, from the research)**. The
ordered log is the fallback if that proves too subtle.

### 4.2 The flow spec is data

A flow is a JSON document, small enough for an agent to write **(design call)**:

- **Stops** (states), each with a label ("Asked", "Entered", "Filed") over a shared **kind**
  from A2A's task vocabulary (submitted, working, input-required, completed, failed, canceled),
  so views and tools understand any flow's stops.
- **Transitions**, each fired by an intent, with a named guard `{type, params}`. Guards and
  actions resolve to functions the runtime owns, as in XState v6's JSON.
- **A mark on every intent:** `commutes`, or `ordered` as `claim` (exclusive) or `escrow` (a
  bounded count, such as #357's cap on deep agents, on kuilt's `BoundedCounter`).
- **Board-level phases** that guard per-card intents: a retro moves the whole board through
  write → group → vote; Q&A has one phase.
- **A version.** A card's state is data, not replayed history, so a new version maps the stops
  it removed (the Jira approach) **(design call)**.

Whether to adopt XState v6's JSON shape or define bee's own is open (§8).

### 4.3 What the reducer enforces

The reducer is an enforced boundary, not a convention peers follow **(design call)**, because
the anti-goal is agents moving cards. A card's stop and its guarded fields exist only as state
folded from the ordered log, and one writer, the host, mirrors them onto the board, as bee's claims
mirror works today. A commuting delta that a guard covers (a chunk of answer from a peer that
doesn't hold the claim) is kept but ignored on read, checked against the fencing token. So the
model is a function of both the ordered fold and the `JsonCrdt`, and the model check (§2) checks
that function.

**Commands and observed facts are separate kinds of intent (design call).** A command ("I claim
this", "I answer this") can be refused. An observed fact from outside ("GitHub says the PR
merged", "the issue was reopened") is always applied, because the outside world is the source of
truth for it; the flow maps it to a stop and records that it skipped stops if it did. The
soundness check covers commands; facts get a check that every fact maps to a stop from any stop.

### 4.4 Checks on every flow spec

Run in a test, on every flow bee ships and every flow an agent writes **(design call)**:

- **Soundness:** every reachable stop reaches a terminal one; no transition is dead.
- **Conflicts:** a pairwise check, after Hamsaz, that every pair of intents marked `commutes`
  commutes against the guards. A wrong mark fails the spec.

### 4.5 Claims are leases

A claim holds an owner, a deadline and a fencing token. Verbs from WS-HumanTask: claim, release,
complete, skip, delegate. A heartbeat extends it and may carry progress for the next claimant.
What happens at the deadline is open (§8, question 1): bee's v1 claims rule that a gone peer's
claims stay "still held, flagged, and never auto-reassigned" and that "the host proposes nothing
but `Depart`" ([v1 §6.4](2026-11-06-bee-design.md)) **(Iain)**. A lapsed lease could follow
that rule, flagged and waiting for a person, or be released by the host as an intent, since the
fold can't read a clock. bee's fencing token keeps a late write from an old owner out either way.

### 4.6 Tiers write sections of one card

For #357: each tier writes its own section of the card, as an A2A-style artifact. Chunks append
as commuting deltas; done or cancel seals the section. **"Partial is a preview; the sealed value
is the record" (design call, from the research).** The tiers **(Iain)**:

1. **Instant, no round trip:** "super simple, on the level of autocomplete." Local models are
   "in general not much of an improvement" **(Iain)**.
2. **A fast model**, once a round trip is paid: "as soon as you need a round-trip you are into
   latencies where longer models make sense" **(Iain)**.
3. **A frontier model with tool access** at the top **(Iain)**.

Streamed text is held as a sequence CRDT (kuilt's Fugue or RGA), since A2UI has no "append to
this string" **(design call)**. bee's claims run through kuilt-cluster's `ClusterClient`, which
doesn't expose the `RaftNode` that kuilt-game's `TurnSequencer` needs, and bee doesn't depend on
kuilt-game yet; how flow claims meet v1 claims (§8, question 1) decides which kuilt issue that
becomes.

### 4.7 Where it lives

A generic piece is proven in bee first, then moves to kuilt
([AGENTS.md](https://github.com/tractat-us/bee/blob/main/AGENTS.md#bee-and-kuilt)). The flow
runtime is generic, so it's designed to kuilt's standard from day one: no bee types in its API
**(design call)**. The Decider adapter over `SpeculativeSequencer` and the lease become kuilt
issues when proven.

## 5. The first slice: all GitHub work, live, in switchable views

The first consumer of the foundation, and the first thing Iain sees.

- **Source:** GitHub for the tractat-us repos: milestones, epics, sub-issues and their
  dependencies, PRs, CI and the merge queue. A watcher turns GitHub events into intents.
- **The flow:** the dev workflow's later stops: filed → ready → claimed (a Draft PR) → in review
  → in queue → merged, or closed. CI is a tier streaming onto the PR's card.
- **Views over one model:** an overview of all work, a Gantt chart, a dependency network.
  Switching never pauses or redraws from scratch.
- **Read-only:** the slice ingests and draws. Nothing on the board writes back to GitHub yet.
- **A card is an issue (design call).** Its PRs are sections on it, like tiers: each PR shows
  its own stop, CI and queue progress. A PR with no issue gets a card of its own. Auto-close is
  off across tractat-us, so a merged PR doesn't finish its issue; the issue's card finishes when
  the issue closes.
- **Each card keeps when it reached each stop (design call),** so the Gantt chart can draw bars
  from claimed to merged, against milestone windows from their due dates.
- **Open work, plus what finished in the last two weeks (design call).** Older finished cards
  leave the model with a tombstone, as closed surfaces do under #274, so the snapshot stays small.

It exercises ingest, stops, projection and live update, but not claims or tiers. Those are
model-checked with the foundation regardless, so the later slices don't rework it.

## 6. Later, on the same foundation

**Potential issues, refined before filing (Iain).** "On the board", with GitHub pulled in as
well **(Iain)**. A typed card is a *potential* issue that agents refine in stops **(Iain)**:

1. Entered: the instant tier completes it as it's typed.
2. Duplicate check: a fast model compares it with open and closed issues.
3. Reproducer: for a bug, a failing test before anything is filed.
4. Filed: it becomes a GitHub issue now, and only now.
5. Dispatched: a backend agent claims it; GitHub's events stream in from here.

**Moving work between peers (Iain).** "Being able to move work between peers via the UI." A drag
from one peer to another is a delegate intent: the old lease ends, the new peer claims.
"The metadata is important, so that if the peers are on the same machine they can pick up
cleanly, but some of the moves will be to a machine where the other stuff isn't accessible, like
a build farm" **(Iain)**. So **(design call)**:

- A handoff carries the worktree, branch, PR and the agent's notes. A peer on the same machine
  resumes in place.
- Releasing a card first pushes its work and writes a handoff note (state, open threads, next
  action), so a peer anywhere can resume. Same-machine pickup is the fast path.
- Each peer advertises what it can do; a drop on a peer that can't take the card is refused
  visibly. kuilt-warp's location eligibility and kuilt-heddle's fair share are prior art.

**Q&A, retros, brainstorms (#356).** A card appears the moment it's added, with a state saying
nothing has happened yet: "Asked", "Entered" **(Iain)**. The first tier is the host, which might
move it on by itself, "like categorize it as stop/continue/improve for a retro, or dispatch to
some agent for a question" **(Iain)**. Auto-categorizing is a suggestion a person accepts, as
Parabol does **(design call)**.

## 7. Constraints

- **Product invariant 1:** no clutter. Each view, control and setup step names its need.
- **kuilt split:** generic pieces are proven here and move to kuilt; a kuilt gap is a kuilt
  issue, never a local patch.
- **A2UI** draws the views. It streams by message (`updateDataModel` per path), which covers many
  writers updating one card; it has no string append, handled under it (§4.6).
- Changes go through PRs; Kotlin Multiplatform, JDK 25; `timeout 600 ./gradlew check`.

## 8. Open, and left to the builder

**For Iain:**

1. **How flow claims relate to bee's v1 claims.** v1 claims have their own fencing, `Depart`,
   orphans and orphan decisions, and Iain ruled that a gone peer's claims are never
   auto-reassigned and that the host proposes only `Depart`. A flow claim could share that one
   claims log, run on a second Raft group, or replace v1 claims. And a lapsed lease could be
   flagged and wait for a person, as v1 does, or be released by the host, which would supersede
   that ruling for flows.
2. **Which board shows the GitHub work, and who can see it.** "All GitHub work" includes private
   repos. On a hosted board an invite link admits anyone for a day (product invariant 3), and
   each hosted deploy needs Iain's OK. A local board on the laptop avoids both; a hosted one
   needs an access rule for private cards.

3. **Who picks the view.** "Different users will have very different taste" and "switch to a
   Gantt chart or a dependency network" read as *each viewer chooses their own view of one
   shared model*. The research found tools share a view per board with personal overlays.
   Unconfirmed which Iain means.
4. **The flow spec's shape:** XState v6's JSON subset (Stately's editor and visualizer, but an
   alpha format with no Kotlin runtime, so bee writes the interpreter either way) or bee's own
   Kotlin-serializable spec.
5. **The model checker:** TLA+ (interleavings of claims, leases and tombstones) or Alloy (small
   structural models of a flow spec), or both. The `formal-models` skill decides with him.

**Left to the builder:** the GitHub watcher's mechanics (webhooks, polling, the GraphQL shape);
how views are drawn in A2UI and which Notions they need (#239's Graph Notion is a candidate for
the dependency network); the kuilt API's names; the order of the foundation's slices.
