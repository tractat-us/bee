# Prior art for cards that flow through stops

Research for [#356](https://github.com/tractat-us/bee/issues/356) (a notion that keeps its own
cards) and [#357](https://github.com/tractat-us/bee/issues/357) (answers that improve while you
watch). Written 2026-12-06. It's for whoever designs the card notion: what already exists, what
bee can borrow, and what bee has to invent.

Each claim links its primary source. **[source]** marks what a source says; **[inference]** marks
our reading of it. Anything not checked is marked **[unverified]**.

## Summary

**Settled by prior art.**

- The commuting-versus-ordered split has a principled test. Hamsaz computes, from each intent's
  guard and the flow's invariants, which pairs of intents conflict; only those need one order
  (section A). CALM gives a cheap lint in front of it. Applied to the working split, the test
  agrees with it, with one refinement: a delete, and the seal that ends a tier, can be commuting
  tombstones that carry what they saw, not log entries.
- kuilt already ships both halves. `SpeculativeSequencer` is a Decider with rollback for ordered
  intents, and `JsonCrdt` carries the commuting ones (see [what kuilt gives](#what-kuilt-already-gives-a-card-flow)).
- A claim is WS-HumanTask's claim, held as Temporal's heartbeat lease, fenced by bee's existing
  token (section C).
- A tier's state can use the vocabulary A2A and MCP share (submitted, working, input-required,
  completed, failed, canceled), and terminal states never change again (section F).
- A streamed partial is a preview; the sealed value is the record (sections E and F).
- Auto-categorizing is a proposal a person accepts, with undo, as Parabol does it (section D).
- Views are shared per board by default, and A2UI's data binding already separates the model
  from the view (section G).

**Still open.**

- Nothing found extends one entry tier by tier; cascades replace and routers choose. bee defines
  how a later tier adds to an earlier one.
- No standard describes a per-card flow as data for a reducer over a replicated log. The first
  survey found none, and this one found none either.
- Changing a flow while cards are in it: the sources give two answers (Temporal's pinned versions,
  Jira's status map). The map fits bee better, but nothing was tried.
- Several sources were read only in part; each is marked where it's cited.

## Iain's rulings, 2026-12-06

His own words are in quotation marks; the rest summarizes what he said.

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
   named actions, guards and actors, which the JSON names as `{ type, params }`, and throws with
   the JSON path of an illegal definition **[source]** ([XState v6 serialization](https://stately.ai/docs/xstate/v6/serialization),
   [v5 to v6](https://stately.ai/docs/xstate/v6/xstate-v5-to-v6)). The `@statelyai/schema`
   package was found only on mirrors this pass **[unverified]**.
2. The Decider with bee's own Kotlin-serializable flow spec.
3. [KStateMachine](https://github.com/KStateMachine/kstatemachine): Kotlin Multiplatform,
   BSL-1.0, but its machines are a DSL, not data.

Rejected: SCXML, Amazon States Language and Serverless Workflow. All three describe
run-to-completion orchestration of one process, not many small items moved by many hands.
Replicache and Zero are precedent for intents applied optimistically on the client, then re-run
authoritatively on a server. LangGraph's per-key reducers are precedent for merging streamed
updates into one state. These two points come from the first survey and weren't re-checked
here. The first survey found nothing for claim leases, idempotency keys, role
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

## A. Which intents need coordination

The working split puts commuting intents (add a card, upvote, append streamed text, a category
vote) on `JsonCrdt` and ordered ones (claim, guarded transitions, a delete that must beat a late
answer) through a `kuilt-game` log. This section asks whether a flow spec can mark each intent
one way or the other by a rule rather than by taste.

**What a source says.**

- **CALM.** "A program has a consistent, coordination-free distributed implementation if and
  only if it is monotonic." A non-monotonic program "must be concerned that truth of a property
  could change in the face of new information" **[source]**
  ([Hellerstein and Alvaro, Keeping CALM, Theorem 1](https://arxiv.org/abs/1901.01930)).
- **Invariant confluence.** A set of transactions is I-confluent for an invariant if merging any
  two valid states reached from a common ancestor is still valid; that is "necessary and
  sufficient" for coordination-free execution that keeps the invariant **[source]**
  ([Bailis et al., Coordination Avoidance in Database Systems, Definition 6 and Theorem 1](https://www.vldb.org/pvldb/vol8/p185-bailis.pdf)).
  Its Table 2 gives verdicts per invariant and operation **[source]**, among them:

  | Invariant | Operation | Coordination-free? |
  |---|---|---|
  | Uniqueness | Choose a specific value | No |
  | Uniqueness | Choose some value | Yes |
  | Foreign key | Insert | Yes |
  | Foreign key | Delete | No |
  | Foreign key | Cascading delete | Yes |
  | Greater than | Decrement | No |
  | Greater than | Increment | Yes |

  The paper has no row for state-machine guards, and works each pair by hand **[source]**.
- **Explicit consistency (Indigo).** The developer states invariants; static analysis of each
  operation's postconditions finds sets of concurrent operations that could break one. Those
  operations take **reservations** first: multi-level locks (shared, exclusive, forbid) or escrow
  for numeric limits. Rights can be cached at a replica, so most operations still run locally
  **[source]**
  ([Balegas et al., Putting Consistency Back into Eventual Consistency, EuroSys 2015](https://www.dpss.inesc-id.pt/~rodrigo/indigo_eurosys15.pdf)).
- **IPA** goes further: its analysis proposes changes to the conflicting operations so that the
  invariant holds without coordination, which is the fallback
  ([Balegas et al., IPA](https://arxiv.org/abs/1802.08474)) **[source, abstract only]**.
- **Hamsaz** computes the answer from a sequential spec. Each method has a guard and the object
  has an invariant. Two calls S-commute if either order gives the same state; a call
  P-R-commutes with another if it stays permissible after the other runs. Two calls that don't
  both S-commute and P-concur "conflict and need synchronization"; the conflicts form a graph,
  and only conflicting calls are ordered against each other. A third relation, dependency, says
  which calls need causal delivery. The tool checks each pair with off-the-shelf SMT solvers
  **[source]**
  ([Houshmand and Lesani, Hamsaz, POPL 2019](https://mohsenlesani.github.io/companion/popl19/POPL19.pdf)).
- **CISE** checks the other direction: given which operations the author marked strong, an
  SMT-backed proof rule checks the invariants still hold
  ([Gotsman et al., POPL 2016](https://www.cs.cornell.edu/projects/tpls/papers/20160129.shtml))
  **[source, summary only]**. ECRO and later work (Hamband and others) weren't read
  **[unverified]**.

**What it means for bee [inference].**

- **Yes, there is a checkable rule, and Hamsaz is it.** A flow spec already holds what Hamsaz
  needs: intents are methods, a transition's from-state is a guard, and the invariants are "a card
  is in one state" and "a card has at most one claimant". Checking every pair of intents on a
  small bounded model (or with an SMT solver) yields the conflict graph. Intents with no conflict
  edge are CRDT deltas; conflicting ones go through the log. This is a check bee writes, not a
  library it takes; nothing found ships it for a JSON flow spec.
- **CALM is the cheap lint in front of it.** Any guard that reads "not yet", "still in state S"
  or "nobody has" is non-monotonic, so the intent is ordered. Add, upvote, append and vote read
  nothing of the kind. The lint over-approximates; Hamsaz refines it.
- **The table already settles the working split's hard cases.** Claim is uniqueness with a
  specific value: ordered. "Delete beats a late answer" is foreign-key delete: ordered as stated,
  but a *cascading* delete is coordination-free. Make delete a tombstone that hides every answer
  under it on merge, and it can leave the log. bee's removed-id marker already does this for
  surfaces ([product, Settled](../architecture/product.md#settled--dont-reopen)).
- **Indigo's exclusive reservation is the claim lease**, and its escrow is kuilt's
  `BoundedCounter`. Both are worth naming in the flow spec as kinds of ordered intent, not as one
  undifferentiated "goes through raft".
- The split survives the check: the brief's guess matches what these rules give, with one change
  (delete can become a commuting tombstone).

## B. Local-first and evolving a flow

**What a source says.**

- The Ink & Switch local-first essay says "conflicts arise only if users concurrently modify the
  same property of the same object", and that its authors "found the default merge semantics to be
  sufficient"; it doesn't discuss invariants **[source]**
  ([Local-first software](https://www.inkandswitch.com/essay/local-first/)).
- Automerge picks a deterministic winner by operation id and keeps the losers readable through a
  conflicts API; concurrent list inserts are all kept **[source]**
  ([Conflicts](https://automerge.org/docs/reference/documents/conflicts/),
  [Merge rules](https://automerge.org/docs/reference/under-the-hood/merge-rules/)). Nothing read
  says it enforces an invariant. Yjs wasn't researched **[unverified]**.
- Cambria translates a document between schema versions with bidirectional lenses, so peers on
  different versions keep editing together; its authors call it immature
  ([Cambria](https://www.inkandswitch.com/project/cambria/)) **[source, project page only]**.
  Keyhive (local-first access control) has a [lab notebook](https://www.inkandswitch.com/keyhive/notebook/);
  how it handles concurrent revocation wasn't checked **[unverified]**.
- Kleppmann's highly available tree move keeps a log of moves by timestamp. A late operation
  undoes every later one, applies, then redoes them; a move that would make a cycle is skipped
  the same way on every replica **[source]**
  ([Kleppmann et al., A highly-available move operation for replicated trees](https://martin.kleppmann.com/papers/move-op.pdf)).
- Greg Young's book on versioning event-sourced systems covers type-based versioning, weak schema,
  upcasting and negotiation ([Versioning in an Event Sourced System](https://leanpub.com/esversioning/read))
  **[source, contents only; chapters not read]**.
- Temporal derives workflow state by replaying code, so adding, removing or reordering steps
  breaks executions in flight unless the change is versioned: Worker Versioning (old executions
  stay on old workers) or patching with `Patched` / `GetVersion` **[source]**
  ([Workflow definition](https://docs.temporal.io/workflow-definition)). When a Jira project
  moves to a new workflow, a wizard asks only about issues whose status is gone, and maps each to
  a new one ([Managing workflows](https://confluence.atlassian.com/adminjiracloud/managing-your-workflows-776636587.html))
  **[source, via search; not read in full]**.

**What it means for bee [inference].**

- Local-first CRDT libraries leave invariants to the app. That's why bee has a log at all.
- The tree move is the same rollback-and-replay `SpeculativeSequencer` does, with a timestamp in
  place of a consensus order. It gives every replica the same answer without a voter, but it can't
  un-run an agent, so a claim that starts real work still needs the log.
- **Keep a card's state as data, not as replayed history.** Then changing a flow is Jira's
  problem, not Temporal's: a new flow version needs a map only for states it removes, applied to
  the cards still in them. Upcasting old intents is Young's answer for the log itself. A Cambria
  lens is the heavy version of the same map, and more than bee needs now.

## C. Workflow models: claim, lease and soundness

**What a source says.**

- **WS-HumanTask** is where "claim" comes from. Its states are Created, Ready, Reserved,
  InProgress, Suspended, Completed, Failed, Error, Exited and Obsolete. A task with one potential
  owner goes straight to Reserved; one with several goes to Ready. `claim` moves Ready to Reserved
  and makes the claimant its owner; `start` moves to InProgress; `release` goes back to Ready and
  keeps the data; `delegate`, `forward`, `suspend`, `resume` and `skip` round it out. Deadlines
  and escalations are separate from the states **[source]**
  ([OASIS WS-HumanTask 1.1](https://docs.oasis-open.org/bpel4people/ws-humantask-1.1-spec-cs-01.html)).
- **BPMN 2.0.2** defines activity states (Ready, Active, Withdrawn, Completing, Completed,
  Failing, Failed, Terminating, Terminated, Compensating, Compensated) and token semantics, but no
  claim: a user task's owner lifecycle is left to WS-HumanTask. A boundary timer with
  `cancelActivity=false` fires without stopping the activity **[source]**
  ([BPMN 2.0.2](https://www.omg.org/spec/BPMN/2.0.2/PDF)).
- **Workflow nets** define soundness: from every reachable state the end can be reached, the end
  is reached cleanly, and no transition is dead. A net is sound exactly when the net closed back
  on itself is live and bounded, and free-choice nets check in polynomial time **[source]**
  ([van der Aalst 1998](https://users.cs.northwestern.edu/~robby/courses/395-495-2017-winter/Van%20Der%20Aalst%201998%20The%20Application%20of%20Petri%20Nets%20to%20Workflow%20Management.pdf)).
- **Temporal** bounds one attempt with Start-To-Close, and a Heartbeat Timeout fails the attempt
  when heartbeats stop, so a retry can run elsewhere. A heartbeat can carry progress that the next
  attempt resumes from. A timed-out attempt isn't stopped and may overlap its retry, so activities
  must be idempotent **[source]**
  ([Detecting activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures)).
- **Jira** models statuses as steps and transitions as one-way edges; editing a live workflow
  changes it for every project using it **[source]**
  ([Work with issue workflows](https://support.atlassian.com/jira-cloud-administration/docs/work-with-issue-workflows/)).
  Its status categories, conditions, validators and post-functions weren't confirmed from a page
  read this pass **[unverified]**.
- **GitHub Projects** has built-in workflows: an added item gets a status, a closed item or merged
  PR becomes Done, and items auto-archive **[source]**
  ([Built-in automations](https://docs.github.com/en/issues/planning-and-tracking-with-projects/automating-your-project/using-the-built-in-automations)).
  Linear's fixed state types (triage, backlog, unstarted, started, completed, canceled) under
  team-named states come from search results only **[unverified]**.

**What it means for bee [inference].**

- **Borrow WS-HumanTask's verbs for the claim.** claim, start, release, complete and skip are a
  vocabulary agents and people already know, and they map onto bee's existing claim table
  ([spec §6.3](../superpowers/specs/2026-11-06-bee-design.md#63-claims-exactly-one)).
- **The lease is Temporal's, fenced by bee's token.** A claim is (owner, deadline, fencing token).
  A missed heartbeat or deadline is the host releasing it; a write that arrives after is accepted
  only with the current token. Temporal's overlap warning is why the fencing token matters: the
  agent that lost the lease may still be writing. A heartbeat's progress belongs on the card, so
  the next claimant resumes.
- **Soundness is a cheap check on a flow spec.** A per-card flow is a state machine with one
  token, so "every reachable state can reach a terminal one, and no transition is dead" is graph
  search. Run it on the spec without its guards.
- **Name each state's kind as well as its label.** Linear and Jira both key automation on a small
  fixed set of kinds under free names. bee's kinds could be A2A's (section F); a notion then
  names its states ("Asked", "Entered") over them.

## D. Facilitation tools: the representation layer

**What a source says.**

- **Parabol** runs a retro as meeting-wide phases: reflect, group, vote, discuss, then summary
  **[source]**
  ([NewMeetingPhaseTypeEnum.graphql](https://github.com/ParabolInc/parabol/blob/master/packages/server/graphql/public/typeDefs/NewMeetingPhaseTypeEnum.graphql)).
  Grouping is now a *suggestion*: `computeAISuggestedGroups.ts` asks an LLM, per column when
  `sameColumnOnly` is set, checks every card lands exactly once, and keeps nothing on failure;
  `computeSimilaritySuggestedGroups.ts` clusters by embedding similarity with no LLM; and
  `computeSuggestedGroups.ts` caches a result under a hash of the sorted reflection ids. A person
  accepts the suggestion, and a reset moves merged cards back **[source]**
  ([mutation helpers](https://github.com/ParabolInc/parabol/tree/master/packages/server/graphql/mutations/helpers)).
  This code changed days before this note (a 2026-12-04 migration drops the old autogroup
  storage), so it may move.
- **Slido** Q&A has In review, then Live once approved, or Archived when dismissed. An edited
  question goes back to review, and archived ones can be restored **[source]**
  ([Moderate and manage audience questions](https://community.slido.com/audience-q-a-42/moderate-and-manage-audience-questions-477)).
  Highlighted (pinned on top) and Answered come from older help pages **[unverified]**.
- **Miro** clusters stickies by keyword or sentiment straight into titled groups
  ([Cluster by keyword](https://community.miro.com/product-news-31/cluster-by-keyword-an-easy-intelligent-way-to-analyze-input-11735))
  **[source, via search]**. FigJam's AI sort copies the stickies into a new section
  **[unverified]**. Mentimeter, Pigeonhole Live, EasyRetro and Retrium weren't researched.

**What it means for bee [inference].**

- The Q&A tools and the retro tools share one card shape: an intake state, a live one, an
  optional focus (highlighted, being discussed), and a terminal pair (answered or discussed,
  dismissed), with restore allowed. That's one flow under two representations, which is Iain's
  ruling.
- They differ in what moves a card. A Q&A moderator moves one card; a retro facilitator moves the
  whole board on a phase. So a flow needs a **board-level phase** that guards per-card intents
  (no grouping until the group phase), as well as each card's own state.
- **Auto-categorizing is a proposal, not a move.** Parabol's design is the pattern to copy:
  compute a suggestion, check it covers every card once, cache it by the input set, let a person
  accept it, and keep an undo. FigJam's copy-to-a-new-section is the same idea. On bee, an agent's
  proposed categories are a commuting suggestion on the card, and accepting them is the ordered
  intent. Miro's apply-at-once suits a board nobody watches; bee's boards are watched.
- Embedding similarity with no LLM call is an "instant" tier for categorizing, in the spirit of
  Iain's "on the level of autocomplete".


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
- "Terminal is final" needs every replica to agree on which chunks made it in before the seal.
  MCP's "remains cancelled even if execution continues" is the delete-beats-late-answer case in
  #356. Two ways to get it: put the seal through the log, or make the seal carry what it saw (a
  basis, as action records already do, [spec §6.2](../superpowers/specs/2026-11-06-bee-design.md#62-action-records))
  so a merge drops any chunk outside it. The second is section A's cascading delete, and
  commutes.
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

## Recommendation

All of this is **[inference]**, for the design of #356 and #357 to test.

1. **Runtime contract: the Decider, run by kuilt.** A flow is `decide(state, intent) → events`
   and `evolve(state, event) → state`. Ordered intents run through `SpeculativeSequencer`, whose
   `apply` is `evolve(decide(...))` and throws to refuse. Commuting intents are `JsonCrdt` deltas
   that `evolve` merges. That is Iain's MVI: the flow is the model, the intents are the
   interactions, and his "CRDT-style delta" reading of the Decider holds for the commuting half.
2. **Flow spec: data, in an XState-v6-shaped JSON subset.** States, transitions with a named
   guard (`{ type, params }`), and per state a **kind** from A2A's list, so that "Asked" and
   "Entered" are labels over a shared kind. Each intent carries a mark: `commutes` or `ordered`,
   and for ordered ones `claim` (an exclusive reservation) or `escrow` (a bounded count).
3. **Two checks run on every flow spec**, in a test:
   - soundness: every reachable state reaches a terminal one, and no transition is dead
     (graph search; section C);
   - conflict: a Hamsaz-style pairwise check over a small bounded model that confirms every pair
     of intents marked `commutes` does commute, and fails the spec otherwise (section A).
4. **A claim is a fenced lease.** Owner, deadline and fencing token; WS-HumanTask's verbs
   (`claim`, `release`, `complete`, `skip`); a heartbeat extends it and may carry progress for the
   next claimant; the host releases it when the deadline passes.
5. **Delete is a tombstone that hides everything under it**, so it commutes, as bee's removed-id
   marker already does for surfaces.
6. **Each tier writes its own section of the card**, A2A-style: an artifact per tier, chunks
   appended as commuting deltas, and a tier state from the shared vocabulary. Done (`lastChunk`)
   or cancel seals the section; a seal that names the chunks it saw commutes, like delete, and
   the log is the fallback if that proves too subtle. A sealed section hides later chunks.
7. **Auto-categorizing is a suggestion on the card that a person accepts**, with undo. An
   embedding match is the instant tier; a model proposes the categories.
8. **The representation is an A2UI component tree bound to the flow's data model.** A Q&A list, a
   kanban and retro columns are three trees over the same cards. The board's view is shared;
   a per-person view waits until a need for it passes product invariant 1.

## What bee has to invent regardless

- The flow spec format itself, with its commuting and ordered marks and state kinds.
- The pairwise conflict check: Hamsaz is the method, but no tool takes a JSON flow spec.
- Tiers that extend one entry instead of replacing it, and the rule for which tier's text leads
  when two are on the card.
- A board-level phase that guards per-card intents, for retros.
- Migrating a flow with cards in flight: a state map for removed states, and what happens to a
  claim held on a state that's gone.
- Which kuilt pieces graduate: a Decider-shaped adapter over `SpeculativeSequencer` and the lease
  are generic, so they'd be kuilt issues, not bee code
  ([bee and kuilt](../bee-and-kuilt.md#when-bee-needs-something-kuilt-lacks)).
