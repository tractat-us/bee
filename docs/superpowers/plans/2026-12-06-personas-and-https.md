# Personas and HTTPS on the LAN Implementation Plan

> **For agentic workers:** execute task by task under `worktree-dispatch`, one fresh worker per task. Steps use checkbox (`- [ ]`) syntax for tracking. The invoking session may give one worker a whole stack (§ Dispatch), still one PR per task.

**Goal:** Every page acts as its person's kuilt persona and every actor it writes names that persona ([#302](https://github.com/tractat-us/bee/issues/302)), and every LAN page is a secure context, served over TLS from a CA the host mints ([#163](https://github.com/tractat-us/bee/pull/163)), so the two-person test has lasting personas on a LAN.

**Architecture:** Two independent stacks. Stack A, kuilt personas phase 1 in bee, has landed but for A6. Stack B builds `docs/architecture/transport.md`'s seven slices on kuilt's shipped TLS API: kuilt mints, signs, keeps-as-bytes, pins and serves; bee only chooses the names, keeps the bytes in its data dir, picks the listeners, puts the pin in its links and hands the pinning trust manager to its client.

**Tech Stack:** Kotlin Multiplatform (JVM + wasmJs), JDK 25, kuilt `0.7.0-dev.2232` on `main` (kuilt commit `f3d5fb6a93`, protocol 17), moved by B1 to `0.7.0-dev.2234` (kuilt commit `0a02f73aaf`) for `kuilt-websocket`'s `us.tractat.kuilt.websocket.tls` package (tractat-us/kuilt#3157: #3162, #4226), Ktor 3.6.2 (Netty server, CIO client), Playwright.

**Spec:** [`docs/superpowers/specs/2026-12-06-two-people-one-board-design.md`](../specs/2026-12-06-two-people-one-board-design.md) (tractat-us/bee#361), for stack A. Stack B builds [`docs/architecture/transport.md`](../../architecture/transport.md) as #163 merged it (`1f0ef0521`); spec §8 ruling 1 makes it a prerequisite of the test, and ruling 11 takes every certificate from kuilt. kuilt's recipe: `docs/agent-cookbook/fabrics.md` § A host-minted certificate, read with `git -C ~/tractatus/kuilt show 0a02f73aaf:docs/agent-cookbook/fabrics.md`.

## Global Constraints

- **Shell:** `source ~/.sdkman/bin/sdkman-init.sh && sdk use java 25.0.5.1+2-tem` first. Every `./gradlew` and `npx` command is fenced with `timeout 600`. The full gate is `timeout 600 ./gradlew check`.
- **kuilt:** consume by coordinates: `0.7.0-dev.2232` until B1 moves it to `0.7.0-dev.2234`. bee builds against coordinates only (#376); `-Pbee.kuilt.local=true` is opt-in and no task uses it. Never fork, vendor or monkey-patch kuilt. A gap is a tractat-us/kuilt issue; a bee workaround sits behind a `TODO(kuilt#N)` comment naming it. Load the `kuilt-primitives` skill before hand-rolling identity, transport or storage.
- **No certificate code in bee (spec §8 ruling 11):** no `bcpkix`, no BouncyCastle, no DER or X.509 building or parsing, no trust manager of bee's own. kuilt's `HostCertificateAuthority`, `HostTlsIdentity`, `CaPin`, `caPinningTrustManager`, `hostTlsConnector` and `HostTlsIdentity.keyStore` are the whole toolkit.
- **Not in this plan: stack C**, deferred until tractat-us/kuilt#4195 (kuilt personas phase 3) is planned. Iain then decides whether bee waits for it.
- **Rulings not to reopen (spec §8):** HTTPS lands before the test (1); a press on another person's card is allowed (2); #285–#289 are rebuilt on persona passes, not built here (3); no roles before the test, #164 and #173 stay blocked (4); accidents only (5); shared cards take everyone's agents' edits (6); a stdio Claude carrying a token is accepted (7); the host records the link until phase 3 signs it (8); bridges act as their device (9); A6 follows the test (10); certificates come from kuilt, with no `bcpkix` stopgap (11); the owner's passkey and ephemeral guests follow the test (12).
- **Threat model:** accidents only. An actor stays declared by its writer; nothing here attests it (tractat-us/kuilt#3149).
- **No board-owner passkey** (spec §2): a LAN IP can't hold one. A page from the host's own machine is the board's owner, as today.
- **Transport (`transport.md`):** plain HTTP is loopback's alone, by a loopback name; its loopback exception is settled as kept (its Settled list). `--unencrypted` is the one escape hatch, never suggested by a guide, the join flow or a printed link, refused without `--lan` (so beside `bee-up --local`) and on a hosted board. Hosted bee keeps the platform's certificate.
- **Product (`docs/architecture/product.md`):** nothing new is drawn on a card. The trust page is the only new page.
- **Conventions:** the project is **bee**, lowercase; a board is a 🐝board in prose. Test names have no `test` prefix; multi-assert tests use `assertAll()`. One PR per task. Never the word "chore". Never commit `next-plan.md` or `morning-report*.md`. A living doc changes in the PR whose behaviour it describes: each B task moves its slice's text in `transport.md` from § Future into § Current design.
- **Stop rules, every task:** report after 3 failed red/green cycles on one step; report if the work needs a file outside the task's **Files**; report at any design call this plan doesn't make.

## Review Focus

Stack A's three (a snapshot from before personas, two tabs opened at once, a damaged persona store) are pinned by tests that landed with #371, #373 and #370. Stack B's:

1. **The laptop changes networks.** Restarted, the host re-signs its leaf under the same CA, so every pin and every browser's trust still hold. Still running, it serves the old leaf until a restart (tractat-us/kuilt#4228), so its join link offers only addresses that leaf names, never one whose handshake would fail. Tests: B1 `HostTlsTest.aNewAddressReSignsTheLeafUnderTheSameCa`, B3 `InviteEndpointTest.aLinkOffersOnlyAddressesTheServedLeafNames`.
2. **A join link whose `ca=` is wrong, or missing.** The bridge refuses to dial and says the certificate doesn't match the link's `ca=`. It never falls back to an unpinned or plain connection. Tests: B3 `HostAddressTest.aNetworkHttpsAddressWithNoPinDoesNotParse`, B4 `PinnedDialTest.aWrongPinRefusesTheHost`.
3. **A machine whose name or addresses the CA can't vouch for:** a corporate host name such as `build.corp.example`, a public or CGNAT address (a tailnet's `100.64/10`), or a link-local one. kuilt's `issue` throws on any of them, so they're left off the leaf, the host still starts, and no link names them. Test: B1 `HostTlsTest.aNameOutsideTheLanIsLeftOffTheLeaf`.
4. **A damaged `tls/identity.pem`**, from a disk error or a hand edit. kuilt's `decode` throws `IllegalArgumentException`; the host sets the file aside, mints a new CA and logs that every device must trust it again. It never stops the boot and never deletes the old file. Test: B1 `HostTlsTest.aDamagedIdentityIsSetAsideAndMintedAfresh`.
5. **An old plain `http://` link to a LAN host:** a bookmark, or a `~/.bee/mcp.json` that `bee-join` wrote before B3. The page's URL gets no board, and the bridge stops at start with words naming `https://` and a fresh join link. Tests: B2 `ListenerTest.aPlainCallFromTheLanGetsNoBoard`, B3 `HostAddressTest.aPlainNetworkAddressDoesNotParse`.

---

## Prerequisites (not worker tasks)

- **G1. Done.** kuilt `0.7.0-dev.2232` is on `main` (#369), and stack A's A1 to A5 landed as #370 to #374.
- **G2. Done.** #163's design merged as `1f0ef0521`, its loopback exception settled as kept.
- **G3. Quota.** Dispatch nothing before the weekly reset, Mon 2026-12-07 08:00 ET.
- **G4. For A6 only, after the test (spec §8 ruling 10):** tractat-us/kuilt#4223, asking that `ApplicationCall.deviceProof` return the first verdict when read twice on one call, or that the session-aware `KtorDeviceProof.principal` take a verdict the app's gate already reached. Today a second read is `Replayed`, so bee's `SocketGate` and kuilt's hub accept can't both read one proof.
- **G5. Iain's hands, for B6:** name-constraint support on an iPhone, an Android phone and a Mac (`transport.md` slice 1), checked by installing the CA from B6's trust page and opening the board; then real-iPhone and Android runs of B6.
- **G6. Done.** tractat-us/kuilt#3157 shipped in dev build `0.7.0-dev.2234` (kuilt commit `0a02f73aaf`). Two follow-ups stay open in kuilt and gate nothing here: a hot swap of a reissued leaf (tractat-us/kuilt#4228, unslotted), so bee re-signs only at start; and a kuilt test row over a real LAN address (tractat-us/kuilt#4229), which B2's and B4's own LAN tests stand in for.

## Dispatch

| Stack | Tasks, in order | Size | Worker |
|---|---|---|---|
| A, #302 | A1 to A5 landed; A6 after the test, once G4 answers | M | one, `isolation: "worktree"` |
| B, #163 | B1 → B2 → B3 → B4 → B5 → B6 → B7 | M, L, M, M, S, M, M | one, `isolation: "worktree"` |

S is up to 20 worker-minutes, M up to 45, L up to 90. Each task is its own PR, stacked on the one before, with its tests as its proof. Stack B shares no file with A6. A LAN page holds a lasting persona once B2 has landed, since A4 already has.

---

## Stack A: bee adopts kuilt personas (#302)

A1 to A5 landed as #370 to #374, on kuilt `0.7.0-dev.2232`; their steps stay below as the record. Only A6 remains, after the test, once G4 answers. A6 then runs on whatever kuilt pin `main` holds.

### Task A1: The host keeps the persona graphs it hears across restarts

**Files:**
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/HostIdentity.kt`
- Modify: `docs/architecture/access.md` (§ Current design, the claims room paragraph)
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/HostIdentityTest.kt`

**Interfaces:**
- Produces: `HostIdentity.personas: PersonaCache`, opened by `HostIdentity.open` as `PersonaCache.open(FileChannelDurableStore(dataDir.resolve(PERSONAS_DIR).toFile()), PERSONA_BOUND)`. `const val PERSONAS_DIR = "personas"`. The constructor's in-memory default goes.

- [ ] **Step 1: Write the failing tests** in `HostIdentityTest`:
  - `personaGraphsOutliveARestart`: open, `personas.merge(graph.persona, graph.statements, presenterAdmitted = true, now)` for a graph from kuilt's `incept(key, recovery = emptyList(), random)`, open again over the same dir with `KeyReset.Keep`; `personas.graph(graph.persona)` is not null.
  - `forgettingDevicesSetsThePersonasAside`: after `KeyReset.ForgetDevices`, `personas.graph(...)` is null and `personas.forgotten-<epoch ms>` exists beside it.
  - `aDamagedPersonaStoreStopsTheBoot`: garbage bytes in the store; `open` throws `IllegalStateException` whose message names `personas`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.HostIdentityTest'`. Expected: the three fail.
- [ ] **Step 3: Implement.** `open` sets `personas/` aside after `revocations/` under `ForgetDevices`, through `setAside`, since a forget is a clean slate (#308). Rewrite the KDoc paragraph on `personas` to say it is kept, like `revocations`. Wrap kuilt's `IllegalStateException` so the message names `<dataDir>/personas/`.
- [ ] **Step 4:** run Step 2's command, then `timeout 600 ./gradlew :bee-host:test`. Expected: PASS.
- [ ] **Step 5:** update access.md's claims-room paragraph: the host's persona graphs are kept in `personas/` beside `revocations/`, and a forget sets them aside too. Commit "The host keeps the persona graphs it hears across restarts (#302)".

### Task A2: A peer identity names its person

**Files:**
- Modify: `bee-core/src/commonMain/kotlin/us/tractat/bee/core/PeerIdentity.kt`
- Test: `bee-core/src/commonTest/kotlin/us/tractat/bee/core/PeerIdentityTest.kt`

**Interfaces:**
- Produces: `data class PeerIdentity(val kind: PeerKind, val name: String, val instance: String, val person: PersonaId? = null)`, with `PersonaId` from `us.tractat.kuilt.identity`. `fun human(name: String, person: PersonaId? = null): PeerIdentity`. A host identity has no person (`require`). The wire form appends `@<persona id>` when `person` is set: `human:Iain@persona:z…`, `agent:Claude#1a2b3c4d@persona:z…`. `parse` reads both forms and the host's old form. Equality is the data class's, so two people who both type "Iain" are two identities. A later rule that keys on the person reads `person`.

- [ ] **Step 1: Write the failing tests:**
  - `aHumanWithAPersonRoundTrips`: `PeerIdentity.parse(human("Iain", p).toString()) == human("Iain", p)`, and the string is `"human:Iain@${p.value}"`.
  - `anAgentWithAPersonRoundTrips`: the same for `agent:Claude#1a2b3c4d@…`.
  - `anIdentityFromBeforePersonasReadsPersonLess`: `parse("human:Iain").person == null`, and `parse("agent:Claude#1a2b3c4d").person == null` (Review Focus 1).
  - `aNameWithAnAtSignKeepsIt`: `parse(human("a@b", p).toString())` has name `a@b` and person `p`.
  - `twoIainsAreTwoPeople`: `human("Iain", p1) != human("Iain", p2)`.
  - `aHostHasNoPerson`: building `PeerIdentity(PeerKind.Host, "bee-host", "", p)` throws `IllegalArgumentException`.
  - `anUnparseablePersonIsRefused`: `parse("human:Iain@persona:nonsense")` throws `IllegalArgumentException`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-core:jvmTest --tests 'us.tractat.bee.core.PeerIdentityTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** Parse from the right: the person is the suffix after the last `@` when that suffix starts `persona:`, read by `PersonaId.parse`; a suffix starting `persona:` that doesn't parse is refused. `PeerIdentityAsString`, `SurfaceDoc` and `OrphanDecision` go through `parse` and need no change.
- [ ] **Step 4:** `timeout 600 ./gradlew :bee-core:allTests`. Expected: PASS, the snapshot tests included.
- [ ] **Step 5:** commit "A peer identity names its person (#302)".

### Task A3: A claims link acts as the persona it is given

**Files:**
- Modify: `bee-core/src/commonMain/kotlin/us/tractat/bee/core/ClaimsLink.kt` (`open`, `overWebSocket`)
- Modify: the two production callers, passing `ActAs.Device` for now: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/BridgePeer.kt` (every bridge, stdio and HTTP, and the companion through it) and `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt` (`claimsConnection`); the test rigs that open links (`bee-companion/src/test/.../CompanionRig.kt`, `bee-web/src/wasmJsTest/.../WasmClaimTest.kt`)
- Modify: `bee-host/src/testFixtures/kotlin/us/tractat/bee/host/ClaimsRig.kt` (a persona joiner)
- Modify: `docs/architecture/access.md` (§ Current design: "both ends act as `ActAs.Device`")
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/ClaimsPassTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/ClaimsLinkLossTest.kt`

**Interfaces:**
- Consumes: A1's `HostIdentity.personas`.
- Produces: `ClaimsLink.open(…, deviceKeys: DeviceKeyStore, actAs: ActAs, clock, random)` and the same new `actAs` parameter on `overWebSocket`, with no default (kuilt's own rule). `ClaimsRig` gains a way to join as `ActAs.Persona(persona, store)`.

- [ ] **Step 1: Write the failing tests:**
  - `ClaimsPassTest.aPersonaLinkIsAdmittedAsItsPersona`: a link opened with `ActAs.Persona` over a `PersonaStore` holding one minted persona; once it folds a committed entry, the claims room's roster has a `Member` whose `persona` is that persona, and `HostIdentity.personas.graph(persona)` is not null.
  - `ClaimsPassTest.aPersonaLinkCommitsAClaim`: the same link claims a record and the claim commits. kuilt 0.7.0-dev.2225 has a persona room present a peer id derived from its key, not `PeerId(node.value)`; this test proves Raft still routes to the learner.
  - `ClaimsLinkLossTest.aLostPersonaLinkIsReportedUnderItsNode`: the persona link is dropped past `LEARNER_GRACE`; `claimsLinkLoss` emits `PeerLost(PeerId(node.value))`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.ClaimsPassTest' --tests 'us.tractat.bee.host.ClaimsLinkLossTest'`. Expected: FAIL, as `open` has no `actAs`.
- [ ] **Step 3: Implement.** Pass `actAs` through to `clusterClient`. If the second test fails because the derived peer id breaks routing, pass the loom's peer id explicitly where kuilt takes one, and report what kuilt does if it doesn't take one: that's a kuilt issue, not a bee patch.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** in access.md, a claims link acts as what its opener passes: the page its persona (A4), every bridge and the companion `ActAs.Device` until tractat-us/kuilt#4195. Commit "A claims link acts as the persona it is given (#302)".

### Task A4: The page acts as its person's persona

**Files:**
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/PageDevice.kt`
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt` (`actorOf`, the `Access.Invited` branch, `claimsConnection`)
- Modify: `docs/architecture/access.md` (§ Current design, "Who is who is declared, not known")
- Test: `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/PageDeviceTest.kt`, `e2e/two-browsers.spec.mjs`

**Interfaces:**
- Consumes: A2's `PeerIdentity.human(name, person)`, A3's `ClaimsLink.open(…, actAs)`.
- Produces: `internal class PagePersona(val keys: DeviceKeyStore, val store: PersonaStore, val persona: StoredPersona)` with `val actAs: ActAs` (`ActAs.Persona(persona, store)`); `internal suspend fun pagePersona(secureContext: Boolean): PagePersona?`, null without a secure context. The persona store is `PersonaStore.open(IndexedDbDurableStore.open(PERSONA_DATABASE), DeviceKeyStore.platform(DEVICE_APP_ID), KeyScheme.P256)`, `PERSONA_DATABASE = "bee-personas"`.

- [ ] **Step 1: Write the failing tests** in `PageDeviceTest`:
  - `thePageMintsOnePersonaAndKeepsIt`: two calls to `pagePersona(true)` return the same `persona.id`.
  - `twoOpensAtOnceShareOnePersona`: two concurrent `pagePersona(true)` on a fresh database return the same `persona.id` (Review Focus 2).
  - `aPageWithNoSecureContextHasNoPersona`: `pagePersona(false)` is null.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-web:wasmJsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Mint with no recovery method (spec §2: no passkey for this test) only when `personas()` is empty, inside a Web Lock named `bee-persona` with the store opened inside the lock, so a second tab finds the first tab's persona. If the store holds more than one, take the one with the lowest `persona.id.value`. The actor becomes `PeerIdentity.human(name, persona.id)`, the name still from `?name=` or the invite prompt. A screen (`?screen=`) and a page with no secure context stay person-less. The claims link passes `pagePersona.actAs`.
- [ ] **Step 4:** add `two people who both type Iain are two people` to `e2e/two-browsers.spec.mjs`: two browser contexts open the loopback board with `?name=Iain`; the peer strip shows two bubbles, and each page's records name a different `@persona:` in their actor. Run `timeout 600 ./gradlew :bee-host:installDist && cd e2e && timeout 600 npx playwright test two-browsers.spec.mjs`. Expected: PASS.
- [ ] **Step 5:** `timeout 600 ./gradlew check`. Rewrite access.md's "Who is who": a person is the page's persona with a display name beside it; an agent's identity is still minted by its bridge and names no person until kuilt#4195; the actor is still declared (kuilt#3149). Commit "The page acts as its person's persona (#302)".

### Task A5: The gate reads a version 2 proof's persona

**Files:**
- Modify: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/Admitted.kt`
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt` (`admission`, `answerTo`)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/DeviceProofs.kt`
- Modify: `docs/architecture/access.md` (§ Current design, the device-proof paragraph)
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/KeyedGateTest.kt`

**Interfaces:**
- Consumes: A1's `HostIdentity.personas`.
- Produces: `Admitted.Keyed(val key: DidKey, val persona: PersonaId?)`. `DeviceProofs.judge(proven: DeviceProofVerdict.Proven): PersonaVerdict?`: null when the proof claims no persona, else `gate.judgePersona(proven, presented = emptyList(), now)`.

- [ ] **Step 1: Write the failing tests** in `KeyedGateTest`, each dialling with kuilt's `DeviceProofDialer.hubDialContext(url, actAs, label)`:
  - `aPersonaTheHostKnowsComesOnKeyedAsItsPersona`: the host's cache holds the persona (merged as A3's claims room would) and the pass is `Valid` for it; the call is `Admitted.Keyed` with `persona` set.
  - `aPersonaTheHostHasNeverHeardOfFallsThrough`: an unknown persona with a join link's `?k=` comes on as `JoinLink`; with no key it is refused 403, saying "This device's persona isn't known here yet: open the page to pair it."
  - `aProofNamingNoPersonaComesOnKeyedAsItsDevice`: a version 2 proof that names no persona is `Keyed` with `persona == null`.
  - `aDeviceProofV1IsRefusedAsMalformed`: on protocol 17 a version 1 proof is `DeviceProofVerdict.Malformed`, refused 400.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.KeyedGateTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The graph comes only after the upgrade, and the gate decides before it, so the gate judges a claimed persona against the host's cache alone. `PersonaVerdict.Unproven` falls through to the other ways on. Every `when` stays exhaustive. `AdmittedBuildersTest` still finds only `SocketGate.kt` building an `Admitted`.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** access.md: the gate reads a version 2 proof, and a persona it has heard of comes on as itself. Nothing issues a persona pass until #285–#289 are rebuilt on persona passes (ruling 3). Commit "The gate reads a version 2 proof's persona (#302)".

### Task A6: The board relay attests a proving link's persona (after G4)

**Files:**
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt` (`mountEndpoints`, the `KtorConnectionSource`)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/BoardRelay.kt`
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/KeyedGateTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/BoardSocketTest.kt`

**Interfaces:**
- Consumes: A5's `Admitted.Keyed.persona`; the kuilt API G4 gets.
- Produces: the board hub's link principal is `HubPrincipal.of(GrantPresenter.PersonaKey(key, persona))` for a link that proved a persona, so the hub knows each link's persona (kuilt#3953, spec §2).

- [ ] **Step 1: Write the failing tests:**
  - `KeyedGateTest.aBoardLinkProvingAPersonaIsAttestedAsIt`: a board dial from `hubDialContext` with `ActAs.Persona` sends its graph frame and is attested `<persona>/<did:key>`.
  - `BoardSocketTest.aBoardLinkWithNoProofStillRelays`: a page's plain dial, as today, still floods to every spoke.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.KeyedGateTest' --tests 'us.tractat.bee.host.BoardSocketTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** on kuilt's session-aware accept, fed by the gate's verdict as G4 allows, with one `Semaphore` of judgements for the hub. `newcomer` answers true: `SocketGate` has already admitted the call. Without G4's kuilt change, stop and report. Don't re-implement kuilt's persona accept in bee.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** access.md: the board hub attests a proving link's persona, which tractat-us/kuilt#3149 can build on. Commit "The board relay knows the persona of a link that proves one (#302)".

---
## Stack B: HTTPS off loopback (#163)

Each task is a slice of `transport.md` § Future, by the same number. kuilt's TLS API at `0a02f73aaf`, which every task uses as it stands:

- `HostCertificateAuthority.mint(commonName, PermittedNames, lifetime, clock)`; `PermittedNames.LocalNetwork` is `localhost`, `local`, `127.0.0.0/8`, `::1/128`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7`. An empty list in a `PermittedNames` permits nothing of its kind, so a leaf with addresses and no `.local` name is fine. `issue` throws `IllegalArgumentException` for a name outside the CA's constraints.
- `HostTlsIdentity`: `issue`/`reissue(names, LeafLifetime, clock)` (a reissue keeps the leaf's key and CA), `needsReissue(names, clock, renewBefore)`, `encode()`, `decode(bytes)`, which throws only `IllegalArgumentException`, `caPin`, `names`, `certificateChain` (`[leaf, CA]`), `authority.certificate` and `authority.certificatePem()`.
- `CaPin`: 43-character unpadded base64url SHA-256 of the CA's SubjectPublicKeyInfo, `CaPin.parse(text)`, `pin.encoded`. It is `transport.md`'s `ca=`.
- `caPinningTrustManager(pin, clock)`: checks the chain under the pinned CA, not the address dialled. The client checks the host name: OkHttp after the handshake, CIO during it. So the leaf must name every LAN address and name a client dials, and a link must name nothing the leaf lacks.
- `ApplicationEngine.Configuration.hostTlsConnector(identity, host, port)` serves `[leaf, CA]`, from Netty only. Wiring a connector by hand instead takes `identity.keyStore(alias, password)` with a fresh `password.copyOf()` for each supplier call, since Netty zeroes the array. A reissued leaf is served only after a restart (tractat-us/kuilt#4228).

**Naming.** `transport.md` slice 2 says "`Network` requires a `HostIdentity`". bee's `HostIdentity` is the device-key holder from stack A; the slice means kuilt's `HostTlsIdentity`. B2 fixes the word.

**LAN tests.** B2's and B4's tests that bind a non-loopback address take the machine's first site-local IPv4 from `lanAddresses()`. One with none fails, saying the test needs a LAN address; it never skips. CI runners have one. These tests are bee's proof of a pinned handshake on a LAN address until tractat-us/kuilt#4229 adds kuilt's.

### Task B1: The host mints and keeps its TLS identity, on kuilt's API

**Files:**
- Modify: `gradle/libs.versions.toml` (`kuilt = "0.7.0-dev.2234"`; the comment names kuilt commit `0a02f73aaf` and its `tls` package)
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/HostTls.kt`
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/HostTlsTest.kt`

**Interfaces:**
- Produces, in `HostTls.kt`:
  - `object HostTls` with `const val DIR = "tls"`, `const val FILE = "identity.pem"`, `val CA_LIFETIME: Duration = 3650.days`, `val RENEW_BEFORE: Duration = 30.days`.
  - `suspend fun HostTls.open(dataDir: Path, names: HostNames, clock: Clock): HostTlsIdentity`: decodes `<dataDir>/tls/identity.pem`; mints when it is absent; reissues with `LeafLifetime.Maximum` when `needsReissue(names, clock, RENEW_BEFORE)`; writes back after a mint or a reissue. The CA's common name is `bee host <first .local name>`, or `bee host` when the leaf has none: what a phone shows when asked to trust it.
  - `fun HostTls.leafNames(machineName: String, extraNames: Set<String>, addresses: List<InetAddress>): HostNames`: DNS `localhost`, plus `machineName` and each of `extraNames` that ends in `.local` and that kuilt's `HostNames` accepts; IP `127.0.0.1`, `::1`, plus each of `addresses` that is site-local IPv4 (`isSiteLocalAddress`) or IPv6 unique-local (first byte `& 0xFE == 0xFC`). The rest are left off.
- Nothing calls `HostTls` yet; B2 does.

- [ ] **Step 1: File the kuilt gap.** kuilt has no public way to ask whether `PermittedNames` permits a name or an address (`IpRange` has no `contains`). File a tractat-us/kuilt issue asking for `PermittedNames.permits(HostNames): Boolean` or the like, as part of #3157, so `leafNames` can filter with `PermittedNames.LocalNetwork` itself. `leafNames`' filter mirrors `LocalNetwork` behind `TODO(kuilt#<that issue>)`.
- [ ] **Step 2: Write the failing tests** in `HostTlsTest`, with a fixed `Clock`:
  - `theCaPermitsOnlyALan`: after `open`, `identity.authority.issue(HostNames(listOf("example.com"), emptyList()), LeafLifetime.Maximum, clock)` and the same for address `8.8.8.8` both throw `IllegalArgumentException`; one for `alice.local` and `192.168.1.20` doesn't.
  - `theLeafNamesWhatTheHostAnswersTo`: `leafNames("alice.local", emptySet(), [192.168.1.20, fd12::1])` is `HostNames([localhost, alice.local], [127.0.0.1, ::1, 192.168.1.20, fd12::1])`; `open` with it gives a leaf whose `names` equal it and whose `notAfter - notBefore` is at most 825 days.
  - `aNameOutsideTheLanIsLeftOffTheLeaf` (Review Focus 3): `leafNames("build.corp.example", setOf("bee.example.com"), [203.0.113.5, 100.64.0.7, 169.254.10.1, 192.168.1.20])` is `HostNames([localhost], [127.0.0.1, ::1, 192.168.1.20])`, and `open` with it doesn't throw.
  - `theIdentityOutlivesARestart`: a second `open` over the same dir and names gives the same `caPin.encoded` and an equal `leafCertificate`, and the file decodes to that pin.
  - `aNewAddressReSignsTheLeafUnderTheSameCa` (Review Focus 1): open with `192.168.1.20`, then with `10.0.0.5`: the same pin and leaf public key, a leaf naming `10.0.0.5` and not `192.168.1.20`, and the file holds the new leaf.
  - `aLeafNearItsEndIsReSigned`: reopen with the clock at the leaf's `notAfter` less 29 days: a new `notAfter`, the same key and pin.
  - `aDamagedIdentityIsSetAsideAndMintedAfresh` (Review Focus 4): garbage in `identity.pem`; `open` returns an identity, and `identity.pem.damaged-<epoch ms>` beside it holds the garbage.
  - `theKeysAreOwnerOnly`: `tls/` is `rwx------` and `identity.pem` is `rw-------`.
- [ ] **Step 3:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.HostTlsTest'`. Expected: FAIL, as `HostTls` doesn't exist.
- [ ] **Step 4: Implement.** Bump the pin first and run `timeout 600 ./gradlew check` alone: a red here is the bump's, not B1's. Write the file through `writeOwnerOnly` (`HostKeys.kt`) and set `tls/` to `rwx------`, as `MachineDevice` does. A damaged file is renamed aside, never deleted, and the warning says every device that trusted this host must trust it again and every join link changes. `--forget-devices` leaves `tls/` alone: the pin is the host's, not a device's.
- [ ] **Step 5:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 6:** in `transport.md`, move slice 1's minting and keeping into § Current design, naming `HostTls.kt`, the 3650-day CA and the names a leaf leaves off. Commit "A --lan host mints and keeps its TLS identity on kuilt's API (#163)".

### Task B2: The host serves TLS off loopback

**Files:**
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/Listener.kt`
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/HostConfig.kt` (`--unencrypted`, `UnencryptedConsent`)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/BeeHost.kt` (`start`: opens `HostTls` for `--lan`, one connector per listener, one port for all)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SiteGate.kt` (`Arrival` gains the scheme; `SiteRule` takes `https://` and port 443 on a TLS arrival)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/Main.kt` (the log line says `https://` or "unencrypted")
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/StatusLine.kt`, `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt` (the status says "unencrypted" on a plain page off loopback)
- Modify: `e2e/playwright.config.mjs`, `e2e/host.mjs` (start the LAN host `--lan --unencrypted` until B7)
- Modify: `docs/architecture/transport.md`
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/ListenerTest.kt`, `HostConfigTest.kt`, `SiteRuleTest.kt`, `UnencryptedConsentTest.kt`; `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/StatusLineTest.kt`

**Interfaces:**
- Consumes: B1's `HostTls.open` and `HostTls.leafNames`.
- Produces:
  - `sealed interface Listener { val bind: String; val scheme: String }` with `data object Loopback` (`127.0.0.1`, `http`), `class Network(val address: InetAddress, val identity: HostTlsIdentity)` (`https`; its `init` refuses a loopback address), `class Unencrypted(val consent: UnencryptedConsent)` (`0.0.0.0`, `http`), and `class BehindProxy(val url: PublicUrl)` (`0.0.0.0`, `http`), the hosted board's plain socket behind its TLS proxy.
  - `fun listenersFor(reach: Reach, unencrypted: UnencryptedConsent?, identity: HostTlsIdentity?): List<Listener>`: `Loopback` → `[Loopback]`; `Lan` with consent → `[Unencrypted]`; `Lan` with an identity → `[Loopback]` plus a `Network` per non-loopback address in `identity.names.ipAddresses`; `Public` → `[BehindProxy]`.
  - `class UnencryptedConsent private constructor()`, made only by `UnencryptedConsent.fromFlags(args: List<String>): UnencryptedConsent?`, which only `HostConfig.fromArgs` calls. `HostConfig.unencrypted: UnencryptedConsent? = null`.
  - `data class Arrival(val address: String, val port: Int, val scheme: String)`.
  - `StatusLine.of(online, actor, failure, unencrypted: Boolean)`: online and unencrypted reads `online as <name>, unencrypted`.

- [ ] **Step 1: Prove the bind.** Write `ListenerTest.loopbackPlainAndLanTlsShareOnePort`: a `--lan` host on port 0; `GET http://127.0.0.1:<p>/board-id` plain, and `GET https://<lan address>:<p>/board-id` through CIO with `caPinningTrustManager(identity.caPin, Clock.System)`, return the same id. Run it on macOS. Specific-address binds on one port are expected to coexist. If they don't, use Netty's `OptionalSslHandler` on one socket and refuse plain from a non-loopback peer. Record which in `transport.md`'s "One port, two listeners". If neither works in 2 cycles, stop and report.
- [ ] **Step 2: Write the failing tests:**
  - `ListenerTest.aPlainCallFromTheLanGetsNoBoard` (Review Focus 5): `GET http://<lan address>:<p>/board-id` gets no 200.
  - `ListenerTest.anUnencryptedHostServesPlainOnTheLan`: under `--unencrypted`, the same call gets the board id.
  - `ListenerTest.eachReachHasItsListeners`: `listenersFor`'s four cases, as in Interfaces.
  - `HostConfigTest.unencryptedNeedsLan`, `unencryptedIsRefusedOnAHostedBoard`, `lanAloneIsTls` (`unencrypted == null`), `lanUnencryptedParses`.
  - `UnencryptedConsentTest.onlyHostConfigReadsTheFlag`: reads production sources, as `AdmittedBuildersTest` does, and finds `UnencryptedConsent.fromFlags` called only in `HostConfig.kt`.
  - `SiteRuleTest.aTlsArrivalTakesAnHttpsOrigin`: `Host: alice.local` on an `https` arrival at 443 is own origin `https://alice.local`; at 8233, `https://alice.local:8233`; an `Origin: http://alice.local:8233` on that arrival is refused.
  - `StatusLineTest.aPlainPageOffLoopbackSaysUnencrypted`, `aTlsPageSaysNothingMore`.
- [ ] **Step 3:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.ListenerTest' --tests 'us.tractat.bee.host.HostConfigTest' --tests 'us.tractat.bee.host.SiteRuleTest' --tests 'us.tractat.bee.host.UnencryptedConsentTest' :bee-web:wasmJsTest`. Expected: FAIL.
- [ ] **Step 4: Implement.** `BeeHost.start` opens `HostTls` only for `Reach.Lan` without consent, with `leafNames(lanName(), config.hostNames, <every up, non-loopback interface address>)`, then builds the server's connectors from `listenersFor`: `connector { }` for a plain listener, `hostTlsConnector(identity, address, port)` for each `Network`. With `port = 0`, find one free port first and give it to every connector, so the owner's URL and the join link share a port. No plain connector on a network address is built but through `Unencrypted` or `BehindProxy`: that's invariant 3's enforcer. `ArrivalAddress.DIRECT` reads the scheme from `call.request.local.scheme`. The log line is `bee host on https://…` under TLS and `… on http://…, unencrypted` under the flag.
- [ ] **Step 5:** `timeout 600 ./gradlew check`, then `timeout 600 ./gradlew :bee-host:installDist && cd e2e && timeout 600 npx playwright test`. Expected: PASS, the LAN specs under `--unencrypted`.
- [ ] **Step 6:** `transport.md`: slice 2 moves to § Current design; invariant 3's "This doesn't hold yet" goes, its enforcer names `Listener.kt`; "requires a `HostIdentity`" becomes "requires kuilt's `HostTlsIdentity`"; `BehindProxy` is recorded as the hosted board's variant; the "Where plain HTTP is assumed" rows for `BeeHost.start` and `SiteRule.refusal` go. Commit "A --lan host serves TLS off loopback (#163)".

### Task B3: Join links carry the CA pin

**Files:**
- Modify: `bee-core/src/commonMain/kotlin/us/tractat/bee/core/HostAddress.kt`, `bee-core/src/commonMain/kotlin/us/tractat/bee/core/PairingMessage.kt` (`PairingWire.CA_PARAM`), `bee-core/src/commonMain/kotlin/us/tractat/bee/core/InviteLinks.kt` (`named` becomes nullable)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/InviteEndpoint.kt` (`Invitation.Open`), `bee-host/src/main/kotlin/us/tractat/bee/host/HostConfig.kt` (`Reach.Lan.invitation` takes what is served), `bee-host/src/main/kotlin/us/tractat/bee/host/BeeHost.kt`, `bee-host/src/main/kotlin/us/tractat/bee/host/Main.kt` (the join line)
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt` (`pageHost` uses `HostAddress.ofPage`), `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Invite.kt` (no named link), `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/QrCode.kt` (a longer link may need a higher version)
- Modify: `bin/bee-up` (scrapes and prints the `https://…&ca=…` links; passes `--unencrypted` through, refused with `--local`; prints its plain-HTTP warning only under `--unencrypted`)
- Modify: `docs/architecture/transport.md`
- Test: `bee-core/src/commonTest/kotlin/us/tractat/bee/core/HostAddressTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/InviteEndpointTest.kt`, `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/QrCodeTest.kt`, `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/InvitePaneTest.kt`

**Interfaces:**
- Consumes: B1's identity (`caPin.encoded`, `names`), B2's `HostConfig.unencrypted`.
- Produces:
  - `PairingWire.CA_PARAM = "ca"`. A TLS join link is `https://<addr>:<port>/?k=<key>&ca=<pin>`; an `--unencrypted` one is today's `http://<addr>:<port>/?k=<key>`.
  - `sealed interface HostTrust { data class Pinned(val pin: String); data object Loopback; data object Public; data object Browser }` and `HostAddress.trust: HostTrust`. bee-core is common code and can't see kuilt's JVM `CaPin`, so it carries the pin as a `String` of 43 base64url characters, checked by shape; bee-mcp parses it with `CaPin.parse`.
  - `HostAddress.parse`: a loopback host (`localhost`, `127.x`, `::1`) is `Loopback` over any scheme; an `https`/`wss` host is `Pinned` with a well-formed `ca=`, `Public` with none when it is no LAN name; anything else doesn't parse. A LAN name is a private, CGNAT, link-local or unique-local address literal, or a name ending `.local`. A plain network address never parses, and its message says bee joins a board on the network only by its `https://` join link. `HostAddress.ofPage(origin: String, key: String?): HostAddress` is `Browser`, for the page alone: the browser checks its own TLS. `socket()` carries the key and not the pin.
  - `Invitation.Open(val name: String?, val addresses: () -> List<String>, val tls: HostTlsIdentity?)`: with `tls`, links are `https` with its pin, at only those of `addresses()` the leaf names, and at `name` only when the leaf carries it; without, today's plain links. `InviteLinks.named: String?`, null when the leaf names no `.local` name.

- [ ] **Step 1: Write the failing tests:**
  - `HostAddressTest.aNetworkHttpsAddressWithNoPinDoesNotParse` (`https://192.168.1.20:8233/?k=abc`, Review Focus 2), `aLocalNameWithNoPinDoesNotParse` (`https://alice.local:8233/?k=abc`), `aPlainNetworkAddressDoesNotParse` (`http://192.168.1.20:8233/?k=abc`, its message names `https://`; Review Focus 5), `aLoopbackAddressNeedsNoPin`, `aPinnedLinkParsesToPinned`, `aMalformedPinDoesNotParse` (`ca=short`), `aPublicUrlIsPublic` (`https://bee.tractat.us/`), `aPinnedAddressDialsWithItsKeyAlone`, `aPageAddressTrustsItsBrowser` (`ofPage("http://192.168.1.20:8233", "k")`).
  - `InviteEndpointTest.aLanJoinLinkIsHttpsWithItsPin`, `aLinkOffersOnlyAddressesTheServedLeafNames` (Review Focus 1: `addresses()` answers `192.168.1.20` and `10.0.0.7`, the leaf names only the first, and only the first is linked), `aLeafWithNoLocalNameHasNoNamedLink`, `anUnencryptedHostsLinkIsPlainAndUnpinned`.
  - `QrCodeTest.aJoinLinkWithItsPinFits`: `https://192.168.100.200:8233/?k=<43 chars>&ca=<43 chars>` encodes.
  - `InvitePaneTest.aLinkWithNoNameShowsTheNumericAlone`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-core:allTests :bee-host:test :bee-web:wasmJsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** No `HostAddress` for a network address exists without `Pinned`, except the page's own: that's invariant 4's enforcer. An address the host has now that its served leaf lacks is left out of the links and logged once, saying a restart serves it, behind `TODO(kuilt#4228)`.
- [ ] **Step 4:** `timeout 600 ./gradlew check`, then check by hand that `bin/bee-up --local --unencrypted` exits 2 naming both flags. Expected: PASS, and the refusal.
- [ ] **Step 5:** `transport.md`: slice 3 moves to § Current design; invariant 4's enforcer names `HostAddress`; the `inviteEndpoint`, host `main` and `bin/bee-up` rows go. Commit "Join links carry the host's CA pin (#163)".

### Task B4: The bridge pins the host's CA

**Files:**
- Modify: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/PeerHttp.kt` (`peerHttpClient` takes a `HostTrust`; `pinRefusal`)
- Modify: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/Main.kt`, `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/HttpBridges.kt` (`HostTrust.Loopback`), `bee-companion/src/main/kotlin/us/tractat/bee/companion/Main.kt`
- Modify: `bin/bee-join` (passes the whole link through; its probe)
- Modify: `docs/architecture/transport.md`
- Test: `bee-mcp/src/test/kotlin/us/tractat/bee/mcp/PinnedDialTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/BridgeJoinLinkTest.kt`

**Interfaces:**
- Consumes: B3's `HostTrust` and `HostAddress.trust`; kuilt's `caPinningTrustManager` and `CaPin.parse`.
- Produces: `fun peerHttpClient(trust: HostTrust, pingInterval: Duration = PEER_PING_INTERVAL, clock: Clock = Clock.System): HttpClient`. CIO, with `engine { https { trustManager = caPinningTrustManager(CaPin.parse(pin), clock) } }` for `Pinned`, the platform's trust for `Public`, plain for `Loopback`; `Browser` throws `IllegalArgumentException`, since a bridge never dials a page's address. `fun pinRefusal(failure: Throwable): String?`: "The host's certificate isn't from the CA this link's ca= names: ask the board's owner for a fresh join link." when kuilt's pin check is in the failure's causes, else null.

- [ ] **Step 1: Write the failing tests:**
  - `PinnedDialTest.theBridgeReadsABoardWhosePinMatches`: a Netty server in the test with `hostTlsConnector(identity, "127.0.0.1", 0)` and kuilt's own minted identity, serving `/board-id`; `askBoardId` through `peerHttpClient(HostTrust.Pinned(identity.caPin.encoded))` reads it.
  - `PinnedDialTest.aWrongPinRefusesTheHost` (Review Focus 2): another CA's pin; the dial fails, `pinRefusal` gives the sentence above, and no plain request was made.
  - `PinnedDialTest.aLeafFromAnotherCaIsRefused`: the server serves a leaf of CA X beside CA Y's certificate, the client pins Y.
  - `PinnedDialTest.aBridgeNeverTrustsAsABrowser`: `peerHttpClient(HostTrust.Browser)` throws.
  - `BridgeJoinLinkTest.aBridgeJoinsALanHostOverTlsByItsJoinLink`: a B2 `--lan` host; a bridge given its `https://<lan address>:<p>/?k=…&ca=…` link syncs the board and commits a claim.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-mcp:test --tests 'us.tractat.bee.mcp.PinnedDialTest' :bee-host:test --tests 'us.tractat.bee.host.BridgeJoinLinkTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The bridge and the companion log a first dial's failure through `pinRefusal`, then through `HostAddress.describe`. `DEFAULT_HOST` and `HttpBridges`' loopback dial stay `ws://127.0.0.1`. `bin/bee-join` refuses a plain `http://` link off loopback, saying the board is unencrypted and bee's bridge joins only an `https://` link; its reachability probe for an `https://` link is `curl --insecure` on `/board-id` alone, which carries no key and no board, with a comment saying the bridge's pin and the browser check trust, not the probe.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** `transport.md`: slice 4 moves to § Current design; the `bin/bee-join` row goes. Commit "The bridge pins the host's CA from its join link (#163)".

### Task B5: A teammate's Claude joins by the bridge

**Files:**
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BringYourClaude.kt` (`McpCommand`), `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt` (reads the pin off loopback)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt` (`mountEndpoints`: `GET /ca-pin`, open, on a TLS listener only)
- Modify: `docs/architecture/transport.md`
- Test: `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/McpCommandTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/ListenerTest.kt`, `e2e/bring-your-claude.spec.mjs`

**Interfaces:**
- Consumes: B3's join link form; B4's pinning bridge.
- Produces: `GET /ca-pin` answers the CA's `pin.encoded` as `text/plain`, `no-store`, on a TLS arrival only; 404 on loopback and on a hosted board. The page fetches it over the TLS connection its browser already trusts. `McpCommand.Bridge(joinLink: String, viewer: Viewer)`, offered to a keyed page on an `https://` LAN origin: `line` is `claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user bee --env BEE_HOST='<origin>/?k=<key>&ca=<pin>' --env BEE_SESSION_NAME='<name>' -- bee-mcp`, the brew-installed bridge (#148), and `codexLine` is `codex mcp add bee --env BEE_HOST=… --env BEE_SESSION_NAME=… -- bee-mcp`, each value one single-quoted shell word. No `--transport http` line is offered there. On loopback, on a hosted board, and on an `--unencrypted` LAN page, `McpCommand.of` answers as today.

- [ ] **Step 1: Write the failing tests:** `McpCommandTest.offLoopbackTheLineIsTheBridge` (the line holds the key, the pin and `-- bee-mcp`, and no `--transport http`), `onLoopbackTheLineIsUnchanged`, `onAHostedBoardTheLineIsUnchanged`, `anUnencryptedPageKeepsTheHttpLine`, `aNameWithAQuoteStaysOneWord`; `ListenerTest.theCaPinIsServedOnTlsAlone`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-web:wasmJsTest :bee-host:test --tests 'us.tractat.bee.host.ListenerTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The plugin's `board_url` stays loopback-only, until #145's `bee_join(link)`.
- [ ] **Step 4:** `timeout 600 ./gradlew check`, then `cd e2e && timeout 600 npx playwright test bring-your-claude.spec.mjs`. Expected: PASS.
- [ ] **Step 5:** `transport.md`: slice 5 moves to § Current design, with the `/ca-pin` route; the `McpCommand` row goes. Commit "Off loopback, a teammate's Claude joins by the bridge (#163)".

### Task B6: A browser trusts the host once, from a page the host serves

**Files:**
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/TrustPage.kt`
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt` (`mountEndpoints`: open routes)
- Modify: `docs/architecture/transport.md`
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/TrustPageTest.kt`

**Interfaces:**
- Consumes: B1's identity: `authority.certificate.encoded` (DER) and `authority.certificatePem()`. Building the profile's plist puts those bytes in a template; it reads and builds no certificate.
- Produces: open routes, on a TLS arrival only: `GET /ca.crt` (DER, `application/x-x509-ca-cert`), `GET /ca.mobileconfig` (an Apple configuration profile whose one `com.apple.security.root` payload holds the DER, `application/x-apple-aspen-config`), and `GET /trust`, a short page with the one download for the visiting platform, by User-Agent, and its steps from `transport.md`'s client table, then a link on to the board. None is served on loopback, under `--unencrypted` or on a hosted board.

- [ ] **Step 1: Write the failing tests:** `TrustPageTest.theCaDownloadIsTheHostsCa` (the body equals `authority.certificate.encoded`), `theProfileHoldsTheCa`, `anIphoneIsOfferedTheProfile`, `anAndroidPhoneIsOfferedTheCertificate`, `aMacIsOfferedTheCertificate`, `noTrustRouteOnLoopbackUnencryptedOrHosted`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.TrustPageTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The routes carry no key and no board state, like the page's own files.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** `transport.md`: slice 6 moves to § Current design, with what G5 found on each device. Open the PR as needing real-iPhone and Android validation (G5): Iain installs the profile on an iPhone, the certificate on an Android phone and a Mac, opens the board from the join link on each, and checks the name constraint is honoured. Commit "A browser trusts a --lan host once, from its trust page (#163)".

### Task B7: Docs and e2e teach the https:// links

**Files:**
- Modify: `docs/setup.md`, `docs/try-bee.md`, `docs/plugin.md`, `bin/bee-bundle` (help text)
- Modify: `e2e/playwright.config.mjs`, `e2e/host.mjs`, the LAN specs (`site-gate.spec.mjs`, `second-screen.spec.mjs`, `two-browsers.spec.mjs`, `invite.spec.mjs`, `bring-your-claude.spec.mjs`, and any other that starts the `--lan` host)
- Modify: `docs/architecture/transport.md` (invariants 3 and 4 hold; § Future's TLS section is gone into § Current design)
- Check, and leave alone if it starts no `--lan` host: `.github/workflows/brew-release.yml`'s smoke test, which is loopback

**Interfaces:**
- Consumes: B2 to B6.
- Produces: a TLS `--lan` e2e project beside the loopback one. Its browser context trusts the host's CA: `ignoreHTTPSErrors: false`, the CA from `/ca.crt` added to the context. The LAN specs run there, not under `--unencrypted`.

- [ ] **Step 1:** move the LAN specs to the TLS project and run `timeout 600 ./gradlew :bee-host:installDist && cd e2e && timeout 600 npx playwright test`. Expected: PASS on both projects.
- [ ] **Step 2:** rewrite the guides' links and steps; `--unencrypted` appears in no guide. Run `vale` over the changed docs with the repo's config. Expected: no errors.
- [ ] **Step 3:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 4:** commit "The guides and the LAN e2e specs use https:// (#163)". The PR closes #163 by hand (auto-close is off in tractat-us).

---

## Left out, and why

- **The board owner's passkey and retiring it on delete** (#302's third bullet): moved to #367, after the test.
- **Ephemeral guests** (#302's fourth bullet): moved to #367, after the test.
- **Stack C** (Claude tokens, #287; the bridge rules of spec §5; the page's toast line; `SurfaceMeta`'s input switch): deferred until tractat-us/kuilt#4195 (agent personas, kuilt phase 3) is planned, when Iain decides whether bee waits for it.
- **Serving a reissued leaf without a restart:** tractat-us/kuilt#4228, unslotted. bee re-signs at start only.
- **#282** (a LAN phone's claims link) needs no task: `pageClaims` opens one wherever there is a secure context, and B2 gives every LAN page one.
