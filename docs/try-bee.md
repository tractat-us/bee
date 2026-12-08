# Try bee

You've seen bee, or someone sent you a link to their 🐝board, and you want to try it yourself. This
page gets you onto a board in a few minutes, from a Mac with Claude Code.

bee is one live board that a few people and their Claude sessions share. You talk and click; the
sessions draw on the board, read your clicks back and redraw. The board lives on one laptop, not
in the cloud, and it outlasts every session that touches it.

There are two ways in. **Joining** someone's board in a browser needs nothing installed;
bringing your Claude along needs bee. **Your own board** needs Homebrew, or a zip and an
Apple-silicon Mac.

## Join someone's 🐝board

You need the link the board's owner sent you. It looks like
`https://192.168.1.5:8233/?k=…&ca=…`.

1. Trust the board, once per device. The board makes its own HTTPS certificate, so your browser
   doesn't know it yet. Open the link's address with `/trust` after it, such as
   `https://192.168.1.5:8233/trust`. The browser warns that the connection isn't private: go
   past it, through **Show Details** in Safari or **Advanced** in Chrome. The page that opens
   offers one download for your device and the steps to trust it.

2. Add your name to the end of the link, `&name=<you>`, and open it in your browser. The board
   opens, and shows who else is on it, each name in a colour of its own. Without a name, you
   appear as `guest`.

3. Bring your Claude. Install bee, as in [Your own board](#your-own-board) step 1, then join with
   the whole link, in quotes:

    ```sh
    bee-join 'https://192.168.1.5:8233/?k=…&ca=…' --name <you>
    ```

    Claude needs no trust step: the link's `ca=` tells it which certificate is the board's.
    `bee-join` checks it can reach the board and prints the line that starts Claude on it:

    ```sh
    claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'
    ```

4. Give it something to draw:

    ```text
    /mcp__bee__whiteboard code-review
    ```

    Within half a minute your session puts a drawing and some questions on the board, on every
    screen at once. It shows there as 🤖 and your name. Click an answer and your session reacts.
    Talk to it as usual and it keeps the board current. Keep the topic to one word, or one
    hyphenated word: Claude Code may pass only the first word.

The link admits whoever holds it, across the owner's restarts, until they make a new one. If the
board goes offline for a moment, the owner probably restarted it. The page reconnects on its own,
and so does your session, as itself, with its cards still its own.

**A link to the hosted board**, `https://bee.tractat.us/#i=…`, asks your name, then lets you in,
for a day. Hosted bee is a test board for now, and forgets every device each time it restarts,
as it does on every update. If the page asks you to pair this screen again, ask someone on the
board for a new link, then copy a new line from **Join**'s **A Claude**.

## Your own 🐝board

1. Install bee with [Homebrew](https://brew.sh), on a Mac or on Linux:

    ```sh
    brew install tractat-us/tap/bee
    ```

    Type the whole name: plain `brew install bee` installs an unrelated tool. Homebrew brings the
    Java bee needs.

    Without Homebrew, use the kit, `bee-kit-darwin-arm64.zip` (about 113 MB), from whoever sent
    you here. It runs on Apple-silicon Macs only and carries its own Java. Unzip it and clear
    macOS's download quarantine, so the scripts may run:

    ```sh
    cd ~/Downloads                     # or wherever you saved it
    unzip bee-kit-darwin-arm64.zip
    cd bee-kit-darwin-arm64
    xattr -dr com.apple.quarantine .
    ```

    From the kit's folder, type `./bee-up` and `./bee-join` wherever this page says `bee-up` and
    `bee-join`.

2. Start your board:

    ```sh
    bee-up --name <you>
    ```

    It opens the board in your browser, prints a join link and copies it to your clipboard. Send
    that link to anyone you want on the board; they follow [Join someone's board](#join-someones-board).
    To bring your phone, press **Join** and scan its code. A phone trusts the board once before
    that, as in [Join someone's board](#join-someones-board) step 1: it opens the code's address
    with `/trust` after it.
    The first time, macOS asks whether `java` may accept incoming connections. Press **Allow**,
    or nobody else can reach you.

3. Start a Claude session on your board. `bee-up` prints the line; it looks like this:

    ```sh
    claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'
    ```

    Then type `/mcp__bee__whiteboard <topic>`, as in [Join someone's board](#join-someones-board).
    To pass it as a prompt instead, put it before `--mcp-config`, which takes every word after it
    as a config file. A session started this way keeps its place on the board through a restart.

4. Optional: to have bee in **every** Claude session you start, in any folder, add it once:

    ```sh
    claude mcp add --scope user --transport http bee 'http://127.0.0.1:8233/mcp?name=<you>'
    ```

    Every `claude` you start then joins your board, including one-off `claude -p` runs and any
    sessions your tools start for you, and each stays listed for two minutes after it exits.
    That suits a dashboard (next section); leave it out if you run many sessions at once.

The board is a folder, `~/.bee/host`. Stop it with `bee-up --stop`; `bee-up` brings it back,
with the same link, and everyone on it reconnects by themselves. To upgrade, stop it first, run
`brew upgrade tractat-us/tap/bee`, then `bee-up` again: a running board keeps running the old
version.

## Use it every day: one 🐝board for all your sessions

With bee in every session, the board becomes a dashboard for all the agents you have running. In
each repo's Claude session, type:

```text
/mcp__bee__checkin
```

Each session keeps one card on the board: what it's working on, how far it has got, and any
decision it needs from you, as buttons. Click an answer and that session acts on it. Press
**Done** or **Pause** on a card and that session stops checking in. Each card also says whether
its session is **listening** for your click, **working**, or has left; a card whose session has
left is greyed out.

For a design conversation, `/mcp__bee__whiteboard <topic>` draws a diagram and questions you
work through together.

One habit helps: when a session is waiting on the board, press **Esc** before you type to it.
Otherwise it may hold your message for up to 20 seconds.

## When it doesn't work

**The link won't open on a phone or another laptop.** bee needs one thing only: the other
device must reach port 8233 on the board's laptop. Two things on the way can stop it, and the
page can't see either from its side:

- Office and guest Wi-Fi networks often keep devices from reaching each other, even on the same
  network. The network drops the phone's traffic before it ever reaches the board's laptop.
- A managed laptop's firewall, one that lets in only the apps on its list, may block `java`,
  which runs the board.

A hosted board gets round both, since everyone reaches it over the internet: a
[link to the hosted board](#join-someones-board) at `bee.tractat.us` opens from any network.
Hosted bee is a test board for now, so ask whoever runs it for a link. Without one, a phone
hotspot that both devices join may work: the owner runs `bee-up` again, which prints a new
address, and sends the new link. If that fails too, each person runs
[their own board](#your-own-board).

**Nobody can reach your board.** macOS's firewall may be blocking `java`. Open System Settings →
Network → Firewall → Options and allow `java` incoming connections.

**The link has a name like `mylaptop.local` in it.** Use the one with numbers,
`https://192.168.…:8233/?k=…&ca=…`. Some networks don't pass `.local` names between laptops.

**The browser still warns after you trusted the board.** The board's owner started a fresh
board, with a new certificate. Trust it again from its `/trust` page.

**`bee-up` printed several links with numbers.** It prints one for each network your laptop is
on, and copies the first. A VPN or Docker adds networks the other laptops can't reach. Send the
link for the network you share with them: `ipconfig getifaddr en0` prints your Wi-Fi address on
most Macs.

**The page says it's offline and stays that way.** Reload it.

**Claude's bee tools stop working, and `/mcp` shows bee as failed.** The board was wiped or
moved, and your session still remembers the old one. Type `/mcp` in the session, pick `bee` and
reconnect it, or restart Claude.

**You want to start again from nothing.** On the board's laptop:

```sh
bee-up --stop
rm -rf ~/.bee/host
bee-up --name <you>
```

A fresh board has a fresh link: send it again, and restart each Claude session joined to the old
one.

## Safety

- **The 🐝board is encrypted on your network.** Every other device reaches it over HTTPS, with a
  certificate the board's laptop makes for itself, which each device trusts once. On the board's
  own laptop it stays plain HTTP, which never leaves that machine. Everyone on the board sees
  everything on it, so don't put secrets there.
- **The link is a key.** Anyone holding it gets onto the board, and so does anyone with
  `~/.bee/mcp.json` after `bee-join`, which contains it. Treat both like a password.
- **Cutting someone off** is one command on the board's laptop:

    | To | Run |
    |---|---|
    | Make the old link stop working | `bee-up --new-link` |
    | Cut off every device and session | `bee-up --forget-devices` |

    Either one prints a new link, and the board survives it. Send the new link to the people you
    still want on the board. To bring their Claude back, they run `bee-join` with the new link.

## Stop or uninstall

```sh
bee-up --stop                        # stop your board; it is kept for next time
claude mcp remove --scope user bee   # take bee out of Claude Code
rm -rf ~/.bee                        # delete your board, its keys and its logs
```

Then run `brew uninstall bee`, or delete the `bee-kit-darwin-arm64` folder. If you only joined
someone else's board, remove the certificate you trusted for it too: on a Mac, from Keychain
Access; on an iPhone, its profile, from Settings → General → VPN & Device Management.

## Going further

[Setting up bee in Claude Code](setup.md) covers running bee from a checkout, the `/clear` hook,
showing the board on a phone or a room screen, and how pairing and keys work.
[Presenting with bee](presenting.md) puts only the board on a shared screen, and has a Claude act
on your cues.
[The design](superpowers/specs/2026-11-06-bee-design.md) says why bee is built the way it is.
To show bee to a colleague, follow the five-minute [demo walkthrough](demo.md).
