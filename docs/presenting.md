# Presenting with bee

You're giving a talk or running a demo, and a bee board is what the room watches. You prepared it
ahead of time: a few cards you move as you go. You want the board, and only the board, on the
shared screen, your phone in your hand to move cards from, and a Claude doing the busywork each
time you move one. This page sets that up.

In short:

1. Ask a Claude to draw your board ahead of time.
2. On the shared screen, press `f`: the board fills the tab, and nothing else shows.
3. Scan **Join**'s code with your phone, before you share your screen.
4. Start a Claude that follows the board, and tell it what each move means.

Each step stands alone: a board on a shared screen needs only the first two.

## Prepare the board

A board you present from is drawn like any other. Ask a Claude session for it, the day before:
"put my talk on the board: one tab per section, each with columns Next, Now and Done, and a card
for each point." It stays up after that session ends, through restarts, until someone closes it.

A card's detail, the muted text under its label, shows as one line, cut short. Nobody watching
can hover to read the rest, so for a board whose details the room should read in full, such as
the answers on a Questions board, ask for the board with `wrapDetail` set.

To change it later, for instance from a file you keep the talk in, ask the session to **update
the surface in place**. That keeps the surface's id, the name a session uses to find it. Never
let it close the surface and open a new one: a Claude following the old id stops hearing you.
[Tools and prompts](tools.md) says how `bee_surface_update` redraws a surface whole.

## Show only the board

On the screen you share, press `f`, or open the board with `?view=board` on the end of its
address. This is the **board-only view**:

- The bar, the history strip and the surfaces' headers go. The board fills the tab, and its
  surfaces share the width.
- The board zooms to fit the tab with no scrolling: a short board grows, up to twice its size,
  and a tall one shrinks.
- It holds still while you present. It refits when you switch a tab, a surface opens or closes,
  or the window changes size. In between, moving a card leaves it be, unless the board no longer
  fits; then it shrinks.
- Press `i` to show who is on the board, over it, without moving it. **Join** stays closed.
- `Escape` hides that again. Pressed once more, it leaves the view, and so does `f`.

A reload keeps the view. There is no button for it on the page, by design: the board is the
screen.

## Bring your phone

Your phone can move cards while your laptop shows the board. Open the board on the laptop that
runs it, press **Join**, and scan the code under **A phone or laptop**. Do this before you share
your screen ([why](#whats-safe-on-a-shared-screen)).

- **A board on your laptop** has to be reachable from your network: start it with plain
  `bee-up`, not `bee-up --local`. With `--local`, **Join** says so instead of showing a code. The
  phone has to be on the same Wi-Fi as the laptop. A phone hotspot helps where office Wi-Fi
  keeps devices apart ([Try bee](try-bee.md#when-it-doesnt-work)).
- **On a hosted board**, any page on the board can show the code, and the phone can be on any
  network. The phone asks for a name: type the one you use on the laptop.

On the phone, tap a card, then choose **Move to …**.

A Claude that follows you heeds only you, by name, so give the phone the name you gave the
laptop. A phone that scanned a board on your laptop joins as `guest`: add `?name=<you>` to the
address on the phone and reload. It stays on the board.

## Let a Claude follow your cues

A *following* session waits on your board and does what you said each move means, and nothing
else. It doesn't redraw your cards, and it skips the moves you made in rehearsal. Start it on the
laptop that runs the board:

```sh
claude --model claude-haiku-5-5 "/mcp__bee__whiteboard <surfaceId> When I drop a card in Now, put up a short surface with that card's notes. When I drop it in Done, close that surface." --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'
```

- **`<surfaceId>`** is your board's id. The session that drew it can tell you. If your board has
  more than one surface, such as the talk and a Questions surface, put one id here and name them
  all with the cues, as "Follow talk and questions." or "Follow the whole board." The session
  follows them all at once, and hears a move on any of them as soon as you make it.
- **The cues** go in the session's first message, in your own words: after the id, in the
  prompt that starts it, as here, or as the first thing you type once it's running. The command
  may pass on only the id, but the session reads the whole message. Don't rely on a flag such as
  `--append-system-prompt` for them: it can be lost when the session is launched in the
  background, and then the session finds no cue in any move.
- **A light model is enough.** The work is mechanical, and a light model's shorter turns bring
  each action sooner after you move a card.
- **The prompt goes before `--mcp-config`**, which takes every word after it as a config file.
  The rest is the line `bee-up` prints. If you added bee with `claude mcp add` instead, leave out
  `--mcp-config ~/.bee/mcp.json`.

It acts only on a move made under the name it knows you by. Anyone else's move isn't a cue. If it
can't tell which person on the board is you, it asks in the terminal before it starts. Dropping a
card back where it was records nothing, so it isn't a cue. Moving a card up or down within its
column does record a drop, but its `from` equals its `column`: that's a reorder, not a cue. A
quiet stretch doesn't stop it. It stops when you tell it you're done, on the board or in its
terminal, or when no person is left on the board.

With [the Claude Code plugin](plugin.md), the prompt is `/bee:draw <surfaceId>` followed by the
cues, and the line needs no `--mcp-config`.

## What's safe on a shared screen

- **The board-only view shows nothing of Join**, even with `i`. Present from it and nobody
  watching sees a code or a key.
- **Join's code is a way in.** If it's on screen when you share:
  - for a board on your laptop, someone watching from elsewhere, on a video call, usually can't
    reach your network, so the code does nothing for them. Someone in the room on the same
    Wi-Fi can scan it and join, and keep coming back until you run `bee-up --new-link`.
  - for a hosted board, anyone who scans it joins, from anywhere, for a day.
- **Join's A Claude line holds your key.** Never share a screen with it open.
- **A board on your laptop travels over plain HTTP**, so anyone on your network can read it.
  Don't put on it anything you wouldn't say to the room.

To shut out someone who got onto a board on your laptop, [Try bee](try-bee.md#safety) has the one
command.
