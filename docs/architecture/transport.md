# Transport

Truth for how every peer reaches a bee host: the URLs it hands out, the schemes they use, and what
a client has to trust before it can join. A rule here binds the host, the page, the bridge, the
plugin, the scripts that print links, and the docs that teach them.

## Invariants

1.  **A host binds loopback alone unless it's started with `--lan`.** Enforcer: `listenersFor`
    ([`Listener.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Listener.kt)), whose
    listeners are the only sockets the server is given: `Loopback` alone for `Reach.Loopback`.
2.  **Every call passes the site gate before any route runs.** Its `Host` names the host and the
    port it arrived on, and its `Origin`, if any, is the host's own. Enforcer: `installSiteGate`,
    installed on the application, not on chosen routes
    ([`SiteGate.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/SiteGate.kt)).
3.  **Off loopback, bee speaks only TLS: `https://` and `wss://` (Iain, 2026-11-08: "get entirely
    off http").** Plain HTTP is loopback's alone, by a loopback name. The one escape hatch is
    [`--unencrypted`](#the-escape-hatch), which bee never suggests. Enforcer: the sealed
    `Listener` ([`Listener.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Listener.kt)).
    A plain listener off loopback is `Unencrypted`, which needs an `UnencryptedConsent` that only
    `HostConfig.fromArgs` makes (`UnencryptedConsentTest`), or `BehindProxy`, a hosted board's
    socket behind its platform's TLS.
4.  **A client that can pin the host's key joins with no trust step.** The bridge and the bee app
    take the pin from the join link. Only a browser, which can't pin, trusts the host once.
    Enforcer: `HostAddress.parse`
    ([`HostAddress.kt`](../../bee-core/src/commonMain/kotlin/us/tractat/bee/core/HostAddress.kt)):
    a network address parses only as `Pinned`, and only the page's own address, `ofPage`, trusts
    its browser (`HostAddressTest`). The bridge and the companion dial through
    `peerHttpClient(host)`, which pins a `Pinned` host's CA and nothing else (`PinnedDialTest`).

## Current design

**Plain HTTP and `ws://` are loopback's, and `--unencrypted`'s.** A `--lan` host serves TLS on its
LAN addresses ([§ The host's listeners](#the-hosts-listeners)), and its join links carry the
CA's pin ([§ Join links](#join-links)), which the bridge dials pinned
([§ The bridge pins](#the-bridge-pins)), as a teammate's Claude does through it
([§ A teammate's Claude](#a-teammates-claude)); a browser on another device trusts the host once, from its
[trust page](#the-browsers-trust-page). On loopback plain HTTP costs nothing: browsers treat
`http://localhost` and `http://127.0.0.1` as secure contexts. On the LAN, under `--unencrypted`, it
costs three things:

- **The wire is readable.** Anyone on the network can read the board, and the join key in every
  `?k=`. `bin/bee-up` says so when it prints the links: "Plain HTTP on your network: don't put on
  the board what you wouldn't say in the room."
- **A LAN page isn't a secure context.** It has no Web Lock, so it keeps no local copy of the board
  ([`BrowserStore.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BrowserStore.kt)).
  Copy falls back from the async clipboard
  ([`BringYourClaude.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BringYourClaude.kt)),
  and the microphone, Screen Wake Lock and share fail
  ([#73](https://github.com/tractat-us/bee/issues/73), [#156](https://github.com/tractat-us/bee/issues/156)).
- **A hosted bee can't sit behind an HTTPS proxy.** The site gate refuses any `Origin` but
  `http://` ([#145](https://github.com/tractat-us/bee/issues/145), § Hosted bee).

Where plain HTTP remains, on loopback alone:

| Where | What it dials |
|---|---|
| `DEFAULT_HOST` ([`BeeHostVariable.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/BeeHostVariable.kt)) | `ws://127.0.0.1:8233` |
| `HttpBridges` ([`HttpBridges.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/HttpBridges.kt)) | the host's own `/mcp` bridge dials `ws://127.0.0.1` |
| the plugin's `board_url` ([`plugin.json`](../../plugins/bee/.claude-plugin/plugin.json)) | `http://127.0.0.1:8233/mcp`, and [`plugin.md`](../plugin.md) teaches it for this machine's board alone |
| e2e's `chromium` project and `brew-release.yml`'s smoke test | `http://127.0.0.1:<port>` |

The guides, [`setup.md`](../setup.md), [`try-bee.md`](../try-bee.md), [`plugin.md`](../plugin.md)
and [`codex.md`](../codex.md), teach the `https://…&ca=` link, `/trust` for a browser or a phone,
and `bee-join` for a teammate's Claude. None mentions `--unencrypted`.

The page is already scheme-agnostic: it dials its sockets at the scheme and host it was loaded
from ([`Main.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/Main.kt)).

### The host's TLS identity

`HostTls` ([`HostTls.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/HostTls.kt)) mints
and keeps the certificate a `--lan` host serves off loopback
([§ The host's listeners](#the-hosts-listeners)), on kuilt's `tls` package.

- **The CA** is kuilt's `HostCertificateAuthority`, minted once with `PermittedNames.LocalNetwork`
  and a 3650-day life. Its common name, what a phone shows when asked to trust it, is
  `bee host <its .local name>`.
- **The leaf** lives 825 days and names `localhost`, `127.0.0.1`, `::1`, the machine's `.local`
  name and each site-local IPv4 or unique-local IPv6 address it has (`HostTls.leafNames`). A
  corporate name, a public, CGNAT or link-local address is left off: the CA can't vouch for it,
  and the host still starts. The filter mirrors `LocalNetwork` until kuilt can say what it permits
  (tractat-us/kuilt#4242).
- **Kept** as kuilt's PEM in `<data dir>/tls/identity.pem`, owner-only, with `tls/` `rwx------`.
  On each start the leaf is re-signed, same key and CA, when the names changed or it's within 30
  days of its end, so every pin holds. A file that doesn't decode is moved to
  `identity.pem.damaged-<epoch ms>`, never deleted, and a new CA is minted: the log says every
  device must trust the host again. `--forget-devices` leaves `tls/` alone, since the pin is the
  host's, not a device's.

### The host's listeners

`BeeHost.start` gives its Netty server one connector per `Listener`
([`Listener.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/Listener.kt)), from
`listenersFor`:

| Reach | Listeners |
|---|---|
| loopback (the default) | `Loopback`: plain HTTP on `127.0.0.1` |
| `--lan` | `Loopback`, and a `Network` for each LAN address the leaf names: TLS through kuilt's `hostTlsConnector`, from the identity `HostTls` keeps |
| `--lan --unencrypted` | `Unencrypted`: plain HTTP on `0.0.0.0` |
| `--public-url` | `BehindProxy`: plain HTTP on `0.0.0.0`, dialled only by the platform's TLS proxy |

- **One port for all.** Each listener is its own socket, bound to its own address on the same
  port, so the owner's URL and the join link share it. `ListenerTest` proves it on macOS and on CI's
  Linux; Netty's `OptionalSslHandler` isn't needed. With `--port 0` the host finds one port free on
  every interface first (`sharedPort`).
- **The site gate takes the listener's scheme.** `ArrivalAddress.DIRECT` reads it from the socket,
  so a TLS call's own origin is `https://`, its default port 443, and a plain `Origin` on it is
  refused.
- **The log and the page say which.** The host logs `bee host on http://127.0.0.1:<port>/ and
  https://<name>:<port>/`, or `…, unencrypted`. An `--unencrypted` page's status reads `online as
  <name>, unencrypted`.
- **A pinned CIO client names the host it dials.** Ktor's CIO client checks the leaf against
  `serverName`, which defaults to a reverse lookup of an address literal: on a LAN address that's
  whatever the network calls the machine (`mac.localdomain`), not a name the leaf carries. So every
  pinned client sets `https { serverName = <the dialled host> }`, as `peerHttpClient` does from
  `HostAddress.hostName` (`PinnedDialTest.aPinnedClientNamesTheHostItDials`). On loopback the
  lookup gives `localhost`, which hides this, and on some networks the lookup gives the address
  back, which hides it too: a dial test alone doesn't prove it.
- **Hosted boards and the escape hatch stay plain** behind their listener types, as invariant 3
  says.

### Join links

A `--lan` host's join link is `https://<address>:<port>/?k=<key>&ca=<pin>`, where `ca=` is kuilt's
`CaPin` of the host's CA, base64url and unpadded. `inviteEndpoint`'s `Invitation` says which links a
host gives
([`InviteEndpoint.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/InviteEndpoint.kt)):

| Invitation | Its links |
|---|---|
| `Open(addresses, tls)`, a TLS `--lan` host | `https://…&ca=…`: one at each of this machine's addresses the served leaf names, and one at the leaf's `.local` name when it carries one |
| `Unencrypted(name, addresses)`, under `--unencrypted` | `http://…?k=…`, no pin, at each address and at the machine's `.local` name |
| `Closed`, `Public` | none, or a hosted board's minted invite |

- **A link never names what the leaf lacks.** A running host serves the leaf it started with
  (tractat-us/kuilt#4228), so an address it has gained since is left out and logged once, saying a
  restart serves it (`InviteEndpointTest.aLinkOffersOnlyAddressesTheServedLeafNames`). With no
  `.local` name in the leaf, `InviteLinks.named` is null and the page shows the numeric link alone.
- **The host logs each link** on its own `Join link, no code:` line, and `bin/bee-up` prints them
  all, copying the first at an address to the clipboard: a phone may not resolve `.local`. It
  prints its plain-HTTP warning and the `claude mcp add` lines only under `--unencrypted`.
- **`HostAddress` carries its trust.** `HostTrust` is `Pinned(pin)` for a network address,
  `Loopback`, `Public` for an `https://` name that's no LAN name (#145), or `Browser` for the page's
  own address. A plain network address doesn't parse, and says bee joins a board on the network
  only by its `https://` join link. bee-core is common code, so the pin is a string checked by
  shape; bee-mcp parses it with kuilt's `CaPin.parse`. The socket URL carries the key, never the
  pin.
- **The QR still fits.** A pinned link at the longest IPv4 address, with a phone's name, stays
  within the QR code's version 10 (`QrCodeTest.aJoinLinkWithItsPinFits`).

### The bridge pins

`peerHttpClient(host)`
([`PeerHttp.kt`](../../bee-mcp/src/main/kotlin/us/tractat/bee/mcp/PeerHttp.kt)) builds the
bridge's and the companion's client from the `HostAddress` they dial:

| `HostTrust` | The client's TLS |
|---|---|
| `Pinned(pin)` | kuilt's `caPinningTrustManager` for `CaPin.parse(pin)` alone: no platform store, no fallback |
| `Public` | the platform's store, for a hosted board behind its proxy |
| `Loopback` | none: `ws://127.0.0.1`, as `DEFAULT_HOST` and `HttpBridges`' own dial stay |
| `Browser` | refused: a bridge never dials a page's own address |

- **A wrong pin says so.** A handshake the pin refuses fails with a `CertificateException` among
  its causes, and `explain` turns it into "The host's certificate isn't from the CA this link's
  ca= names: ask the board's owner for a fresh join link." The bridge logs its first failed dial
  that way, the claims link and the companion every failure, and nothing reaches a route
  (`PinnedDialTest.aWrongPinRefusesTheHost`, `aLeafFromAnotherCaIsRefused`).
- **A bridge joins by the link alone.** `BridgeJoinLinkTest` starts a `--lan` host, hands a bridge
  its `https://<LAN address>:<port>/?k=…&ca=…` link, and the bridge syncs the board and commits a
  claim.
- **`bin/bee-join` takes the whole link** into `BEE_HOST`. It refuses a plain `http://` link off
  loopback, saying the board is unencrypted. Its reachability probe is `curl --insecure` on
  `/board-id` alone, which carries no key and no board: the bridge's pin and the browser's check
  trust the host, not the probe.

### A teammate's Claude

A keyed page on a `--lan` host's TLS origin offers no `claude mcp add --transport http` line:
Claude's and Codex's HTTP clients can't pin, and don't trust the host's CA. `McpCommand.Bridge`
([`BringYourClaude.kt`](../../bee-web/src/wasmJsMain/kotlin/us/tractat/bee/web/BringYourClaude.kt))
offers bee's bridge instead:

```
claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user bee --env BEE_HOST='<origin>/?k=<key>&ca=<pin>' --env BEE_SESSION_NAME='<name>' -- bee-mcp
```

and `codex mcp add bee --env … -- bee-mcp` for Codex, each value one single-quoted shell word.

- **The page reads the pin from the host.** `GET /ca-pin` answers the CA's pin as plain text,
  open and `no-store`, on a TLS arrival only: 404 on loopback, under `--unencrypted` and on a
  hosted board (`ListenerTest.theCaPinIsServedOnTlsAlone`). The page fetches it over the TLS its
  browser already trusts, so the pin it hands on is the one that browser checked.
- **Elsewhere the lines stay.** Loopback, a hosted board's public `https://` and an
  `--unencrypted` page keep `McpCommand.of`'s lines (`McpCommandTest`). The plugin's `board_url`
  stays loopback-only until #145's `bee_join(link)`.

### The browser's trust page

A browser can't pin, so it trusts the host's CA once, from routes the host serves on a TLS arrival
alone ([`TrustPage.kt`](../../bee-host/src/main/kotlin/us/tractat/bee/host/TrustPage.kt)). None is
served on loopback, under `--unencrypted` or on a hosted board, and none carries a key or board
state (`TrustPageTest`):

| Route | What it serves |
|---|---|
| `/ca.crt` | the CA certificate, DER, `application/x-x509-ca-cert`: what macOS, Android, Windows and Linux import |
| `/ca.mobileconfig` | an Apple configuration profile whose one `com.apple.security.root` payload holds that DER, `application/x-apple-aspen-config`: what an iPhone installs. Its UUIDs derive from the pin, so a second install replaces the first |
| `/trust` | a short page with the one download for the visitor's platform, by User-Agent, and its steps from the client table below, then "open your join link again" |

**The host speaks HTTP/1.1 alone.** A browser offers HTTP/2 over TLS, which carries no `Host`
header, only `:authority`, and the site gate reads `Host`, so every browser call was refused. Netty's
HTTP/2 is off (`BeeHost.start`), so a browser gets HTTP/1.1 and its `Host`
(`ListenerTest.aClientThatAsksForHttp2GetsHttp1AndTheBoard`).

The profile puts kuilt's DER bytes in a template; bee reads and builds no certificate. Whether
each platform honours the CA's name constraint, and the steps as written, wait on Iain's checks on
an iPhone, an Android phone and a Mac (G5).

### The e2e suite

The Playwright suite ([`playwright.config.mjs`](../../e2e/playwright.config.mjs)) has two projects.
`chromium` opens pages on loopback, over plain HTTP. `lan-tls` runs the tests tagged `@lan`: pages
that open a `--lan` host at this machine's LAN address over TLS, as a phone in the room would. The
host sees them arrive off loopback, so they need the join link's key, pair under the real limits,
and get a secure context: the claims link's device proof ([#282](https://github.com/tractat-us/bee/issues/282)) runs there.

- **One CA a run.** `global-setup.mjs` starts a `--lan` host once to mint an identity, and every
  `--lan` host in the run copies it into its data dir before it starts
  ([`host.mjs`](../../e2e/host.mjs)), so one CA serves them all.
- **Chromium trusts it by SPKI.** A Playwright context can't be given a CA, so the `lan-tls`
  project launches Chromium with `--ignore-certificate-errors-spki-list`, the CA's SPKI SHA-256 in
  base64: the `ca=` pin's hash, in standard base64 (Iain, 2026-12-08). That ignores any chain
  error under the CA, so **it skips the CA's name-constraint check.** The suite proves the wire,
  the links and the pages over TLS, not that a browser honours the constraint: Iain's checks on
  real devices (G5) are the proof of that.
- **Node trusts it by file.** The workers start with `NODE_EXTRA_CA_CERTS` naming the CA, so a
  spec's `fetch` to a LAN address checks the real chain, name constraints included.
- **The run needs a site-local IPv4.** With none, the config says so, as a warning on a GitHub
  runner, and `lan-tls` doesn't run. CI's ubuntu runners have one: `ListenerTest`, which fails
  rather than skips without one, passes there, and the demo job's join link has always carried a
  numeric address.
- **The demo walks it.** `demo-paths.spec.mjs` runs in `lan-tls`: the teammate's page opens the
  `https://` join link bee-up copied, and their Claude joins through the kit's bridge on the
  `BEE_HOST` line Join offers.

### Why the host is its own certificate authority

[#73](https://github.com/tractat-us/bee/issues/73). **Iain, 2026-11-08, quoted as said:**
<!-- vale House.Filler = NO -->"Here I basically want something self-minted."<!-- vale House.Filler = YES -->
No domain, no issuing service, nothing that needs the internet. Built in seven slices, listed
below; the sections above say what each built.

**The host is its own certificate authority.** On first start a `--lan` host mints two keys and
keeps them in its data dir beside its pairing keys, as
[§ The host's TLS identity](#the-hosts-tls-identity) builds:

- **A host CA**, ECDSA P-256, long-lived, and **name-constrained** to what a LAN host can be:
  `localhost`, `.local`, loopback, and the private ranges (10/8, 172.16/12, 192.168/16,
  fc00::/7). A device that trusts it trusts it for those names alone, so a stolen host key can't
  pose as any public site. Which platforms honour name constraints on a root someone added is
  checked in slice 1, on hardware.
- **A leaf**, signed by that CA, for `localhost`, `127.0.0.1`, `::1`, the host's `.local` name
  and every LAN address it has. It lives at most 825 days, Apple's cap for any TLS server
  certificate. The host re-signs it, same key, whenever its addresses change. That's why there's
  a CA at all: a self-signed leaf would change with the laptop's address, and every device would
  have to trust it again.

**The pin is the CA's key.** It's the SHA-256 of the CA's public key, in base64url, carried in the join link
and the QR beside the key: `https://192.168.1.20:8233/?k=<key>&ca=<pin>`. Pairing already hands a
device a secret out of band; it now hands over the host's identity on the same trip.

**What each client does, and what it costs.**

| Client | How it trusts the host | Its step |
|---|---|---|
| the owner's page and Claude, on the host's machine | plain HTTP on loopback, a secure context already | none |
| the bridge, `bee-mcp` over stdio, on another machine | pins `ca=` from the join link `bee-join` was given | none |
| the bee app ([#156](https://github.com/tractat-us/bee/issues/156)) | pins `ca=` from the QR it scanned | none |
| a teammate's Claude Code | through the stdio bridge; the HTTP MCP line is retired off loopback | none |
| a browser on another laptop | the host CA in the OS store: macOS Keychain "Always Trust"; Windows Trusted Root; Chrome on Linux, its NSS store; Firefox, its own store | once per device, per host |
| Safari on an iPhone | the CA as a profile: download, Settings → Profile Downloaded → Install, then General → About → Certificate Trust Settings → on ([Apple](https://support.apple.com/en-us/102390)) | once per device, per host |
| Chrome on Android | Settings → Security → Encryption & credentials → Install a certificate → CA certificate. Chrome is reported to honour user CAs, though Android apps don't by default; slice 6 checks it on a phone | once per device, per host |

The browser rows are the honest cost under [`product.md`](product.md) invariant 1, and the
design keeps them as small as it can:

- **The agent paths never touch browser trust.** The bridge is the main way a Claude joins
  another machine's board, and it pins. Claude Code's own HTTP client could trust the host only through
  `NODE_EXTRA_CA_CERTS`, set before it starts: setup, so it's not offered. A teammate's Claude
  joins through the brew-installed bridge ([#148](https://github.com/tractat-us/bee/pull/148)),
  which is #145's one-click join anyway.
- **A phone gets the app.** Once #156 ships, the QR opens the app, which pins with no OS step.
  Safari and Chrome on a phone still work, at the cost in the table.
- **A browser's step is one page, served by the host.** The join link's first visit shows the
  browser's own warning, since nothing trusts the host yet. Behind it the host serves a short
  "Trust this board" page with the one download for that platform and its steps, then sends the
  browser on to the board. Every listener beyond loopback stays TLS: the warning is the
  trust-on-first-use moment, and the wire is encrypted even before it.
- **Room screens trust once.** A screen joins one host for months.

**Where it lives.** kuilt ships every piece, in `kuilt-websocket`'s `tls` package, from dev
build `0.7.0-dev.2234` (tractat-us/kuilt#3157: #3162 and #4226). bee takes them from kuilt and
adds no certificate code of its own (Iain, 2026-12-06: no `bcpkix` stopgap):

- `HostCertificateAuthority.mint(PermittedNames)`: a P-256 CA with critical NameConstraints;
- `HostTlsIdentity`: `issue` a leaf, `reissue` it under the same CA, keeping the leaf's key,
  `needsReissue` on a name change or near expiry, and `encode`/`decode` as PEM for the data dir;
- `CaPin`, the `ca=` value, and `caPinningTrustManager`, which checks the chain under the
  pinned CA;
- `hostTlsConnector`, which serves `[leaf, CA]` from Netty. A reissued leaf takes a restart;
  pins hold, since the CA is unchanged (a hot swap is tractat-us/kuilt#4228).

kuilt-nw's TLS-PSK link isn't used: browsers can't speak TLS-PSK, the JDK has no external PSK, and
Network.framework does PSK over TLS 1.2 alone (tractat-us/kuilt#1560).

**One port, two listeners.** Plain HTTP on `127.0.0.1` and TLS on every other address, both on
8233, so the owner's URL and the join link name the same port. Built: separate sockets on one port
bind on macOS and Linux ([§ The host's listeners](#the-hosts-listeners)).

**Slices, in order.** Each is one PR; the guard lands with the behaviour it guards.

1.  **Mint and keep the host's identity.** Built: [§ The host's TLS identity](#the-hosts-tls-identity).
    Left: check name-constraint support on an iPhone, an Android phone, and a Mac, with slice 6.
2.  **Serve TLS off loopback.** Built: [§ The host's listeners](#the-hosts-listeners). A
    `Network` listener requires kuilt's `HostTlsIdentity`. `bin/bee-up` passes `--unencrypted`
    through, refused beside `--local`.
3.  **Join links carry the pin.** Built: [§ Join links](#join-links). `Invitation` splits TLS
    (`Open`) from `Unencrypted`, so neither carries a nullable identity.
4.  **The bridge pins.** Built: [§ The bridge pins](#the-bridge-pins). `peerHttpClient` takes the
    `HostAddress` rather than its trust alone, since a pinned client must also name the host it
    dials.
5.  **A teammate's Claude joins by the bridge.** Built:
    [§ A teammate's Claude](#a-teammates-claude). Left: the Homebrew formula links `bee-up`,
    `bee-join` and `bee-session-start-hook`, not `bee-mcp`, so the line's `-- bee-mcp` needs the
    formula to link the bridge too.
6.  **The browser's trust page.** Built: [§ The browser's trust page](#the-browsers-trust-page).
    Left: G5, Iain's real-device checks, then what they found goes in that section.
7.  **Docs and e2e.** Built: [§ The e2e suite](#the-e2e-suite), and the guides above. The LAN
    specs moved to the `lan-tls` project off `--unencrypted`: `invite`, `bring-your-claude`,
    `second-screen` and the demo. `site-gate` and `two-browsers` stay on loopback, since neither
    opens the board off it. `bee-up` prints its plain-HTTP warning only under the escape hatch,
    which it labels. Left: the formula linking `bee-mcp` (slice 5), until which the guides teach
    `bee-join` for a teammate's Claude.

#### The escape hatch

Discouraged. Iain, 2026-11-09: "No one should be using this mode." `bee-up --unencrypted` serves
today's plain `http://` and `ws://` on the LAN, with no CA, pin or trust page. A browser joins it
as it joins a `--lan` board today; the bridge and the app dial only what they can pin. The page's
status, the host's join line and `bee-up`'s links all say "unencrypted". It's refused beside
`--local` and on a hosted board (#145). bee's guides and join flow never suggest it.

## Future

### Hosted bee gets its certificate from the platform

[#145](https://github.com/tractat-us/bee/issues/145) § Hosted bee, step 1. A hosted board sits
behind the platform's TLS, with a publicly trusted certificate, as fireworks-compose's server does
on Fly.io (`flyctl certs create`, its `docs/ops-deploy-server.md`). Every client, Claude Code's
HTTP MCP and claude.ai connectors included, trusts it with no step. The design is #145's;
this doc only fixes that it's `HostAddress`'s `Public` trust, and the site gate takes the public
URL's `https://` origin.

## Settled — don't reopen

- **A wildcard certificate under a bee-owned domain, the Plex model, isn't the LAN design.** It's
  the only option found that gives browsers no step. Plex runs it: each server gets
  `*.<hash>.plex.direct` from DigiCert, and Plex's DNS answers `1-2-3-4.<hash>.plex.direct` with
  `1.2.3.4` ([Valsorda](https://words.filippo.io/how-plex-is-doing-https-for-all-its-users/)).
  For bee that means a domain, an always-on issuing service holding DNS credentials and an ACME
  account, and a Public Suffix List entry so hosts don't share one rate-limit bucket of 50
  certificates a week ([Let's Encrypt](https://letsencrypt.org/docs/rate-limits/)). Every
  device then needs public DNS to resolve the name, so a LAN with no internet breaks. Routers and
  company resolvers with DNS-rebinding protection drop the answer, a private address, as
  [Plex documents](https://support.plex.tv/articles/206225077-how-to-use-secure-server-connections/).
  Rejected: Iain wants it self-minted. Reopen if the per-device trust step keeps people off the
  board. (Iain, 2026-11-08, this PR)
- **`sslip.io` or `nip.io` with Let's Encrypt.** A private address can't pass HTTP-01, and their
  zones aren't ours for DNS-01; `sslip.io` shares one rate-limit bucket among all its users. (this PR)
- **Tailscale's `ts.net` certificates.** They need every device on a tailnet, and every
  certificate's name goes into the public Certificate Transparency logs. (this PR)
- **Let's Encrypt certificates for IP addresses.** Public addresses only; a LAN address can't be
  validated. (this PR)
- **No loopback exception: the owner's page at the host's `https://` name too.** One URL shape,
  but the owner's own board would then depend on the LAN address it's on, and plain HTTP on
  loopback never crosses a network and is a secure context already. Rejected: the exception
  stays, as invariant 3 says. Iain ruled "HTTPS off loopback"
  ([two-person design](../superpowers/specs/2026-12-06-two-people-one-board-design.md) §8 ruling 1,
  2026-12-06).
- **TLS with no way out, off loopback.** A fully local board would pay the per-device trust step
  for nothing. Iain's reasoning: in a space that's already secure, things should just connect.
  Rejected for the `--unencrypted` opt-out, which keeps TLS the default and labels the board.
  (Iain, 2026-11-09, [this PR](https://github.com/tractat-us/bee/pull/163#issuecomment-6755901421))
- **Unencrypted as the default, with TLS the opt-in.** It's the zero-step path, but a board would be
  readable on the wire unless its owner thought to ask, and "get entirely off http" stands.
  (Iain, 2026-11-09, this PR)
- **An unencrypted mode bee teaches and builds around: its own slice, client row, e2e project and
  guide lines.** Iain, 2026-11-09, quoted as said:
  <!-- vale House.Filler = NO -->"No one should be using this mode. Focus on what's important
  which is using https everywhere."<!-- vale House.Filler = YES --> The flag stays, as the
  escape hatch, and keeps its name. (Iain, 2026-11-09, this PR)
- **`--insecure` as the flag's name.** curl, wget and git use it to mean "encrypt, but don't check
  the certificate", and this mode doesn't encrypt at all. `--unencrypted` says what it does, in
  the word the page shows. (this PR)
- **An unencrypted opt-in on the joining side too, such as `bee-join --unencrypted`.** Each
  joiner would take a step, which is what the opt-out exists to remove. The link's `http://`
  scheme already says which board it is, and only a host started with the flag prints one. (this PR)
- **An unlabelled unencrypted board.** Whoever joins can't tell their board is readable on the
  wire. The label is a word in the status the bar already has. (Iain, 2026-11-09, this PR)
- **A plain-HTTP bootstrap page that serves only the CA.** It keeps an HTTP listener beyond
  loopback on a TLS board, which invariant 3 forbids, and it sends the join key in clear. It's no safer than the
  browser's warning: on first contact, an attacker could swap the CA either way. (this PR)
- **A self-signed leaf, with no CA.** Its names change with the laptop's address, and each change
  would cost every device a fresh trust step. (this PR)
- **kuilt-nw's TLS-PSK for the app and the bridge.** Browsers can't speak it, the JDK has no
  external PSK, and Network.framework does it over TLS 1.2 alone (tractat-us/kuilt#1560). (this PR)
- **mkcert on the host.** The same per-device step as the host CA, plus a tool to install. (this PR)

## Open

- **Can a browser skip the trust step, through WebTransport?** A page from a publicly trusted
  origin (bee's docs site) can open a WebTransport session to a host whose self-signed certificate
  it pins by hash (`serverCertificateHashes`), so a browser would pin the way the bridge does.
  Costs: Chrome's local-network permission prompt, unconfirmed Safari support for the option,
  certificates of 14 days at most, a WebTransport fabric kuilt doesn't have, and an HTTP/3 server
  Ktor doesn't ship. Recommendation: a spike after slice 3, since it's the only route found that
  gives browsers no step with a self-minted certificate. [#73](https://github.com/tractat-us/bee/issues/73)
- **Keep phone browsers after the app ships?** Recommendation: keep them for a person who won't
  install an app, at the cost in the table, and make the QR open the app when it's installed.
  [#156](https://github.com/tractat-us/bee/issues/156)
