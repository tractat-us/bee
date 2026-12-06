# Prior art for cards that flow through stops

Research for [#356](https://github.com/tractat-us/bee/issues/356) (a notion that keeps its own
cards) and [#357](https://github.com/tractat-us/bee/issues/357) (answers that improve while you
watch). Written 2026-12-06. It's for whoever designs the card notion: what already exists, what
bee can borrow, and what bee has to invent.

Each claim links its primary source. **[source]** marks what a source says; **[inference]** marks
our reading of it. Anything not checked is marked **[unverified]**.

## Summary

_(in progress)_

## Iain's rulings, 2026-12-06

Quoted as he gave them.

- A notion keeps its own cards. A card appears when someone adds it, in a state saying nothing has
  happened yet ("Asked", "Entered"). Agents must not move and track cards themselves. Q&A,
  brainstorms and retros use the same thing; auto-categorizing cards (for example
  Stop/Continue/Improve) is a nice trick.
- "An underlying abstract flow to represent the differences." It is MVI: "the flow is the model,
  and the Intents are the various agent interactions." His style is Redux/React.
- "The representation layer has to be different, as different users will have very different
  taste in how to display things." Workflow and ticketing systems (Jira, kanban, Slido, retro
  tools) are "what would be modelled on top", the representation layer.
- The first tier is the host, and it is "super simple, on the level of autocomplete". Local models
  are "in general not much of an improvement": "as soon as you need a round-trip you are into
  latencies where longer models make sense." The tiers run instant autocomplete, then a fast
  model, then a frontier model with tool access, each streaming updates onto the same card.
- The Decider "sounds like a CRDT-style delta, that might align well with kuilt."

## The first survey, in brief

A first pass earlier the same day found **no standard that describes per-item transitions as data
for a reducer over a replicated log**. Its ranking:

1. The **Decider** pattern ([Chassaing, "Functional Event Sourcing
   Decider"](https://thinkbeforecoding.com/post/2021/12/17/functional-event-sourcing-decider):
   `decide`, `evolve`, `initialState`, `isTerminal`) as the runtime contract, with a subset of
   **XState v6's JSON** as the flow spec. XState v6, still in beta, round-trips a machine through
   plain JSON with `machineToJSON` and `machineFromJSON`; the second takes the implementations of
   named actions, guards and actors, which the JSON names as `{ type, params }`, and throws with the JSON path of an illegal definition
   **[source]** ([XState v6 serialization](https://stately.ai/docs/xstate/v6/serialization),
   [v5 to v6](https://stately.ai/docs/xstate/v6/xstate-v5-to-v6)). The `@statelyai/schema`
   package was found only on mirrors this pass **[unverified]**.
2. The Decider with bee's own Kotlin-serializable flow spec.
3. [KStateMachine](https://github.com/KStateMachine/kstatemachine): Kotlin Multiplatform,
   BSL-1.0, but its machines are a DSL, not data.

Rejected: SCXML, Amazon States Language and Serverless Workflow. All three describe
run-to-completion orchestration of one process, not many small items moved by many hands.
Replicache and Zero are precedent for intents applied optimistically on the client, then re-run
authoritatively on a server. LangGraph's per-key reducers are precedent for merging streamed
updates into one state. The first survey found nothing for claim leases, idempotency keys, role
guards, or changing a flow while items are in flight.

## What kuilt already gives a card flow

Checked against kuilt `main` on 2026-12-06.

- **Ordered intents with optimistic UI.** `kuilt-game`'s `TurnSequencer` turns a typed action into
  a Raft log entry: `propose` suspends until a quorum commits it, `propose(A, requestId)` gives
  exactly-once across a crash, and every replica sees the same `events` in order **[source]**
  ([module doc](https://github.com/tractat-us/kuilt/blob/main/kuilt-game/module.md#driving-the-game--turnsequencer)).
  `SpeculativeSequencer` applies local actions at once, then rolls back and replays when the
  committed order differs. Its `SpeculativeGame` contract is `apply(state, action)`, pure and
  deterministic, and "refusing a move: throw from `apply`"; a move legal when proposed but beaten
  by another lands as a no-op on every replica alike **[source]**
  ([module doc](https://github.com/tractat-us/kuilt/blob/main/kuilt-game/module.md#optimistic-ui--speculativesequencer-and-speculativegame)).
  **[inference]** That is a Decider with `decide` and `evolve` folded into one `apply` that throws.
  It fits the ordered half of the split as it stands.
- **Commuting intents.** `JsonCrdt` is a shared JSON document whose `set` and `remove` put one
  key on the wire; a nested change is sent as its rebuilt subtree under one top key **[source]**
  ([replication cookbook](https://github.com/tractat-us/kuilt/blob/main/docs/agent-cookbook/replication.md),
  [kuilt#2469](https://github.com/tractat-us/kuilt/issues/2469)). `CausalMap` keeps a concurrent
  write that lands under a key another peer removed and recreated **[source]** (same page). bee's
  action records are already an `Rga` of dot-carrying entries
  ([spec §6.2](../superpowers/specs/2026-11-06-bee-design.md#62-action-records)).
- **Escrow.** `BoundedCounter.trySpend` spends a local quota without coordination, and peers move
  quota between them before it runs out **[source]**
  ([bounded-counter rebalancing](https://github.com/tractat-us/kuilt/blob/main/docs/crdt/bounded-counter-rebalancing.md)).
  **[inference]** That is the escrow technique from section A, and a candidate for "at most N deep
  agents at once" in #357.
- **Claims.** bee already commits claims through `kuilt-raft` with the host as the only voter, and
  a held claim carries a fencing token, the `(term, index)` that granted it
  ([spec §6.3](../superpowers/specs/2026-11-06-bee-design.md#63-claims-exactly-one)).

<!-- SECTIONS A-D -->

## E. Tiers refining one card

**What a source says.**

- **Cascades replace.** FrugalGPT asks a list of models in turn. A scoring function
  `g(q, a)` rates each answer's reliability from 0 to 1; "it returns the generation if the score
  is higher than a threshold τ, and queries the next service otherwise" **[source]**
  ([Chen, Zaharia and Zou, FrugalGPT, §3](https://arxiv.org/abs/2305.05176)). The scorer is a
  small trained model (DistilBERT) **[source]**, same paper.
- **Routers choose once.** RouteLLM trains a router on human preference data to pick a strong or
  a weak model per query, before either runs **[source]**
  ([Ong et al., RouteLLM](https://arxiv.org/abs/2406.18665)).
- **Streaming finalizes one value.** Claude's Messages API streams each content block as a start,
  any number of deltas and a stop. Tool input arrives as `input_json_delta` fragments of a JSON
  string, and the docs say to parse it once `content_block_stop` arrives **[source]**
  ([Streaming messages](https://platform.claude.com/docs/en/build-with-claude/streaming)).
  The Vercel AI SDK's `partialOutputStream` yields deep-partial objects that "cannot be validated
  against your provided schema"; only the complete output is validated, and `Output.array()`'s
  `elementStream` emits only complete, validated elements **[source]**
  ([Generating structured data](https://ai-sdk.dev/docs/ai-sdk-core/generating-structured-data)).
  `streamObject` is deprecated in AI SDK 6 in favour of `streamText` with an `output`
  ([migration guide](https://ai-sdk.dev/docs/migration-guides/migration-guide-6-0))
  **[source, via search; the page itself wasn't read]**. OpenAI's streaming of structured output
  wasn't read **[unverified]**.

**What it means for bee [inference].**

- None of these extends an entry. A cascade discards a weak answer and a router never makes one;
  a stream builds one value, then seals it. #357 asks for something none of them do: each tier
  keeps its own section on the card, and a later tier adds to it.
- The streaming APIs agree on one useful rule: **a partial is a preview, the sealed value is the
  record.** That maps onto the split. Streamed text is a commuting append (a CRDT text or `Rga`
  under the tier's own key), and "tier done" or "tier stopped" is one ordered transition that
  seals it.
- FrugalGPT's threshold is the shape of the escalation choice ("is the fast answer good
  enough?"), but bee's ruling escalates by default and lets a person stop it, so the scorer is
  optional, not the core.
- The elementStream rule suits an auto-categorizer: show a category only when a whole one has
  arrived.

## F. Agent protocols: task lifecycles and state deltas

**What a source says.**

- **A2A** names nine task states: `SUBMITTED`, `WORKING`, `INPUT_REQUIRED`, `AUTH_REQUIRED`,
  `COMPLETED`, `FAILED`, `CANCELED`, `REJECTED` and `UNSPECIFIED`. The terminal ones are
  completed, failed, canceled and rejected; input-required and auth-required are interrupted
  states **[source]** ([A2A specification §4.1.3](https://a2a-protocol.org/latest/specification/)).
  A `TaskArtifactUpdateEvent` carries an `artifact`, `append` ("the content of this artifact
  should be appended to a previously sent artifact with the same ID") and `lastChunk` ("the final
  chunk of the artifact") **[source]** (same spec, §4.2.2). Older drafts spelled the states in
  lowercase (`input-required`) **[inference]**.
- **MCP tasks**, experimental since the 2025-11-25 revision, have five statuses: `working`,
  `input_required`, `completed`, `failed` and `cancelled`. A task starts in `working`, terminal
  states must not change, and a cancelled task "MUST remain in cancelled" even if work goes on. A
  task carries a `ttl` and `pollInterval`; after the TTL a receiver may delete it. Polling with
  `tasks/get` is the baseline, and the status notification is optional **[source]**
  ([MCP tasks](https://modelcontextprotocol.io/specification/2025-11-25/basic/utilities/tasks)).
- **AG-UI** streams a run as `RUN_STARTED` then `RUN_FINISHED` (outcome `success`, or `interrupt`
  for human input) or `RUN_ERROR`. Text streams as `TEXT_MESSAGE_START`, `_CONTENT` deltas and
  `_END`. Shared state is a `STATE_SNAPSHOT` the client replaces its model with, then
  `STATE_DELTA` events of RFC 6902 JSON Patch operations; a client that falls out of step asks
  for a fresh snapshot **[source]** ([AG-UI events](https://docs.ag-ui.com/concepts/events)).

**What it means for bee [inference].**

- The three agree on a core: one working state, one "waiting on a person" state, and terminal
  completed, failed and cancelled that never change again. #357's per-tier badge (queued,
  writing, done, stopped) is that vocabulary: submitted, working, completed, and canceled or
  failed. bee can borrow A2A's names for a tier's state and get a vocabulary agents already know.
- A2A's artifact with `append` and `lastChunk` is the closest thing found to "tiers write into
  one card": the card is the task, each tier is an artifact by its own id, chunks append, and
  `lastChunk` seals it. It is the same preview-then-seal rule as section E.
- "Terminal is final" is an ordered rule. A late chunk after `cancelled` must lose on every
  replica, so cancel goes through the log and a sealed tier ignores later appends. MCP's "remains
  cancelled even if execution continues" is exactly the delete-beats-late-answer case in #356.
- AG-UI's snapshot-plus-JSON-Patch is how bee already ships a surface (A2UI data model updates);
  it adds nothing new for bee but confirms the shape.
- MCP's `ttl` is the nearest thing to a lease in these protocols, and it is about results, not
  claims. None of the three has a claim.

## G. Views as projections of one model

**What a source says.**

- **Notion.** Each view of a database keeps its own layout, filter and sort. In a shared
  database a filter or sort change applies to everyone only after "Save for everyone"; otherwise
  it stays yours **[source]**
  ([Views, filters and sorts](https://www.notion.com/help/views-filters-and-sorts)).
- **Airtable.** Collaborative views are the default and every collaborator sees them; personal
  views are editable only by their creator; locked views only by their creator and owners
  ([collaborative views](https://support.airtable.com/docs/collaborative-views),
  [locked views](https://support.airtable.com/docs/locked-views)) **[source, via search
  snippets; pages not read in full]**.
- **Linear.** Any filtered list or board can be saved as a custom view, at workspace level or
  scoped to a team or project **[source]** ([Custom views](https://linear.app/docs/custom-views)).
  Personal views weren't confirmed **[unverified]**.
- **A2UI v0.9.1** sends `createSurface`, `updateComponents`, `updateDataModel` and
  `deleteSurface`. A component property binds to a literal, a `path` into the data model, or a
  function call; absolute paths are JSON Pointers from the root, and a template over a collection
  resolves relative paths per item. Data may be missing while it streams, and renderers must
  tolerate that **[source]**
  ([A2UI v0.9.1](https://a2ui.org/specification/v0.9.1-a2ui/)).

**What it means for bee [inference].**

- In every tool surveyed a view is a saved tuple over one dataset: layout, filter, sort, group-by
  and visible fields, plus who can see it. Views are shared per board by default, with a personal
  overlay (Notion's unsaved filter, Airtable's personal view).
- A2UI already separates the two layers Iain asked for. The flow's state is the data model; a
  view is a component tree bound to its paths. A Q&A list, a kanban and retro columns are three
  trees over the same `/cards`. A per-person view is then a tree the page renders locally while
  only the data model replicates. A2UI itself says nothing about per-user views.
- bee's board is shared by design, so the default view should be the board's, and a per-person
  view is a later question that product invariant 1 would have to justify
  ([product](../architecture/product.md#invariants)).
