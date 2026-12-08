# Setting up bee in Claude Code

This page puts your Claude Code sessions on a 🐝board: one you run yourself, or one a coworker
runs and sent you a link to. `bee-up` starts a board. Joining one takes its link, and `bee-join`
for your Claude.

Each Claude session reaches the board through the **bridge** (`bee-mcp`), a small MCP server that
gives the session its board tools. [Tools and prompts](tools.md) lists them.

New to bee? [Try bee](try-bee.md) walks through the same paths in a few minutes, from a Mac.
Using Codex? [bee with Codex](codex.md) puts a Codex session on the same board.

## Run a 🐝board

With [Homebrew](https://brew.sh), on a Mac or on Linux, install bee and start a board:

```sh
brew install tractat-us/tap/bee
bee-up --name <you>
```

Type the whole name: plain `brew install bee` installs an unrelated tool. The formula brings its
own JDK 25 and puts `bee-up`, `bee-join` and `bee-session-start-hook` on your path. Your board,
keys and logs stay in `~/.bee`, so `brew upgrade` keeps them, and the `~/.bee/mcp.json` that
`bee-up` writes keeps working after it.

From the root of a bee checkout, with a JDK 25 installed:

```sh
bin/bee-up --name <you>
```

The first run builds the host and the bridge, which takes a minute or two. The build fetches
kuilt from a package store that needs credentials
([How bee gets kuilt](bee-and-kuilt.md#how-bee-gets-kuilt)); without them, ask someone who has
them for a [kit](#hand-a-coworker-a-kit), or install with Homebrew, which has nothing to build. Then
`bee-up`:

- starts the **host**, the one always-on piece, in the background, logging to `~/.bee/host.log`;
- opens the board in your browser as `human:<you>`;
- writes `~/.bee/mcp.json`, an MCP config that points a Claude session at this board;
- prints a join link for coworkers on your network, and copies it to your clipboard on a Mac.
  The link is `https://`: off this machine the board speaks only HTTPS, with a certificate the
  host makes for itself, and the link's `ca=` names it.

Start a Claude session the way it prints:

```sh
claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'
```

Then type `/mcp__bee__whiteboard`. Within half a minute the session puts something on the board.
Click it, and the session reacts.

To pass it as a prompt instead, put it before `--mcp-config`, which takes every word after it as
a config file: `claude "/mcp__bee__whiteboard" --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'`.

To check it worked:

- `/mcp` in the session lists `bee` and its tools.
- A second session, started the same way and asked to "read the bee board", sees the same
  board, with what the first one drew marked as opened by `🤖 <you>`.

Run `bee-up` again to reprint the links. `bee-up --stop` stops the host. The next `bee-up` brings
the board back, with the same join link, and prints what it restored.

What else to know:

- **The board lives in `~/.bee/host`.** `--data-dir <dir>` keeps it elsewhere, and a fresh
  directory is a fresh board. `BEE_HOME` moves everything `bee-up` keeps, the board included, so
  `BEE_HOME=$(mktemp -d) bin/bee-up --port 8300` is a scratch board that shares nothing with your
  own, but for this machine's device key in `~/.bee/device`, which every bridge and companion on
  the machine shares on purpose. Set `BEE_DEVICE_DIR` to keep a scratch key apart too.
- **Upgrade with the host stopped.** A running host keeps running the version that started it,
  so stop it first, upgrade, and start it again. The board, its link and every paired device
  survive:

    ```sh
    bee-up --stop
    brew upgrade tractat-us/tap/bee
    bee-up --name <you>
    ```

- **One host per data dir.** A second host started on a directory another host holds stops at
  once: `Another bee host (pid N) is using the data dir <dir>.`
- **Rebuilding is safe while the board is up.** From a checkout, `bin/bee-up` runs the host from
  its own copy of the build, in `~/.bee/host-installs`, so a `./gradlew installDist` can't break
  the running host or lose its last save. The next `bee-up` after a rebuild runs the new build,
  and removes the copies no host still runs.
- **`--local`** keeps the board on this machine: no join link, and nothing on your network can
  reach it. `--port <n>` moves it off the default port, 8233. `--no-open` skips the browser.

## Join someone else's 🐝board

The board's owner sends you a join link, such as `https://192.168.1.5:8233/?k=…&ca=…`. Add
`&name=<you>` to it and open it in your browser: you're on the board.

The first time, your browser doesn't know the board's certificate, which the host made for itself.
Open the link's address with `/trust` after it, `https://192.168.1.5:8233/trust`, past the
browser's warning, and follow the page's steps for your device. They're once per device, per
board. [The browser's trust page](architecture/transport.md#the-browsers-trust-page) says what the
host serves there.

To bring your Claude session, `bee-join` puts a bridge on your own machine, which keeps its place
on the board when the host restarts. With Homebrew it's `bee-join`; with a
[kit](#hand-a-coworker-a-kit), `./bee-join`; from a checkout, `bin/bee-join`:

```sh
bee-join '<link>' --name <you>
```

The bridge needs no trust step: it trusts the certificate the link's `ca=` names, and nothing else.

It checks that it can reach the board, opens the board in your browser, and writes
`~/.bee/mcp.json` with the link in it. Start Claude with the `--mcp-config` line from
[Run a board](#run-a-board), and type
`/mcp__bee__whiteboard`. Your session shows on the board as `🤖 <you>`.

If `bee-join` can't reach the board, it says what to try: the same network as the owner, the
owner allowing `java` to accept incoming connections, or the numeric address in place of a
`.local` name. It takes only an `https://` link off this machine.

The link's key is now in `~/.bee/mcp.json`, readable only by you. It keeps working across the
host's restarts until its owner runs `bee-up --new-link` or `--forget-devices`.

## Hand a coworker a kit

A coworker with Homebrew needs no kit: `brew install tractat-us/tap/bee` gives them both scripts.
Without Homebrew, a coworker who has no checkout and no JDK can still run them. From your checkout:

```sh
bin/bee-bundle
```

It writes `build/kit/bee-kit-<os>-<arch>.zip`, about 113 MB on an Apple-silicon Mac. The zip
holds the host, the bridge, a trimmed Java runtime, `bee-up` and `bee-join`, so nothing else needs
installing. It runs only on the OS and CPU it was built on.

Your coworker unzips it and runs `./bee-join '<link>' --name <them>` from the unzipped folder, or
`./bee-up` to run a board of their own. If macOS refuses to run files from the downloaded zip,
`xattr -dr com.apple.quarantine .` in that folder clears it. The kit's `README.txt` says the
same.

## Whiteboard with a session

To use the 🐝board as a whiteboard with the people in the room, type this in the session:

```text
/mcp__bee__whiteboard login-flow
```

Keep the topic to one word: Claude Code may pass only the first word of what follows the
command. For a longer topic, say it in your next message. Leave the topic off and the session
asks, on the board, what to work on.

The session draws the topic, or works with surfaces already on the board when the topic names
them, and reacts to clicks and typing on the board. It leaves surfaces it didn't open as they are
unless someone asks. It stops when someone says done or when nobody has the board open. To have
it follow a board you lead, and act when you move a card, see
[Presenting with bee](presenting.md#let-a-claude-follow-your-cues).

Nothing else needs installing. The bridge briefs every session as it connects: look before
drawing, one surface (one card on the board) per topic, leave other people's surfaces alone, and wait for clicks on
anything interactive.

Each card on the board says whether the session that drew it is **listening** for a click or
**working**. Once that session has left, crashed or gone quiet, the card greys out and says that
answers wait for another session. A click there still lands, and another session can take it.

## A status card for every session

With bee in several sessions at once, the 🐝board becomes a dashboard. In each session, type:

```text
/mcp__bee__checkin
```

Each session keeps one card for itself, named after its repo: what it's doing, how far it has got,
and any decision it needs from you, as buttons. Click one, and that session acts on it. Press
**Done** or **Pause** on a card to stop its check-ins. Add a word after the command to name the
task, or leave it off to use the one under way.

Cards carry summaries only, never secrets or file contents: everyone on the board reads them.

## bee in every session

`bee-up` and `bee-join` point the sessions you start with `--mcp-config` at the board. To give
every session bee, and to have `/clear` handled properly, register the bridge with Claude Code and
install a hook.

### 1. Build the bridge

From the root of your bee checkout:

```sh
source ~/.sdkman/bin/sdkman-init.sh && sdk use java 25.0.5.1+2-tem # (1)!
./gradlew :bee-mcp:installDist
BEE=$(pwd)
```

1. Every module builds on a JDK 25 toolchain. This is the exact build CI uses.

This writes the launcher to `$BEE/bee-mcp/build/install/bee-mcp/bin/bee-mcp`. It lives under
`build/`, so `./gradlew clean` deletes it, and every session using it loses bee until you run
`installDist` again. The commands below use `$BEE`. In a JSON file, write the absolute path that
`echo "$BEE"` prints.

### 2. Register the MCP server

Pick one scope:

- **Every project (global).** This writes to your user-level Claude Code config, so every session
  you start, in any directory, launches the bridge:

  ```sh
  claude mcp add --scope user bee -- "$BEE/bee-mcp/build/install/bee-mcp/bin/bee-mcp"
  ```

- **One project.** Put this in that project's `.mcp.json`:

  ```json
  {
    "mcpServers": {
      "bee": {
        "type": "stdio",
        "command": "/absolute/path/to/bee/bee-mcp/build/install/bee-mcp/bin/bee-mcp",
        "env": { "JAVA_HOME": "/Users/you/.sdkman/candidates/java/25.0.5.1+2-tem" }
      }
    }
  }
  ```

Either way:

- The launcher needs a JDK 25 on `JAVA_HOME` or `PATH`. Set `env.JAVA_HOME` if Claude Code starts
  without one.
- `BEE_HOST` names the board. Unset, the bridge dials `ws://127.0.0.1:8233`, a host on this
  machine on the default port. For a board elsewhere, set it to the join link, pasted whole; see
  [An agent on another machine](#an-agent-on-another-machine).
- `BEE_SESSION_NAME` names the session on the board, as `agent:<name>#<8 hex>`. It defaults to
  the working directory's basename.
- The bridge logs to stderr, never stdout, which carries the MCP protocol. Claude Code keeps that
  log.

### 3. Install the `/clear` hook

`/clear` wipes the agent's context but keeps the bridge process running. The hook tells the bridge
to retire its identity, so the claims it held are orphaned, not silently kept (spec §5.2, A8).

Use the same scope you chose for the server:

- **Global:** `~/.claude/settings.json` applies to every session you start.
- **One project:** use that project's `.claude/settings.json`, or `.claude/settings.local.json` to
  keep it out of the project's git history.

Merge this into the file's existing `hooks`:

```json
{
  "hooks": {
    "SessionStart": [
      {
        "matcher": "clear",
        "hooks": [
          { "type": "command", "command": "/absolute/path/to/bee/bin/bee-session-start-hook" }
        ]
      }
    ]
  }
}
```

The hook reads the event from stdin. On `"source": "clear"`, it does this:

1. It finds the session's `claude` process.
2. It reads `~/.bee/run/<claudePid>.json`, which holds the bridge's port, bearer token and pid.
3. It checks that the bridge is still alive.
4. It sends `POST /retire` to `127.0.0.1` with the token.

For any other source, it exits at once. A `SessionStart` hook's stdout goes into the session's
context, so the hook never writes there. It always exits 0, so a missing bridge never blocks a
session, and it reports problems on stderr.

### Checking it

- `/mcp` in a session lists `bee` with its tools.
- While a session runs, `~/.bee/run/` (mode 0700) holds one `<claudePid>.json` (mode 0600) per
  bridge. The bridge deletes its file on exit. A bridge killed with `SIGKILL` can't, so its file
  stays behind. The hook sees that the file's pid is dead and does nothing.
- After `/clear`, the bridge's log shows `/clear retired agent:…; now agent:…`.

`BEE_RUN_DIR` moves the run directory, for the bridge and the hook alike. It's for tests. Leave it
unset in normal use.

A session that ends normally reads as **left** on the board, in muted text. Only a crash, or a
session that went quiet for 20 minutes, shows in red.

A bridge belongs to the board its host kept when the bridge first reached it. If you wipe the
host's data, or move its `claims/` aside, the host starts a new board and refuses the old
bridge, so the old board can't leak into the new one. A refused bridge ends: it prints which board
it was on and which the host keeps now, and exits with status 2, so `/mcp` shows the server as
failed. Restart it from `/mcp` to join the new board. An open browser tab reloads onto the new
board by itself.

## Run the host by hand

`bee-up` wraps the host. To run it in a terminal of your own instead:

```sh
./gradlew :bee-host:installDist
bee-host/build/install/bee-host/bin/bee-host --data-dir /tmp/bee-demo-data
```

It listens on port 8233 (`--port <n>` changes it), answers only this machine, and logs
`bee host on http://127.0.0.1:8233/`. Without `--data-dir` it keeps the board in `~/.bee/host`. A
restart on the same directory brings the board back, with every key the host handed out. Run by
hand like this, the host reads its classes from `build/install`, so stop it before the next
`installDist`: a rebuild under it breaks its shutdown, and the board loses whatever changed since
its last save. `bee-up` runs a copy instead. `--lan`
lets other devices on your network reach it, over HTTPS; see
[Showing the board on another screen](#showing-the-board-on-another-screen).

The host's heap stops at 4 GB, room for a large board with many sessions. If it runs out, the host
exits and logs `Terminating due to java.lang.OutOfMemoryError`, in `~/.bee/host.log` under `bee-up`.
A healthy host uses far less, so treat that line as a bug. Set `BEE_HOST_OPTS` to change the flags;
`bee-up` passes it through. For example, `BEE_HOST_OPTS=-Xmx8g` raises the cap, and
`BEE_HOST_OPTS="-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=$HOME/.bee"` saves a heap dump to
report.

Open `http://localhost:8233/?name=<you>` in a browser, and point a session at the bridge with
an MCP config like the one `bee-up` writes:

```sh
cat > /tmp/bee-mcp.json <<EOF
{ "mcpServers": { "bee": { "type": "stdio",
  "command": "$BEE/bee-mcp/build/install/bee-mcp/bin/bee-mcp",
  "env": { "JAVA_HOME": "$HOME/.sdkman/candidates/java/25.0.5.1+2-tem", "BEE_SESSION_NAME": "demo" } } } }
EOF
claude --mcp-config /tmp/bee-mcp.json --strict-mcp-config --allowedTools "mcp__bee__*"
```

## Showing the 🐝board on another screen

A phone, a tablet or a meeting-room screen can show the board with nothing installed. `bee-up`
starts the host reachable from your network; run by hand, the host needs `--lan`. It logs the
board's address on your network, such as `https://tractatus.local:8233/`, and a join link.

1. On the other device, trust the board once: open the address with `/trust` after it, such as
   `https://192.168.1.5:8233/trust`, past the browser's warning, and follow the steps for that
   device. Then open the address. Add `?screen=room` to name it as a room screen, so the board
   shows it as `human:room`.
2. The device shows a six-digit code, and nothing of the board yet.
3. On your own screen, the board asks "A device wants to join". Type the code there and press
   **Admit**. The device joins the board.

Only a person can admit a device. An agent that types the code is refused, and the request says
so. A code lasts two minutes, and three wrong codes void it. The device then offers a new code.
The code field shows dots, and what you type stays on your screen until you press **Admit**.

A device's request reaches the board a few seconds after it shows its code. One device can have
one code at a time, and can ask for a new one every ten seconds. All devices together can ask
30 times an hour; past that, a device is told to try again later. Change the number with
`--join-requests-per-hour <n>`.

The join link carries a key (`?k=…`), so a device that opens it skips the code. The page moves
the key out of the address bar as it loads. Anyone holding the link gets in, across host restarts,
until you make a new link, so share it only with people you'd admit anyway.

To skip the code on a phone, press **Join** on your own board and scan the QR code it shows,
once the phone trusts the board.
**Join** opens on **A phone or laptop**, and the code is the join link, so show it only to the
people you mean to invite. A host on this computer alone (`bee-up --local`, or `bee-host` without
`--lan`) has no code to show: **Join** says so, and says how to restart it.

If the phone can't open the link, the network may be keeping it from reaching your computer.
**Join** says so in one quiet line under the code, and
[When it doesn't work](try-bee.md#when-it-doesnt-work) says why, and what to do.

To show only the board, on a projector or a shared screen, press `f`.
[Presenting with bee](presenting.md#show-only-the-board) says what that view does, and what is
safe to show the room.

### Cutting a device off

The host keeps its keys in its data dir, in a file named `keys` that only you can read. A
restart on the same data dir keeps the same join link, and every paired device stays paired.
Taking access away is a restart with a flag:

| To | Run | What happens |
|---|---|---|
| Stop the join link working | `bee-up --new-link` (or `bee-host --new-link`) | The host prints a new link, and the old one no longer admits. Paired devices keep their keys. |
| Cut off everyone | `bee-up --forget-devices` (or `bee-host --forget-devices`) | Every paired device's key stops working, and so does the join link. The host prints a new link. Each device pairs again or takes the new link. |

`--forget-devices` makes a new link too, because a device that came in by the link, and every
bridge on another machine, holds the link's key, not one of its own. Forgetting only the paired
devices would leave those connected.

With a host already running, `bee-up` restarts it with the flag, on the port, data dir and reach
it was started with. The board itself survives either one. The host's log, `~/.bee/host.log`,
holds the join link, so `bee-up` keeps it readable only by you.

What to expect:

- **Off this machine, the board is HTTPS only.** Its certificate comes from the host itself, so
  each device trusts it once, from `/trust`. A fresh data dir is a fresh certificate, and every
  device trusts it again.
- **Your own machine needs no code** at `http://localhost:8233/`. Opened by its network name, it
  counts as another device and pairs like one.
- **A host restart keeps every key.** A paired tab left open shows `offline` in its bar while the
  host is down, and reconnects on its own. After `--forget-devices` it can't, and shows
  **Pair this screen again**.
- **A key belongs to one browser tab.** A new tab on the same device pairs again.
- **The host answers only to its own names**: `localhost`, the address a device used, and the
  network name it logs. Reached by any other name, it refuses, which stops a website from reaching
  it through a name of its own. If your network knows this machine by another name, add it with
  `--host-name <name>`.
- **On a phone, tap a Board card to move it**, then choose **Move to …**. Dragging works with a
  mouse.

## An agent with nothing installed

A Claude session can join the 🐝board by URL alone, with no bridge to build and no Java. The host
serves MCP over HTTP at `/mcp` and runs a bridge for each session there, so the session gets the
same tools, prompt and instructions as the stdio bridge.

This works where Claude's own HTTP client trusts the board: on the host's own machine, over plain
HTTP on loopback, and on a hosted board such as `bee.tractat.us`, whose certificate is a public
one. A teammate on your network can't join this way: Claude doesn't trust the certificate your
host made, so their session joins through the bridge, as in
[An agent on another machine](#an-agent-on-another-machine).

On the host's own machine, keep the kit's bridge where you can:
`claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'`, which `bee-up` prints. Each
session on that bridge keeps its own identity across a host restart. An HTTP session keeps its
identity too when it joined with a paired device's key, or with no key on this machine, under a
name someone chose: the host remembers which name and key each live session joined with. Two
sessions at one URL look alike, so neither keeps its identity, and every session on the host's
machine shares the keyless URL.

On the host's own machine, a URL needs no key. Register it for one folder only, never with
`--scope user`: every `claude` started anywhere on the machine, dispatched workers included,
would join the board and stay on it as a ghost for two minutes after it exits.

```sh
claude mcp add --transport http bee 'http://127.0.0.1:8233/mcp?name=<you>'
```

`?name=` names the session on the board, where it shows as `🤖 <name>`. Without it the session is
`🤖 claude`.

The board's **Join** panel offers the lines under **A Claude**, filled in for whoever opened the
page. On the host's own machine it offers the owner's lines: first the kit's
`claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'`, as `bee-up` prints it (with
your own path if you set `BEE_HOME`), then the one-folder URL line above. It never offers the
owner `--scope user`. On a teammate's page over your network it offers bee's bridge, `bee-mcp`,
with the join link in its `BEE_HOST`. Last, under "Using Codex?", it offers the line for a Codex
session ([bee with Codex](codex.md)).

What to expect:

- **`claude mcp add` refuses a name it already has.** It answers "MCP server bee already exists"
  and exits 1. To point bee at a new URL, run `claude mcp remove bee` first.
- **No `/clear` hook.** The hook talks to a bridge process on your machine, and this bridge runs on
  the host. A session that runs `/clear` keeps its identity until the host retires it.
- **A Claude that exits leaves without saying so.** Claude Code closes its stream and sends no
  goodbye, so the host waits two minutes, then departs the session as gone quiet.
- **The bridge lives on the host.** A host restart ends every such session, and the session's
  next call finds it gone. Reconnect from `/mcp` in Claude Code, or restart `claude`.

## An agent on another machine

A teammate's Claude session, on their own laptop, can join your 🐝board. `bee-join` sets this up
for them. By hand, the bridge takes the host's join link as its `BEE_HOST`.

1. Start the host reachable from your network (`bee-up`, or `bee-host --lan`), and copy the join
   link it prints: `https://192.168.1.5:8233/?k=…&ca=…`.
2. Send your teammate the link. They build the bridge and register it, as in
   [steps 1 and 2](#1-build-the-bridge), and add the link, pasted whole, to the bridge's `env`:

    ```json
    "env": { "BEE_HOST": "https://192.168.1.5:8233/?k=…&ca=…", "BEE_SESSION_NAME": "sam" }
    ```

3. They start a session. It joins your board as `agent:sam#…`, and you both see it in
   `bee_presence`.

`BEE_HOST` also takes `ws://127.0.0.1:<port>` for a host on the same machine, and a hosted board's
`https://` address. Off this machine it takes only an `https://` join link with its `ca=`. A
value it can't read stops the bridge at start-up, with a message that names `BEE_HOST`.

What to expect:

- **The bridge trusts your host alone.** It checks the host's certificate against the link's
  `ca=` and no other authority, so it needs no trust step, and a host with another certificate is
  refused: the bridge says to ask the board's owner for a fresh join link.
- **The key is in their config, and admits whoever holds it until you make a new link.** Treat
  the config like the link itself. The bridge's log names the host and says "with a join key"; it
  never prints the key, not even when a dial fails and the failure names the URL it dialled.
- **A host restart keeps the link.** Their bridge redials on its own, with the same `BEE_HOST`.
  It checks the link every few seconds, so a dropped Wi-Fi link is noticed and redialled within
  about 15 seconds.
- **After `--new-link` or `--forget-devices`, the old key no longer admits**, so their bridge is
  refused ([Cutting a device off](#cutting-a-device-off)). Send the new link, and have them update
  `BEE_HOST` and restart the bridge from `/mcp`.
- **If their machine can't find yours by name**, use the link with your machine's IP address in
  it, which `bee-up` prints too: `https://192.168.1.5:8233/?k=…&ca=…`. Some office networks don't
  pass `.local` names between laptops.
