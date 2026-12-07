# Two people, one 🐝board: personas, and agents that take instructions only from their own person

**Date:** 2026-12-06 · **Status:** draft for approval · **Owner:** Iain Keddie ·
**Issues:** [#302](https://github.com/tractat-us/bee/issues/302) (adopt kuilt personas),
[#164](https://github.com/tractat-us/bee/issues/164) and draft
[#173](https://github.com/tractat-us/bee/pull/173) (make host, evict),
[#287](https://github.com/tractat-us/bee/issues/287) (a page mints its Claude's token) ·
**kuilt:** personas phase 1, [tractat-us/kuilt#3916](https://github.com/tractat-us/kuilt/issues/3916)

Decisions are marked **(Iain)** when they came from Iain on 2026-12-06, and **(design call)** when
the writer made them. Push back on any design call.

## 1. The idea

Iain and a coworker open one 🐝board, each with their own agents attached. Either of them can
draw, type and press anything on it, as on a physical whiteboard. What neither of them can do,
even by accident, is give an instruction to the other person's agents. A press on the coworker's
agent's card, a line typed into a Chat that the coworker's Claude is watching, or a card Iain's
agent writes for the coworker's agent to read: none of these becomes work for an agent that isn't
Iain's.

Today nothing stops that. Every agent acts on whatever lands on its surfaces, and the check-in
prompt goes further: a coding agent working in a real repo "asks on the card what to work on …
then does it", taking a task from anyone attached (§4, path 7).

## 2. Goals, non-goals, threat model

**Goals**

- **Each agent belongs to one person, and acts only on its person's input (Iain: "we can't
  accidentally break each others environments by sending instructions to the other persons
  agents").** Everyone else's input reaches it as information, labelled with who it came from.
- **People are personas, not typed names.** Two people who both type "Iain" stay two people. A
  person's agents, roles and evictions all key on the persona.
- **One person can be taken off the board** without restarting the host and cutting everyone
  off (#164, the next step after this one).

**The threat is an accident, not an attack (Iain).** Both people are trusted, and so are their
agents. The design stops a well-behaved client from routing an instruction to the wrong agent.
It doesn't stop a hostile writer from forging an author: any board writer can still stamp any
actor on a record (§4). That waits for kuilt's relay attestation
([tractat-us/kuilt#3149](https://github.com/tractat-us/kuilt/issues/3149)), which personas now
make buildable: the hub knows each link's persona since kuilt#3953.

**Data security is out of scope (Iain).** It comes from choosing a well-partitioned machine: a
work laptop or an unprivileged VM. bee doesn't try to keep one person's board content from the
other.

**Where it runs (Iain):** Iain's laptop, or a machine at work. Probably a LAN. No board-owner
passkey for this test: a LAN IP can't hold one, and a board hosted at work would want the
company's SSO instead (kuilt phase 4).

## 3. Who is who

**A person is a persona (design call).** Each page acts as its person's persona through kuilt's
`ActAs` (kuilt#3939). The actor on every record a page writes names that persona, with its display
name beside it, instead of `human:<?name=>`. A page from the host's own machine is the board's
owner, as today.

**An agent's person is the persona that brought it (design call).** That's the page whose
"Bring your Claude" line the person copied:

- **An HTTP Claude:** the page mints a Claude token by proving its own persona (#287), and the
  host records which persona minted it. The HTTP bridge stamps that persona as its session's
  person.
- **A stdio Claude:** the same line carries a token for the stdio bridge, which proves it to the
  host when it dials. A stdio bridge started without one has no person; see §5.

**Every agent shows its person.** Presence carries the persona, so the strip reads "Iain's
Claude", and so does every record the agent writes.

**The host records the link until kuilt signs it (Iain, 2026-12-06: don't wait for phase 3).**
The token above is the link: the host records which persona minted it, and a bridge carrying it
acts for that person. A bridge itself still acts as its device (`ActAs.Device`); its token names
its person. kuilt's personas **phase 3**
([tractat-us/kuilt#4195](https://github.com/tractat-us/kuilt/issues/4195), §7) gives agents
personas of their own, and the person signs a delegation naming the agent's persona. When it
lands, the same token carries that delegation, so the link is signed rather than recorded, and
nothing changes for the person. A recorded link is enough for accidents only (§8 ruling 5).

A stdio Claude gains a step, since it must carry its person's token. That's accepted: stdio
Claudes are clunkier anyway (Iain).

**The board needs a secure context for a lasting persona.** A page holds its persona's key in
WebCrypto, which a LAN page over plain HTTP doesn't have. kuilt then gives it an ephemeral
persona (kuilt Decided 18), so every reload makes a new stranger and strands that person's
agents. This is the one hard dependency on the LAN, and §8 ruling 1 meets it with #163.

## 4. Every way input reaches an agent today

A survey of `main` at `bf5653188` found these paths. Each record's actor, each surface's
`openedBy` and each claim's `by` is declared by its writer, and nothing checks it.

| # | Path | Closed by |
|---|---|---|
| 1 | A wait or list with no surface, over the agent's own surfaces (`BoardActionSource.kt:236`) | §5 rule 1 |
| 2 | A wait on any surface, whoever opened it (spec §5.2: "any session may wait on any surface") | §5 rule 1 |
| 3 | Chat: a person's Send, or another agent's post, heard by every session waiting on it | §5 rule 1 |
| 4 | Ask, which never locks | §5 rule 1 |
| 5 | Buttons, repeatable or not. The lock is per page and only for display | §5 rule 1 |
| 6 | A Sketch's `data-choice`, whose text the Sketch's author wrote | §5 rule 1 |
| 7 | The check-in card's `decide` and `answer`; the prompt says to do what the card says | §5 rule 1, rule 3 |
| 8 | The whiteboard prompt: "act on each record", and with no topic, ask the board what to do | §5 rule 1, rule 3 |
| 9 | An orphan `Reassign`, whose `to` can name any session | §5 rule 2 |
| 10 | The companion, whose events file drops the actor | §5 rule 1 |
| 11 | An HTTP bridge's name, which any key holder chooses | §3 |
| 12 | A kept HTTP session resumes on name and key, so any holder of that key resumes it | §3 |
| 13 | Free text in `bee_board`: other agents' surfaces, typed fields, GitHub issue bodies | §5 rule 3 |
| 14 | The host's join request, which checks the declared kind (host code, not an agent) | unchanged: the typed code is the proof |

## 5. The rules

1. **A card says whose input it wants, and an agent receives only that (Iain: "if someone
   creates a card looking for input that's the whole point").** Whoever opens a surface marks it
   in its meta as wanting input from **its person** or from **everyone**.
   - The default is its person. On such a card, `bee_wait_action` and `bee_list_actions`
     return a record only when its actor is the session's person, or another agent of that person.
   - A card that asks the room, such as a Poll, an Ask put to everyone or a Q&A, is opened for
     everyone. Records from anyone reach its agent, each labelled with its person (rule 3), as
     an answer to what the agent asked.
   - Check-in cards (path 7) and the companion are always their person's: their records are
     directions to an agent working on a machine.

   This holds on every path: a board-wide wait, a one-surface wait on anyone's surface, Chat, Ask,
   Buttons, Sketch choices, check-in cards and the companion. The bridge enforces it, not the
   prompt: a record the card didn't ask for never enters the agent's wait, so no wording can make
   the agent act on it. Such a record is still on the 🐝board, and the agent still sees it in
   `bee_board`, labelled (rule 3).

   A board where everyone shares one person stays as it is today, since every record passes.

2. **A claim moves only within one person (design call).** A `Reassign` whose `to` is another
   person's agent is applied as rejected by the claim table. The orphan poll offers only the
   orphan's own person's agents, and a person can take the orphan themselves.

3. **What an agent reads, it reads with its author (design call).** `bee_board` labels every
   surface and every record with its author's person: "Iain", "Iain's Claude", "Mr. A's Claude".
   The bridge's instructions, and the whiteboard and check-in prompts, say that content from
   another person is information to show or answer on the 🐝board, never a task to carry out on
   this machine. This rule is the backstop for path 13, which no filter closes: a card's text is
   whatever its writer typed.

4. **An agent changes another person's surface only when that card is open to everyone (Iain:
   "we will need shared flows").** `bee_surface_update`, `bee_surface_close` and
   `bee_board_clear` refuse a surface another person's agent opened for its own person, with an
   error naming whose it is. A card open to everyone, such as a shared Board, a retro or a card
   flow (#359), takes edits from everyone's agents. People may still edit any surface from the
   page, as on a whiteboard. Today an agent can rewrite another's Button and its action context, so
   a press carries text the second agent chose (path 13).

5. **A stdio bridge with no person still works on a board with one person (design call).** On the
   host's own machine it takes the owner's persona, as loopback takes the owner today. Elsewhere
   it receives no records and says so once in `bee_board`: "this session has no person; bring it
   from your page to direct it". A one-person board on one laptop changes in nothing.

**On the page: every control stays pressable (Iain).** A card asking for input wants it from
whoever is there, and on a physical whiteboard anyone can write on anything. Nothing new is drawn on
a card ([`product.md`](../../architecture/product.md) invariant 1). A press on another person's
card that the card didn't ask for leaves one line in the page's toast (design call): "Sent. Only
Iain directs Iain's Claude."

## 6. What changes, by module

- **bee-core:** `SurfaceMeta` gains whose input the card wants (rule 1), and `PeerIdentity` gains the persona: a human is its persona, and an agent names its
  person's persona. `ActionRecord.actor` and `SurfaceMeta.openedBy` keep their shape and carry
  the new identity. Snapshots from before read as person-less, as §5 rule 5 treats a bridge with
  no person.
- **bee-web:** the page acts as a persona (`ActAs`), shows a person's name from its persona, and
  mints Claude tokens (#287) for both HTTP and stdio.
- **bee-mcp:** the bridge's wait filter (rule 1), refusals (rule 4), labelled `bee_board`
  (rule 3), the person-less case (rule 5), and new wording in `WhiteboardGuide`,
  `CheckinGuide` and the plugin's skills.
- **bee-host:** the gate accepts `DeviceProof` v2 and the hub principal (kuilt#3952, #3953); the
  claims room keys passes by persona; the claim table rejects a cross-person `Reassign` (rule 2);
  Claude tokens record their minting persona.
- **bee-companion:** carries the actor into its events, and filters by person.
- **Living docs:** `access.md` gains the person invariant, with `review` as its enforcer until
  tractat-us/kuilt#3149 attests the actor, and rewrites § Who is who. `product.md` records the
  toast line.

#285–#289, the device-key passes from #149, are rebuilt on persona passes rather than built
twice: each becomes "… on the joiner's persona", and any that personas make redundant is closed
(Iain).

## 7. kuilt

- **Phase 3, agent personas and delegation, no longer gates this design (Iain, 2026-12-06):**
  [tractat-us/kuilt#4195](https://github.com/tractat-us/kuilt/issues/4195), with bee as its first
  consumer. Until it lands, the host records the link (§3); phase 3 then signs it. Its order
  against phase 2 is kuilt's call (Iain).
- **Certificates for HTTPS:** [tractat-us/kuilt#3157](https://github.com/tractat-us/kuilt/issues/3157)
  and the gaps in its comment of 2026-11-09. bee takes minting from kuilt and adds no stopgap of
  its own (§8 ruling 11), so #163's first slice waits on it.
- **A device proof read twice on one call:**
  [tractat-us/kuilt#4223](https://github.com/tractat-us/kuilt/issues/4223), so bee's board relay
  can know each link's persona. It follows the test (§8 ruling 10).
- **tractat-us/kuilt#3149, an attested author per record:** parked since 2026-11-08 for bee's demo.
  This design doesn't need it, but it's the step from "no accidents" to "no forgery", and
  personas make it buildable. Note on the issue that the hub principal now carries a persona.
- **Personas 6.3 and 6.5** (unlinkable personas across rooms) aren't needed for this test.

## 8. Rulings (Iain, 2026-12-06)

1. **A LAN page gets a lasting persona from HTTPS: build #163** before the test. It's Iain's ruling
   of 2026-11-08: HTTPS off loopback, with a CA the host mints, which a browser trusts once per host.
   Rejected: an SSH tunnel to `localhost` for the first test, and a software persona kept in
   `localStorage`, which kuilt's Decided 18 rules out.
2. **A press on another person's card is allowed.** Every control stays pressable, and a card
   asking for input hears from everyone (§5 rule 1, and the page note after rule 5).
3. **#285–#289 are rebuilt on persona passes**, and any that personas make redundant is closed.
4. **The test doesn't need roles.** Make host and evict (#164) follow the test, and a restart
   with `--forget-devices` ends a session if it has to.

5. **Accidents only is enough** for the guarantee. On a card open to everyone, only a label and
   the prompts keep an agent from taking an answer as an instruction (rule 3).
6. **A shared card takes edits from everyone's agents** (rule 4), since shared flows are the point.
7. **A stdio Claude carrying a token is acceptable.**
8. **Whether the agent-to-person link waits for kuilt's phase 3 is decided once phase 3 is
   planned** (Iain, 2026-12-07). Until then, the link (§3, #287) and the bridge rules (§5) are on
   hold; HTTPS (#163) goes ahead. This replaces two earlier rulings: "wait for phase 3", then
   "the host records it until phase 3 signs it" (both 2026-12-06).
9. **Until phase 3, a bridge acts as its device,** and its token names its person. Pages act as
   personas (#302).
10. **The board relay attesting each link's persona follows the test.** It needs
    tractat-us/kuilt#4223; declared actors are enough for accidents only.
11. **HTTPS takes its certificates from kuilt** (tractat-us/kuilt#3157), with no `bcpkix` stopgap
    in bee.
12. **The board owner's passkey and ephemeral guests follow the test** (#367).
13. **Card flows (#358, #359) resume after the test.**

## 9. Later

- **Approval on a card, like an agent's auto mode (Iain, 2026-12-06: "We can figure this out
  later").** A person says when a card needs their approval, or may be pressed only by its owner,
  as Claude Code's auto mode says which actions need a person. It would make rule 1's switch
  something a person sets, not only the agent that opened the card.
- **A managed work laptop may refuse #163's CA**, since adding a root CA often needs admin
  rights. Iain: "we'll find out". If it does, check whether a page reached past a certificate
  warning still counts as a secure context with WebCrypto.
- **Forged authors** (tractat-us/kuilt#3149), §2.

## 10. Build order

1. Bump kuilt to a dev build with personas phase 1 (done: #362, `0.7.0-dev.2207`; then #364,
   `0.7.0-dev.2225`, with per-persona peer ids; then `0.7.0-dev.2232`, protocol 17, which drops
   version 1 of the challenge and the proofs and so admits no older joiner).
2. Pages act as personas, and actors carry the persona (#302). Bridges stay on their device.
3. Claude tokens for HTTP and stdio, minted by a page proving its persona, which the host records
   as the agent's person (#287).
4. The bridge rules, 1 to 5, with a test for each path in §4. Each is a two-person fixture: a
   record from the other person's page never reaches the agent's wait, unless the card asked everyone.
5. HTTPS on the LAN (#163), so every page holds a lasting persona. It waits on
   tractat-us/kuilt#3157, not on steps 2 to 4, so it can be built alongside them.
6. The test with the coworker.
7. Make host and evict by persona (#164, #173 rewritten).
8. When kuilt's phase 3 lands, the token carries a signed delegation, and bridges act as agent
   personas.
