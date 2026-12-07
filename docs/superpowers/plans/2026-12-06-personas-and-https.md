# Personas and HTTPS on the LAN Implementation Plan

> **For agentic workers:** execute task by task under `worktree-dispatch`, one fresh worker per task. Steps use checkbox (`- [ ]`) syntax for tracking. The invoking session may give one worker a whole stack (§ Dispatch), still one PR per task.

**Goal:** Every page acts as its person's kuilt persona and every actor it writes names that persona ([#302](https://github.com/tractat-us/bee/issues/302)), and every LAN page is a secure context, served over TLS from a CA the host mints ([#163](https://github.com/tractat-us/bee/pull/163)), so the two-person test has lasting personas on a LAN.

**Architecture:** Two independent stacks. Stack A puts kuilt personas phase 1 into bee: the host keeps the persona graphs it hears, `PeerIdentity` carries a person, claims links act as a chosen `ActAs`, the page acts as one persona minted into IndexedDB, and the gate reads a version 2 proof's persona. Stack B builds `docs/architecture/transport.md`'s seven slices: a name-constrained CA and leaf in the data dir, a sealed `Listener` serving TLS off loopback, join links carrying the CA pin, a bridge that pins, a trust page for browsers, and docs and e2e on TLS.

**Tech Stack:** Kotlin Multiplatform (JVM + wasmJs), JDK 25, kuilt `0.7.0-dev.2232` (kuilt commit `f3d5fb6a93`, protocol 17: `kuilt-identity` personas, `kuilt-session` `ActAs`, `kuilt-websocket` `HubPrincipal` and TLS helpers), Ktor 3.5.2 (Netty server, CIO client), kuilt's certificate minting from tractat-us/kuilt#3157 (spec §8 ruling 11), Playwright.

**Spec:** [`docs/superpowers/specs/2026-12-06-two-people-one-board-design.md`](../specs/2026-12-06-two-people-one-board-design.md) (tractat-us/bee#361), for stack A. Stack B builds `docs/architecture/transport.md` as PR #163 (branch `design/https-everywhere`) writes it; spec §8 ruling 1 makes it a prerequisite of the test.

## Global Constraints

- **Shell:** `source ~/.sdkman/bin/sdkman-init.sh && sdk use java 25.0.5.1+2-tem` first. Every `./gradlew` and `npx` command is fenced with `timeout 600`. The full gate is `timeout 600 ./gradlew check`.
- **kuilt:** consume by coordinates, pinned at `0.7.0-dev.2232`. Never fork, vendor or monkey-patch kuilt. A gap is a tractat-us/kuilt issue; a bee workaround sits behind a `TODO(kuilt#N)` comment naming it. Load the `kuilt-primitives` skill before hand-rolling identity, transport or storage.
- **Not in this plan yet: stack C.** Iain ruled on 2026-12-06 not to wait for kuilt phase 3 (spec §8 ruling 8): the host records the agent-to-person link. Stack C therefore follows A: Claude tokens minted by a page proving its persona (#287), the bridge rules (spec §5, rules 1–5), the page's toast line (§5) and `SurfaceMeta`'s input switch (§6). It gets its own `writing-plans` pass. A bridge, the companion and the host keep `ActAs.Device` (ruling 9); a bridge's token names its person.
- **Rulings not to reopen (spec §8):** HTTPS lands before the test (1); a press on another person's card is allowed (2); #285–#289 are rebuilt on persona passes, not built here (3); no roles before the test, #164 and #173 stay blocked (4); accidents only (5); shared cards take everyone's agents' edits (6); a stdio Claude carrying a token is accepted (7); the host records the link until phase 3 signs it (8); bridges act as their device (9); A6 follows the test (10); certificates come from kuilt (11); the owner's passkey and ephemeral guests follow the test (12).
- **Threat model:** accidents only. An actor stays declared by its writer; nothing here attests it (tractat-us/kuilt#3149).
- **No board-owner passkey** (spec §2): a LAN IP can't hold one. A page from the host's own machine is the board's owner, as today.
- **Transport (`transport.md`):** plain HTTP is loopback's alone; `--unencrypted` is the one escape hatch, never suggested by a guide, the join flow or a printed link, refused beside `--local` and on a hosted board. Hosted bee keeps the platform's certificate.
- **Product (`docs/architecture/product.md`):** nothing new is drawn on a card. The trust page is the only new page.
- **Conventions:** the project is **bee**, lowercase; a board is a 🐝board in prose. Test names have no `test` prefix; multi-assert tests use `assertAll()`. One PR per task. Never the word "chore". Never commit `next-plan.md` or `morning-report*.md`. A living doc changes in the PR whose behaviour it describes.
- **Stop rules, every task:** report after 3 failed red/green cycles on one step; report if the work needs a file outside the task's **Files**; report at any design call this plan doesn't make.

## Review Focus

1. **A snapshot from before personas.** Records, surfaces and orphan options written as `human:Iain` or `agent:Claude#1a2b3c4d` read back person-less and still render, claim and depart. Test: A2 `PeerIdentityTest.anIdentityFromBeforePersonasReadsPersonLess`.
2. **Two tabs opened at once on a fresh browser.** Both act as one persona, not two strangers. Test: A4 `PageDeviceTest.twoOpensAtOnceShareOnePersona`.
3. **A host restarted, or its persona store damaged.** A persona the claims room heard is still known after a restart. A store that doesn't read as a persona cache stops the boot with a message naming `personas/`, never opens empty, since that forgets every revocation heard. Tests: A1 `HostIdentityTest.personaGraphsOutliveARestart`, `aDamagedPersonaStoreStopsTheBoot`.
4. **The laptop changes networks.** Its leaf is re-signed under the same CA, so the pin in every join link and every browser's trust still hold. Test: B1 `HostTlsTest.aNewAddressReSignsTheLeafUnderTheSameCa`.
5. **A join link whose `ca=` is wrong, or missing.** The bridge refuses to dial and says the pin doesn't match. It never falls back to an unpinned or plain connection. Tests: B3 `HostAddressTest.aNetworkHttpsAddressWithNoPinDoesNotParse`, B4 `PinnedDialTest.aWrongPinRefusesTheHost`.

---

## Prerequisites (not worker tasks)

- **G1. kuilt `0.7.0-dev.2232`.** The PR on `build/kuilt-dev-2225` merged first, with kuilt's per-persona peer ids (kuilt#4188, #4191, #4202); [#369](https://github.com/tractat-us/bee/pull/369) then moved bee to protocol 17, which drops the version 1 device-proof wire (tractat-us/kuilt#4216). Both stacks branch from `main` after it.
- **G2. #163's design merges.** Rebase `design/https-everywhere` (it conflicts), and settle the loopback exception in its Settled entry by citing spec §8 ruling 1 ("HTTPS off loopback"). Iain approved merging it once rebased (2026-12-06). Stack B starts after.
- **G3. Quota.** Dispatch nothing before the weekly reset, Mon 2026-12-07 08:00 ET.
- **G4. For A6 only, after the test (spec §8 ruling 10):** tractat-us/kuilt#4223, asking that `ApplicationCall.deviceProof` return the first verdict when read twice on one call, or that the session-aware `KtorDeviceProof.principal` take a verdict the app's gate already reached. Today a second read is `Replayed`, so bee's `SocketGate` and kuilt's hub accept can't both read one proof.
- **G6. For stack B: tractat-us/kuilt#3157** lands in a kuilt dev build: its three items and gaps 1, 2 and 5 of its 2026-11-09 comment for B1; gaps 3 and 4 by B4 and B6. Iain ruled out the `bcpkix` stopgap (spec §8 ruling 11). B1's steps below were written for BouncyCastle; re-plan B1 against kuilt's API when it ships.
- **G5. Iain's hands:** name-constraint support on an iPhone, an Android phone and a Mac, before B6 (`transport.md` slice 1); real-iPhone and Android runs of B6.

## Dispatch

| Stack | Tasks, in order | Size | Worker |
|---|---|---|---|
| A, #302 | A1 → A2 → A3 → A4 → A5, then A6 after the test, once G4 answers | S, S, M, M, M, M | one, `isolation: "worktree"` |
| B, #163 (after G6) | B1 → B2 → B3 → B4 → B5 → B6 → B7 | M, L, M, M, S, M, M | one, `isolation: "worktree"` |

S is up to 20 worker-minutes, M up to 45, L up to 90. A1 and A2 don't depend on each other. The two stacks share no file except `gradle/libs.versions.toml` (B1 bumps kuilt for #3157) and `docs/architecture/access.md` (A1, A3, A4, A5 edit § Current design; B edits none of it). Each task is its own PR, stacked on the one before. A LAN page holds a lasting persona only once A4 and B2 have both landed.

---

## Stack A: bee adopts kuilt personas (#302)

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

Each task is a slice of `transport.md` § Future, by the same number, and moves that doc's text from Future into Current design as it lands. The three kuilt gaps are tractat-us/kuilt#3157 and its comment of 2026-11-09. bee waits for them in kuilt rather than working around them (spec §8 ruling 11, G6).

### Task B1: The host mints and keeps a CA and leaf

**Files:**
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/HostTls.kt`
- Modify: `gradle/libs.versions.toml`, `bee-host/build.gradle.kts` (`bcpkix-jdk18on`, newest stable at the time)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/BeeHost.kt` (open it for `Reach.Lan`)
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/HostTlsTest.kt`

**Interfaces:**
- Produces: `class HostTls` with `val ca: X509Certificate`, `val leaf: X509Certificate`, `val keyStore: KeyStore` (the leaf and its chain, for Netty), `val pin: CaPin`; `suspend fun open(dataDir: Path, addresses: Set<InetAddress>, hostName: String?, clock: () -> Instant): HostTls`. `@JvmInline value class CaPin(val value: String)`: the base64url, unpadded SHA-256 of the CA's SubjectPublicKeyInfo. Kept in `<dataDir>/tls/`, owner-only (0600 files, 0700 directory).

- [ ] **Step 1: Write the failing tests** in `HostTlsTest`:
  - `theCaIsNameConstrainedToALan`: the CA is ECDSA P-256, has `keyCertSign` and a NameConstraints extension permitting exactly DNS `localhost` and `.local`, and IP `127.0.0.0/8`, `::1/128`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` and `fc00::/7`.
  - `theLeafNamesEveryAddressAndLivesAtMost825Days`: SANs hold `localhost`, `127.0.0.1`, `::1`, the given `.local` name and each given address; `notAfter - notBefore <= 825 days`; it chains to `ca`.
  - `theIdentityOutlivesARestart`: a second `open` with the same addresses gives the same `pin` and the same leaf.
  - `aNewAddressReSignsTheLeafUnderTheSameCa` (Review Focus 4): open with `{192.168.1.20}`, then `{10.0.0.5}`: the same `pin` and leaf key, a new leaf naming `10.0.0.5`.
  - `theKeysAreOwnerOnly`: POSIX permissions on `tls/` and its key files.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.HostTlsTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** with BouncyCastle's `X509v3CertificateBuilder`, with SKI and AKI on both certificates. The leaf is re-signed when its SANs change, and when under 30 days remain.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** commit "A --lan host mints a CA and a leaf it keeps (#163)". Before B6, Iain runs G5's name-constraint check on three devices.

### Task B2: The host serves TLS off loopback

**Files:**
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/Listener.kt`
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/HostConfig.kt` (`--unencrypted`)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/BeeHost.kt` (`start`: one connector per listener)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SiteGate.kt` (`SiteRule.refusal`: the listener's scheme, and its default port)
- Modify: `e2e/playwright.config.mjs`, `e2e/host.mjs` (start the LAN host `--lan --unencrypted` until B7)
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/ListenerTest.kt`, `HostConfigTest.kt`, `SiteRuleTest.kt`, `LanKeyGateTest.kt`

**Interfaces:**
- Consumes: B1's `HostTls`.
- Produces: `sealed interface Listener { val scheme: String }` with `Loopback` (no identity, binds a loopback address alone), `Network(val tls: HostTls)`, and `Unencrypted(val consent: UnencryptedConsent)`. `UnencryptedConsent`'s constructor is private to `HostConfig.kt`, so only `--unencrypted`'s parse makes one. `HostConfig.listeners: List<Listener>`.

- [ ] **Step 1: Prove the bind.** Write `ListenerTest.loopbackPlainAndLanTlsShareOnePort`: plain HTTP on `127.0.0.1:<p>` and TLS on a non-loopback address of the test machine, same port, both answer `GET /board-id`. Run it on macOS. If the OS won't bind both, use Netty's `OptionalSslHandler` on one socket and refuse plain from a non-loopback peer. Record which in `transport.md` (its slice 2 asks). If neither works in 2 cycles, stop and report.
- [ ] **Step 2: Write the failing tests:**
  - `ListenerTest.aPlainCallFromTheLanGetsNoBoard`: a plain `http://` call to the LAN address is refused or gets no board.
  - `HostConfigTest.unencryptedIsRefusedBesideLocal` and `unencryptedIsRefusedOnAHostedBoard`.
  - `HostConfigTest.lanAloneServesTlsOffLoopback`: `--lan` yields `[Loopback, Network]`.
  - `SiteRuleTest.aTlsListenerTakesAnHttpsOriginAndPort443AsDefault`.
- [ ] **Step 3:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.ListenerTest' --tests 'us.tractat.bee.host.HostConfigTest' --tests 'us.tractat.bee.host.SiteRuleTest'`. Expected: FAIL.
- [ ] **Step 4: Implement.** No plain connector on a network address can be built but through `Unencrypted`: that's invariant 3's enforcer. The host's log line and status say "unencrypted" under the flag.
- [ ] **Step 5:** `timeout 600 ./gradlew check`, then the e2e suite: `cd e2e && timeout 600 npx playwright test`. Expected: PASS, the LAN specs under `--unencrypted`.
- [ ] **Step 6:** commit "A --lan host serves TLS off loopback (#163)".

### Task B3: Join links carry the CA pin

**Files:**
- Modify: `bee-core/src/commonMain/kotlin/us/tractat/bee/core/HostAddress.kt`, `bee-core/src/commonMain/kotlin/us/tractat/bee/core/InviteLinks.kt` (`CA_PARAM`)
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/InviteEndpoint.kt`, `Main.kt` (the log line)
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Invite.kt`, `QrCode.kt` (a longer link may need a higher QR version)
- Modify: `bin/bee-up`
- Test: `bee-core/src/commonTest/kotlin/us/tractat/bee/core/HostAddressTest.kt`, `bee-host/src/test/kotlin/us/tractat/bee/host/InviteEndpointTest.kt`, `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/QrCodeTest.kt`

**Interfaces:**
- Consumes: B1's `CaPin`, whose `value` bee-host writes into links (bee-core can't see bee-host, so bee-core carries the pin as a `String`).
- Produces: `sealed interface HostTrust { data class Pinned(val pin: String); data object Loopback; data object Public }` and `HostAddress.trust: HostTrust`. `InviteLinks.CA_PARAM = "ca"`. A join link is `https://<addr>:<port>/?k=<key>&ca=<pin>`.

- [ ] **Step 1: Write the failing tests:**
  - `HostAddressTest.aNetworkHttpsAddressWithNoPinDoesNotParse` (Review Focus 5), `aPlainNetworkAddressDoesNotParse`, `aLoopbackAddressNeedsNoPin`, `aPinnedLinkParsesToPinned`, `aPublicUrlIsPublic`.
  - `InviteEndpointTest.aLanJoinLinkIsHttpsWithItsPin`.
  - `QrCodeTest.aJoinLinkWithItsPinFits`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-core:allTests :bee-host:test :bee-web:wasmJsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** No `HostAddress` for a network address exists without `Pinned`: that's invariant 4's enforcer. `bin/bee-up` scrapes and prints the `https://…&ca=…` links.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** commit "Join links carry the host's CA pin (#163)".

### Task B4: The bridge pins the host's CA

**Files:**
- Create: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/PinnedTrust.kt`
- Modify: `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/PeerHttp.kt` (`peerHttpClient` takes a `HostTrust`), `bee-mcp/src/main/kotlin/us/tractat/bee/mcp/Main.kt`
- Modify: `bin/bee-join` (passes the whole link through)
- Test: `bee-mcp/src/test/kotlin/us/tractat/bee/mcp/PinnedDialTest.kt`

**Interfaces:**
- Consumes: B3's `HostTrust.Pinned`, B1's `HostTls` (a test host).
- Produces: `fun pinnedTrustManager(pin: String): X509TrustManager`: it accepts a chain whose root's SPKI hashes to `pin`, checks the chain's signatures and dates, and refuses everything else. `fun peerHttpClient(trust: HostTrust, pingInterval: Duration = PEER_PING_INTERVAL): HttpClient`, CIO, with that trust manager for `Pinned`.

- [ ] **Step 1: Write the failing tests:**
  - `PinnedDialTest.theBridgeJoinsAHostWhosePinMatches`: a B2 host on a non-loopback address with `--lan`; a bridge with that join link reads the board.
  - `PinnedDialTest.aWrongPinRefusesTheHost` (Review Focus 5): the error says the host's certificate doesn't match the link's `ca=`, and nothing is dialled in plain.
  - `PinnedDialTest.aLeafFromAnotherCaIsRefused`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-mcp:test --tests 'us.tractat.bee.mcp.PinnedDialTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** `DEFAULT_HOST` and `HttpBridges`' loopback dial stay `ws://127.0.0.1`.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** commit "The bridge pins the host's CA from its join link (#163)".

### Task B5: A teammate's Claude joins by the bridge

**Files:**
- Modify: `bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BringYourClaude.kt` (`McpCommand`)
- Test: `bee-web/src/wasmJsTest/kotlin/us/tractat/bee/web/McpCommandTest.kt`, `e2e/bring-your-claude.spec.mjs`

**Interfaces:**
- Consumes: B3's join link form.
- Produces: off loopback, "A Claude" offers the stdio bridge line, `claude mcp add bee -- bee-mcp` with `BEE_HOST` set to the page's join link and its `ca=`, and no `--transport http` line. On loopback and on a hosted board it is unchanged.

- [ ] **Step 1: Write the failing tests:** `McpCommandTest.offLoopbackTheLineIsTheBridge`, `onLoopbackTheLineIsUnchanged`, `onAHostedBoardTheLineIsUnchanged`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-web:wasmJsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** The plugin's `board_url` stays loopback-only.
- [ ] **Step 4:** `timeout 600 ./gradlew check`, then `cd e2e && timeout 600 npx playwright test bring-your-claude.spec.mjs`. Expected: PASS.
- [ ] **Step 5:** commit "Off loopback, a teammate's Claude joins by the bridge (#163)".

### Task B6: A browser trusts the host once, from a page the host serves

**Files:**
- Create: `bee-host/src/main/kotlin/us/tractat/bee/host/TrustPage.kt`
- Modify: `bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt` (`mountEndpoints`: open routes)
- Test: `bee-host/src/test/kotlin/us/tractat/bee/host/TrustPageTest.kt`

**Interfaces:**
- Consumes: B1's `HostTls.ca`.
- Produces: open routes `GET /ca.crt` (DER, `application/x-x509-ca-cert`), `GET /ca.mobileconfig` (an Apple configuration profile holding the CA), and `GET /trust`, a short page with the one download for the visiting platform, by User-Agent, and its steps from `transport.md`'s client table, then a link on to the board. None of them is served on loopback or on a hosted board.

- [ ] **Step 1: Write the failing tests:** `TrustPageTest.theCaDownloadIsTheHostsCa`, `theProfileHoldsTheCa`, `anIphoneIsOfferedTheProfile`, `aMacIsOfferedTheCertificate`, `noTrustRouteOnLoopbackOrHosted`.
- [ ] **Step 2:** `timeout 600 ./gradlew :bee-host:test --tests 'us.tractat.bee.host.TrustPageTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The routes carry no key and no board state, like the page's own files.
- [ ] **Step 4:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 5:** open the PR as needing real-iPhone and Android validation (G5): Iain installs the profile on an iPhone and the certificate on an Android phone, then opens the board from the join link. Commit "A browser trusts a --lan host once, from its trust page (#163)".

### Task B7: Docs and e2e teach the https:// links

**Files:**
- Modify: `docs/setup.md`, `docs/try-bee.md`, `docs/plugin.md`, `bin/bee-bundle` (help text), `bin/bee-up` (drops the plain-HTTP warning)
- Modify: `e2e/playwright.config.mjs`, `e2e/host.mjs`, the LAN specs (`site-gate.spec.mjs`, `second-screen.spec.mjs`, `two-browsers.spec.mjs`, `invite.spec.mjs`, `bring-your-claude.spec.mjs`, and any other that starts the `--lan` host)
- Modify: `docs/architecture/transport.md` (invariants 3 and 4 hold; Future becomes Current design)

**Interfaces:**
- Consumes: B2 to B6.
- Produces: a TLS `--lan` e2e project beside the loopback one, whose browser context trusts the host's CA (`ignoreHTTPSErrors: false`, the CA added to the context); the LAN specs run there, not under `--unencrypted`.

- [ ] **Step 1:** move the LAN specs to the TLS project and run `cd e2e && timeout 600 npx playwright test`. Expected: PASS on both projects.
- [ ] **Step 2:** rewrite the guides' links and steps; `--unencrypted` appears in no guide. Run `vale` over the changed docs with the repo's config. Expected: no errors.
- [ ] **Step 3:** `timeout 600 ./gradlew check`. Expected: PASS.
- [ ] **Step 4:** commit "The guides and the LAN e2e specs use https:// (#163)". The PR closes #163 by hand (auto-close is off in tractat-us).

---

## Left out, and why

- **The board owner's passkey and retiring it on delete** (#302's third bullet): moved to #367, after the test.
- **Ephemeral guests** (#302's fourth bullet): moved to #367, after the test.
- **Bridges, the companion and HTTP sessions acting as personas:** agent personas are kuilt phase 3 (tractat-us/kuilt#4195). Until then a bridge acts as its device and its token names its person (spec §8 ruling 9), which stack C builds.
- **#282** (a LAN phone's claims link) needs no task: `pageClaims` opens one wherever there is a secure context, and B2 gives every LAN page one.
