# Access

Truth for who may write to a 🐝board and who can take that away: the keys a host holds, how a
device gets one, and what a key lets its holder do. A rule here binds the host's gate, pairing,
invites, the MCP bridges and any page control that changes who is on the board.

Its invariants and current design are what holds on `main` today. They were first written for
[#173](https://github.com/tractat-us/bee/pull/173) and checked again against the code for this
seed. The kept HTTP sessions of [#159](https://github.com/tractat-us/bee/pull/159) are added.

## Invariants

1.  **A key admits only once the host has saved its hash, or holds it from memory, and today it
    stops admitting only at a boot.** The one exception is a device key whose save fails: it is
    logged and admits until the next boot. The join link's key is kept as it is, since the host prints
    the link on every start. A device's key, paired by code or given by an invite, is kept as its
    SHA-256. The hosted owner key and the host's own bridge key are held in memory and never
    saved. `--new-link` and `--forget-devices` are the only revokes, and `--forget-devices` forgets
    every invite too. Enforcer: `HostKeys`, whose constructor is private, so `boot` and `add` are
    the only ways a key gets in ([`HostKeys.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/HostKeys.kt),
    `HostKeysTest`; `InvitesTest`'s `forgettingDevicesForgetsInvitesToo`).
2.  **Every board, claims and MCP call passes the key gate before its handler runs.** It must
    prove a key the host has given a good pass, hold a key the host admits in its `?k=`, or come
    from loopback on a local or LAN board. On a hosted board loopback grants nothing. The gate's
    verdict is an `Admitted`, and only the gate builds one. Enforcer: `SocketGate`, installed by
    `mountEndpoints` on the route nodes kuilt's own `webSocket(path)` made, whose unconfigured rule
    refuses every call ([`SocketGate.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/SocketGate.kt),
    `LanKeyGateTest`, `KeyedGateTest`); `AdmittedBuildersTest` reads every production class for
    another builder.
3.  **Any admitted person may admit a device, and only a person (Iain, [#145](https://github.com/tractat-us/bee/issues/145)
    and spec [§5.7](../superpowers/specs/2026-11-06-bee-design.md#57-letting-a-second-screen-in-iain)).**
    By code, the person check reads the kind a record declares, so it stops a well-behaved agent
    only ([#64](https://github.com/tractat-us/bee/issues/64)). Enforcer: `Pairing.attempt`'s
    `Attempt.NotHuman` ([`Pairing.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Pairing.kt),
    `PairingTest`). By invite, on a hosted board, `POST /invite` takes any key the host admits and
    can't tell a person's page from an agent holding the same key. That agents don't mint rests on
    no bridge offering an invite tool: `review`.
4.  **The board carries no key.** A code a person types reaches the host inside an admit record,
    and the host checks it against its own memory. No key, hash or code is ever written to the
    board. Enforcer: `DeviceKey` and `KeyHash` live in bee-host, which bee-core, and so
    `BoardState`, can't depend on; `JoinRequestSurfaceTest` for the code.
5.  **An invite's secret is kept nowhere but the link.** The host keeps its SHA-256, the hash of
    the key that minted it, when it lapses and how many devices it admitted, in `invites` beside
    `keys` in the data dir. The secret appears only in the mint's answer, never in a log, a file or
    on the board, and a redemption's use is saved before its key is given. Its counts are
    [`product.md`](product.md) invariant 3. Enforcer: `Invites`, whose constructor is private, so
    `boot` is the only way invites load ([`Invites.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Invites.kt),
    `InvitesTest`); `HostedInviteTest`'s `theSecretAppearsInNoLogAndInNoAnswerButTheMint`.
6.  **An HTTP MCP session comes back from a host restart as itself only on a key that isn't the
    join link's, or on no key from the host's own machine, under a name someone chose (Iain, [#159](https://github.com/tractat-us/bee/pull/159)).**
    The join link's key never resumes, whatever the name, since everyone holding the link holds
    it. A paired device's key qualifies, and so does the hosted owner key, though every one of the
    owner's tabs and machines may hold it. Each kept identity goes to at most one session, and two kept sessions under one name and
    key go to neither. A session resumes by its name and its caller's key alone, and a name no
    longer says its tool, so one person's Claude and Codex under one name on one key can resume
    each other's kept identity; kuilt personas ([#302](https://github.com/tractat-us/bee/issues/302))
    are expected to tell them apart (Iain, 2026-12-04). Enforcer: `HttpBridges.resumable` and `KeptIdentities`
    ([`KeptSessions.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/KeptSessions.kt),
    `SessionNameTest`, `KeptIdentitiesTest`, `McpHttpRestartTest`'s
    `onlyAPairedDevicesOwnKeyComesBackAsItselfNeverTheJoinLinks`). A `Keyed` call never resumes,
    from loopback or not (§ Current design). After `--forget-devices`, a kept session still comes
    back only if its key still admits: no key, or a key held in memory, which on a hosted board is
    the owner key. Every other kept session ends at the first check. A session kept on an owner
    key rotated since is on a key that admits no more, so it ends too (Iain, 2026-12-04: "keep my
    Claude as the same participant"). Enforcer: `BeeHost.start` compares each kept session's key
    hash with this boot's held keys' (`PublicMcpTest`'s
    `theOwnersClaudeComesBackAsItselfAfterForgetDevices` and
    `aSessionKeptOnARotatedAwayOwnerKeyEndsAfterForgetDevices`, `McpHttpRestartTest`'s
    `forgettingDevicesRetiresTheSessionsKeptUnderTheirKeys`).

## Current design

**On a local or LAN board, three ways on with a key or none**, beside the device proof below.

- **Loopback is the owner.** A call from the host's own machine needs no key, and only it gets the
  join link to hand out ([`InviteEndpoint.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/InviteEndpoint.kt)).
  Every process on that machine counts, agents included, since the host can't tell a person's
  browser from a local process (spec §5.7).
- **The join link's key admits whoever holds it.** Everyone who came by the link, and every bridge
  on another machine started with it, shares that one key.
- **A paired device has its own key.** A keyless device shows a six-digit code, a person on the
  board types it into the join request and presses Admit, and the host mints the key
  ([`JoinRequestSurface.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/JoinRequestSurface.kt)).
  The page keeps it in its tab's `sessionStorage`, so a new tab pairs again.

**On a hosted board, loopback grants nothing and the join link's key admits no one** (`JoinLink.Off`,
[`HostKeys.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/HostKeys.kt)). Three other ways on:

- **The owner key.** The host holds it from `BEE_OWNER_KEY`, in memory and never saved, and its
  holder opens the board with it ([`OwnerKey.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/OwnerKey.kt)).
- **An invite.** Any admitted page may mint one, `https://<public>/#i=<secret>`, which admits
  whoever opens it with nobody on the board to let them in
  ([`Invites.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Invites.kt), [#215](https://github.com/tractat-us/bee/issues/215)).
  The joiner types a name, and the page trades the secret for a device key of its own, added as a
  paired key is (`HostKeys.add`). Its limits are [`product.md`](product.md) invariant 3.
- **A code, while someone is there to admit it.** As on a LAN board, but a device asking while
  nobody who can admit it is attached is refused at once ([`product.md`](product.md) invariant 2).

**On either board, a device may instead prove a key the host gave a pass**, on kuilt's device
proof (tractat-us/kuilt#3749). It fetches a nonce from `/kuilt-nonce`, which needs no key, and
dials with a `kuilt/device-proof` over it and its pass in the query. The gate spends the nonce and
lets the call on as `Keyed` when `GrantTrust` over the host's own key and revocations finds the
pass `Valid` ([`DeviceProofs.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/DeviceProofs.kt)).
Only an `AnyRoomOfIssuer` pass covers the gate: a claims room's `ThisRoom` pass doesn't. Each call
gets its own kuilt `DeviceProofGate`, made out to the origin the site gate found for it, since the
host learns its port and LAN address only per call; bee serves the nonce route itself for the same
reason (tractat-us/kuilt#3915). Since protocol 17 a device proof is version 2, naming no persona
when a device proves itself; the gate reads a version 1 proof as `Malformed`. Nothing issues such a pass yet: pages redeem
and trade for one in [#285](https://github.com/tractat-us/bee/issues/285) and
[#286](https://github.com/tractat-us/bee/issues/286).

**The gate's verdict is an `Admitted`, one of four**, which it puts on every call it lets through
([`Admitted.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/Admitted.kt)). It takes the first
that fits: `Keyed`, then a key in `?k=` (`JoinLink` for the join link's, `Token` for any other: a
paired device's, the owner key or the host's `bridgeKey`, on every path), then `Local`. A key
decides before loopback does, so the join link's key on the host's own machine is still
`JoinLink`. A proof that fails isn't refused on its own: the call may still come on another way.
A call that comes on no way is refused saying why its proof or pass fell short, by kuilt's reason
(a revoked, expired or another host's pass, a used or lapsed nonce), and names no key. A proof
that failed takes kuilt's `refusalStatus`: 400 for one that can't be read, 401 for the rest, and
503 for `Overloaded`, the host's spent nonces full, which means back off, not no, with a
`Retry-After` of the nonces' lifetime. A proven key whose pass isn't good, like a call with no
key, gets a 403 ([#305](https://github.com/tractat-us/bee/issues/305)).
A version 2 proof may name a persona ([#302](https://github.com/tractat-us/bee/issues/302)): the
gate judges it against the persona graphs the host already holds, since a link's graph only comes
after the upgrade. A persona the host has heard of, whose graph holds the key, comes on as
`Keyed` naming that persona; one it hasn't is refused there and falls through to the other ways
(`KeyedGateTest`). Nothing issues a persona pass yet, so no page comes on this way until
[#285](https://github.com/tractat-us/bee/issues/285)–[#289](https://github.com/tractat-us/bee/issues/289)
are rebuilt on persona passes.
`HttpBridges.resumable` matches the verdict exhaustively; a `Keyed` session doesn't resume, since
it shows no `?k=` to keep it under.

**The way off is a restart.** `--forget-devices` cuts off every key at once, the join link's
included, and forgets every invite. It also moves the host's own key, `identity/`, aside, so
every pass that key signed is `UntrustedIssuer`, and then its revocations, `revocations/`, and
the persona graphs it heard, `personas/`, the same way: a forget is a clean slate, so a device revoked before it pairs again after it (Iain,
2026-12-02, [#308](https://github.com/tractat-us/bee/issues/308)). `--new-link` cuts off the
link alone, and keeps invites and the host's key. The owner key isn't in the file, so neither
touches it, and a Claude kept on it comes back as itself after a forget, as a keyless one on the
host's own machine does (invariant 6). A live socket isn't closed by anything else.

**A Claude on HTTP holds the URL its person copied, and the key in it.** Join's "A Claude"
line carries the tab's own key ([`BringYourClaude.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BringYourClaude.kt)),
so a Claude's key is its person's. The host runs a bridge per session, which dials the board on
loopback with the host's own `bridgeKey`. It keeps each resumable session's identities in
`http-sessions.json` under the SHA-256 of its `?k=` (invariant 6).

**The claims socket is a kuilt room; the board socket isn't.** Claims run on a `KtorRoomHost`,
which makes each accepted connection a two-peer room of its own, under a `serverCluster`
([`ClaimsVoter.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/ClaimsVoter.kt)). The board
is a `KtorConnectionSource` feeding a `hostedOverlay` hub ([`BoardRelay.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/BoardRelay.kt)),
which runs no admission of its own. Both sit behind the same key gate. On kuilt `0.7.0-dev.2232`, with
key-bound admission since [#280](https://github.com/tractat-us/bee/pull/280), a claims link acting
as its device proves its device's own key and names its node as its device id, and the room's policy is
`BeePolicy`, so the gate alone decides. A claims link acts as what its opener passes
(`ClaimsLink.open`'s `actAs`, [#302](https://github.com/tractat-us/bee/issues/302)). A persona
link proves that persona's key and is admitted as it (`ClaimsPassTest`). The page acts as its
person's persona, minted once per browser into `bee-personas` with its key in the origin's
`DeviceKeyStore.platform("bee")` ([`PageDevice.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/PageDevice.kt),
`PageDeviceTest`). Every bridge and the companion pass `ActAs.Device` until agents have personas
of their own (tractat-us/kuilt#4195), and the host's end acts as its device. Since
[#291](https://github.com/tractat-us/bee/issues/291) a device's key is this
machine's `DeviceKeyStore.platform("bee", ~/.bee/device)` for a stdio bridge or the companion
([`MachineDevice.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/MachineDevice.kt),
`MachineDeviceKeyTest`). An HTTP bridge proves a key of its session's own, held in memory, until
[#287](https://github.com/tractat-us/bee/issues/287). Each link leaves its device's store one more
pass, which nothing removes yet (tractat-us/kuilt#4044). `BeePolicy` answers bee's own
`NewcomerTerms`, which has no reach, so each newcomer's pass is `ThisRoom` and dies with its
connection ([`BeePolicy.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/BeePolicy.kt),
`BeePolicyTest`, [#283](https://github.com/tractat-us/bee/issues/283)). The host's own key, which
signs the room's passes, is `DeviceKeyStore.platform("identity", dataDir)`, and its
`RevocationList` is kept in `revocations/` beside it, so both outlive a restart
([`HostIdentity.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/HostIdentity.kt),
[#290](https://github.com/tractat-us/bee/issues/290)). The persona graphs the gate and the room
hear are kept in `personas/` beside them, since a graph carries its person's own revocations; a
store there that doesn't read as one stops the boot rather than open empty
([#302](https://github.com/tractat-us/bee/issues/302), `HostIdentityTest`). Nothing revokes a key yet ([#164](https://github.com/tractat-us/bee/issues/164)). A page with no secure context, a LAN page over plain
HTTP, has no WebCrypto, so it holds no key and opens no claims link ([#282](https://github.com/tractat-us/bee/issues/282)).

**Who is who is declared, not known.** A person is the page's persona with a display name beside
it, `human:<name>@persona:z…`, the name from the page's `?name=` or the invite prompt, so two
people who type the same name are two people and every tab of one browser is one. A screen, and a
page with no secure context, names no persona. An agent's identity is still minted by its bridge
and names no person until tractat-us/kuilt#4195. Each peer posts its own presence to the board
([`Presence.kt`](../../bee-core/src/commonMain/kotlin/us/tractat/bee/core/Presence.kt)). The host
checks a key when a socket opens and never learns which identity a key carries. Nothing ties a
record's actor to the connection that wrote it (tractat-us/kuilt#3149).

## Future

### Device keys and passes

The first step of [#149](https://github.com/tractat-us/bee/issues/149), on kuilt's identity
library (tractat-us/kuilt#3159). It folds into [`setup.md`](../setup.md) and
[`deploy.md`](../deploy.md#getting-on-the-board) when it lands. It starts from bee on kuilt
`0.7.0-dev.2084`, where `KtorRoomHost` and `clusterClient` take a `DeviceKeyStore`, `clusterClient` takes a device id, and the claims
room takes a `HostAdmission` whose policy admits everyone the gate let through.

It lands in nine slices, in this order: [#290](https://github.com/tractat-us/bee/issues/290),
[#283](https://github.com/tractat-us/bee/issues/283), [#284](https://github.com/tractat-us/bee/issues/284), [#291](https://github.com/tractat-us/bee/issues/291),
[#285](https://github.com/tractat-us/bee/issues/285), [#286](https://github.com/tractat-us/bee/issues/286),
[#287](https://github.com/tractat-us/bee/issues/287), [#288](https://github.com/tractat-us/bee/issues/288)
and [#289](https://github.com/tractat-us/bee/issues/289). What kuilt lacks is
tractat-us/kuilt#3749 to tractat-us/kuilt#3752.

**The move.** Today a device's way back in is a secret it carries and shows, the key in its `?k=`.
After, it is a key it holds and never shows, a kuilt `DeviceKey`, and a **pass** the host signed
for that key, a kuilt `Grant`. A pass is useless without the key it names, so the host keeps no
secret of the device's at all: its own key, which signs every pass, and a `RevocationList`.

| bee today | after | why |
|---|---|---|
| A paired device's key, minted by `Pairing`, kept as a hash in `keys` | The device's own `DeviceKey` from `DeviceKeyStore.platform`, and one pass on it, issued when the code is admitted: scope `AnyRoomOfIssuer`, no expiry | A paired key admits until `--forget-devices` today, and so does a pass with no expiry. `AnyRoomOfIssuer` because `KtorRoomHost` mints a room per connection, so a `ThisRoom` pass never brings a device back |
| The pairing code and the join request surface | Stay bee's. The pairing request carries the device's `DidKey`; Admit answers a pass, not a key | Admission answers within its timeout; a person typing a code takes minutes. Who is trusted is the app's call (Decided 3 of [the kuilt identity spec](https://github.com/tractat-us/kuilt/blob/epic/3159/docs/superpowers/specs/2026-11-12-identity-key-bound-admission-design.md)) |
| An invite | Stays bee's: secret, counts and minter. Redeeming answers a pass for the redeemer's `DidKey`, and `mintedBy` becomes the minter's `DidKey` | Invite budgets are a kuilt non-goal |
| The owner key | Stays bee's ticket, from `BEE_OWNER_KEY`. The owner's page trades it once for a pass on its own key | It is how a hosted board's first device gets in |
| The join link's key | Stays bee's: a ticket the gate checks on every dial. Nothing is ever issued on it | Everyone holding the link holds it (below) |
| Loopback | Stays bee's: the gate admits a local caller, with no pass | It is a fact about the transport, not an identity |
| The host's in-memory `bridgeKey`, and `heldKeys` | Retire. The host's key is `DeviceKeyStore.platform("identity", dataDir)`: it signs every pass and is `KtorRoomHost`'s own | One key per device (Decided 5 of the kuilt identity spec) |
| `--forget-devices` | Moves `identity/` aside, so every pass is `UntrustedIssuer`, then `revocations/`, as well as what it does today. The owner key's kept Claude sessions still come back as themselves (invariant 6) | Losing the host key is the safe direction (kuilt-identity); with every old pass void, the list guards nothing ([#308](https://github.com/tractat-us/bee/issues/308)) |
| Revoking one device ([#164](https://github.com/tractat-us/bee/issues/164)) | `HostAdmission.revocations.revoke`, over `RevocationList.open` on `dataDir/revocations/` | One list, read by the gate and the claims room alike |
| The key in Join's "A Claude" line | A **Claude token**: a 256-bit bearer the page mints for its Claude, by proving its own key. The host keeps its hash and the `DidKey` that minted it | Claude Code holds only a URL, and a page's key can't leave the page. Stays bee's until #149's OAuth |
| Kept HTTP sessions, keyed by the hash of `?k=` | `KeptIdentities` stays bee's, keyed by the Claude token's hash. The host holds a `DeviceKey` per token, and each bridge dials with that key, holding no pass: each claims link of its is a newcomer, and revoking its key evicts it | kuilt keeps a device's key and passes, never an app's identities. A key per token makes each Claude its own device in the claims room, so #164 can evict it |
| Who is who | Stays bee's. `Member.key` gives the host a proven key per claims link | Attested authors are tractat-us/kuilt#3149 |

**The gate.** Every board, claims and MCP call shows the gate one or more of four things, the gate
takes the first that fits, and its verdict is a sealed `Admitted`, built only by the gate:

- `Local`: it came from loopback, on a board that isn't hosted.
- `JoinLink`: it holds the join link's key, on a LAN board.
- `Token`: it holds a bearer key the host admits that isn't the join link's: a Claude token, a
  legacy token, or the owner key. It admits every path, as such a key does today, since the gate
  can't tell a bridge's dial from a page's.
- `Keyed`: it proved a `DidKey`, and `GrantTrust(hostKey, revocations)` finds the pass it shows
  `Valid`.

A browser can't set a header on a WebSocket upgrade, so a proof rides in the query. The client
fetches a nonce, signs kuilt's `kuilt/device-proof` statement over it, its origin and its path,
and dials with the proof and its pass. The host spends each nonce once, within a minute. Landed
in [#284](https://github.com/tractat-us/bee/issues/284) on kuilt's own proof
(tractat-us/kuilt#3749), not over `signApp`, which refuses every `kuilt` context: see
§ Current design.

**The claims room.** A device back on a good `AnyRoomOfIssuer` pass is let in by kuilt without
the policy. A newcomer there (a loopback page, a device the join link let in, a bridge on a token)
is admitted by `BeePolicy` on `ThisRoom` terms. Each connection is its own room, so such a pass
dies with the connection. kuilt's admission request carries the link's principal
(tractat-us/kuilt#3750), but bee's claims room passes no `principalExtractor`, so it is always null.
Once bee attests the link, the policy refuses a newcomer whose proven key isn't the one the gate saw.

**Bee#159's ruling, kept whole.** Iain: "only a session on a paired device's own key, or with no
key on the host's own machine, under a name someone chose. The join link's key never resumes,
whatever the name, since everyone holding the link holds it." It now reads:

- A pass is issued **per paired device**, to that device's own key, when a person admits its
  code, an invite is redeemed or the owner key is traded. Nothing else issues one that outlives
  its link.
- The join link is **never granted**. A device the link let in holds no pass and gets in on the
  link each time, so `--new-link` still cuts off everyone on it. It mints no Claude token, and its
  Claude's URL carries the link, as today.
- A session resumes on a `Token` or a `Local` verdict, under a chosen name, and never on
  `JoinLink`. A token is minted by one device, so one device holds it.

**Where each key lives.**

| Who | Its key | Notes |
|---|---|---|
| The page (bee-web) | `DeviceKeyStore.platform("bee")`: a WebCrypto key the page can't export, in IndexedDB, with its pass | Every tab of the origin is one device, so a new tab no longer pairs again. Needs a secure context: loopback and hosted boards have one, a LAN page needs [#73](https://github.com/tractat-us/bee/issues/73) first |
| A stdio bridge or the companion | `DeviceKeyStore.platform("bee", ~/.bee/device)`, one key per machine, owner-only | Never under `~/.bee/host`, which is the host's. `BEE_HOST` carries a join link or a Claude token. `BEE_DEVICE_DIR` moves it, as the e2e suite does |
| An HTTP bridge | A key the host holds for its Claude token, in `dataDir/bridges/`. It holds no pass, since each claims link is a newcomer | The Claude itself holds the URL and nothing else. Until [#287](https://github.com/tractat-us/bee/issues/287), a key per session, in memory |
| The host | `DeviceKeyStore.platform("identity", dataDir)` | Moves with `--data-dir`, as the board does |

**Migration, from the code.** New state goes in new files: `KeyFile.load` refuses a line it
doesn't know, so one written into `keys` would stop an older host from booting.

- `keys`: the `join` line stays. Each `device <hash>` line is a SHA-256 of a 256-bit bearer, the
  same shape as a Claude token, so it carries over as a **legacy token**: it still admits as a
  `Token`, and a page holding one trades it for a pass on its first load. Trading
  doesn't spend it, since the same key may sit in that person's Claude config. Until pairing
  answers a pass ([#289](https://github.com/tractat-us/bee/issues/289)), a LAN board keeps adding
  `device` lines, since a LAN page can't hold a key before #73.
- Pages keep their key in their tab's `sessionStorage`, so a closed tab holds nothing to migrate.
  An open tab trades. Anything else pairs again, as a new tab does today.
- `http-sessions.json`: `caller` is the SHA-256 of `?k=`, which is the legacy token's hash, so
  each entry matches with no rewrite. Loopback entries are unchanged.
- `invites`: `mintedBy` holds key hashes. An invite lapses within a day and is forgotten a day
  later, so a host reads both forms for two days and converts none.
- `BEE_OWNER_KEY` is unchanged. The host's own key is made on the first boot that needs it.
  The owner key stays a `Token`, so a Claude added with it in `?k=` ([`deploy.md`](../deploy.md))
  keeps working when `heldKeys` retires, and its kept sessions still resume. A forget spares the
  sessions kept on `heldKeys` today, so the owner key must stay in that spared set when `heldKeys`
  retires, or the owner's Claude comes back new after each hosted restart.

**Typed rules this adds**, each landing with its slice:

- Only `Passes.issue(reason)` issues a pass that outlives its link. `PassReason` is sealed, with
  cases for an admitted code, a redemption, the owner key and a traded legacy key, and none for
  the join link or loopback.
- `BeePolicy` answers bee's own `NewcomerTerms`, which has no reach, so it can't issue an
  `AnyRoomOfIssuer` pass. Test: a loopback newcomer's pass is refused on a second connection.
- `HttpBridges.resumable` takes the gate's `Admitted` and its `when` is exhaustive, so a new way
  on can't resume until someone says whether it may. `JoinLink` returns false. `Admitted` lives in
  bee-mcp, where it replaced `PresentedKey`, since bee-host depends on bee-mcp. Kotlin can't stop
  another file building one, so `AdmittedBuildersTest` reads the bytecode of every module that
  can see it and finds only `SocketGate.kt` building one (landed in
  [#284](https://github.com/tractat-us/bee/issues/284)).
- A Claude token never reaches the board: `ClaudeToken` lives in bee-host, as bee's bearer
  `DeviceKey` does (invariant 4), and `KeptIdentities` keys on its hash.

## Settled — don't reopen

- **Granting the join link: issuing a pass to one key every holder of the link shares.** Everyone
  holding the link would hold the pass, and `--new-link` could no longer cut them off.
  (Iain, [#159](https://github.com/tractat-us/bee/pull/159); the kuilt identity spec's Decided 4)
- **The board on a kuilt room, so `HostAdmission` decides the board socket too.** The board is a
  `hostedOverlay` hub, and each `KtorRoomHost` connection is a two-peer room. Rewriting the relay
  costs far more than a proof at the gate. Reopen when kuilt's hub links can prove a key,
  tractat-us/kuilt#3751. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **Pairing by code inside the room's admission.** `AdmissionPolicy.decide` must answer within
  the host's admit timeout, and a person typing a code takes minutes. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **The pairing code, invite secret or join link carried in the room's Hello.** The Hello's only
  free fields are the display name and device id. Both are printed by `AdmissionRequest.toString`,
  so a secret there leaks into logs. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **A Claude on HTTP that shares its person's page key.** The page's key can't leave the page, and
  a key the host holds for a page would be a bearer secret the page shows. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **One host-held key shared by every HTTP bridge, today's `bridgeKey`.** Every Claude would show
  the host's own key in the claims room, so [#164](https://github.com/tractat-us/bee/issues/164)
  couldn't tell one person's Claude from another's. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **Passes that run out and are renewed while connected.** A screen opens no claims link, so its
  pass would never be renewed and its screen would stop. Today a paired key never runs out. ([#281](https://github.com/tractat-us/bee/pull/281), 2026-11-26)
- **Pairing a device the join link let in, on its own key, in this migration.** It would come
  back as itself, and its Claude too, but `--new-link` would no longer cut it off. Ask again with
  [#149](https://github.com/tractat-us/bee/issues/149). (Iain, "#281 seeds; file the work",
  2026-11-26)
- **Pairing's pass before [#73](https://github.com/tractat-us/bee/issues/73).** A LAN page over
  plain HTTP has no WebCrypto, so it can't hold a key. Pairing's pass lands after #73
  ([#289](https://github.com/tractat-us/bee/issues/289)), and LAN keeps minting bearer keys until
  then, so there is one path at a time. (Iain, 2026-11-26)
- **A claims link from a LAN page before #73.** On kuilt `0.7.0-dev.1995`, `clusterClient` needs a
  `DeviceKeyStore`, and a page with no WebCrypto can't make even an in-memory key. Such a page
  opens no claims link, as a screen opens none, so it can't answer an orphan decision meanwhile
  ([#282](https://github.com/tractat-us/bee/issues/282)). (Iain, "Accept, track in issue", on
  [#280](https://github.com/tractat-us/bee/pull/280), 2026-11-26)
- **A clock on legacy tokens.** They stop at the next `--forget-devices`, and at no set time
  ([#288](https://github.com/tractat-us/bee/issues/288)). (Iain, 2026-11-26)
- **Closing the disguised writer in this migration.** An admitted writer can declare one identity
  and show another, since presence is self-declared. It waits on attested authors,
  tractat-us/kuilt#3149, and `--forget-devices` is the backstop. (Iain, 2026-11-26)
- **Narrowing a Claude token to `/mcp` and `/ws/claims` now.** The gate can't tell a bridge's dial
  from a page's, so a narrowed token would refuse real uses. A Claude token admits every path, as
  its person's key does. Reopen with [#149](https://github.com/tractat-us/bee/issues/149)'s OAuth.
  (Iain, 2026-12-02)
- **Ending the owner key on `/mcp` within this migration, or in [#287](https://github.com/tractat-us/bee/issues/287).**
  The owner key stays a `Token`, so the owner's Claude keeps working. Once the owner's page can
  mint a Claude token (#287), [`deploy.md`](../deploy.md) tells the owner to use one, and the
  owner key stops admitting `/mcp` in a later change. (Iain, 2026-12-02)

## Open

Nothing is open.
