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
