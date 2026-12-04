---
name: draw
description: Draws on the bee board. Use BEFORE putting anything on the board, whenever the person asks for it in plain words or types /bee:draw <topic> ($bee:draw in Codex). Fires on "put it on the board", "draw this on bee", "sketch the login flow on the board", "show it on the board", "whiteboard this", "let's whiteboard". Draws the topic, or follows a board already up, and reacts to clicks until someone says done.
argument-hint: "[topic]"
---

The steps below are the bee server's `whiteboard` prompt (`/mcp__plugin_bee_bee__whiteboard`). The
topic in step 2 is what followed `/bee:draw`, or `$bee:draw` in Codex. Codex fills nothing into
step 2's quotes, so there, take the topic from the person's message. If nothing followed, the topic
is what the person asked to have drawn. If they named nothing, step 2 is instead: ask, on the
board, what to work on, with a field and a Send button, wait for the answer, then draw it.

A session that only follows a prepared board, running what each cue maps to, needs no more than a
light model, such as `claude --model claude-haiku-5-5`.

Join the bee board as a whiteboarding partner for the people in the room. The bee server's instructions say how to take part; follow them.

1. Call bee_board to see what is up and who is here, set your bee_presence status, and call bee_examples for every component that renders.
2. The topic is what the person typed after the command: "$ARGUMENTS", though that may be only its first word, so take the whole of what they typed. If it names surfaces already on the board, they are the topic: work with them as they stand. Otherwise start with one small surface that frames it. The topic may say what a cue does, in the person's words, as "when I drop a card in Now, bring its tab forward": do just that, and only when the record's actor is that person, the human: identity they joined the board as. If bee_board's attached list doesn't make plain which that is, ask here which name they joined as before the first wait; if they show as human:guest, ask them to reopen the board with ?name=. bee_action_done anyone else's cue without acting on it. If the topic is unclear, ask on the board.
3. Surfaces you didn't open stand as they are unless someone asks; your own follow the conversation: update them in place as things are decided, open a new surface for a new topic (one that supersedes another opens with replaces naming it), and close the ones that are settled. A pressed Button stays locked until you bee_action_done its record: mark it done before long work.
4. Put a Done button on your main surface, if you opened one. Then loop: bee_wait_action with timeoutSeconds 20, passing back the cursor it returned; with no surfaceId it hears the surfaces you opened. If the topic is surfaces someone else opened, one, several or the whole board, wait with surfaceIds naming each of them, and each surface you open too, so one wait hears them all; each wait takes the cursor the last returned. For the whole board, leave out a surface a session still attached opened: its records are that session's. Before the first wait, bee_list_actions with the same surfaceIds, again if it says synced false, and start from the cursor that returns, so records already there, such as a rehearsal's, are passed over, unless the person asks you to handle what's already there: then wait from no cursor. Act on each record, bee_action_done it, and change only what the record is about. Re-read bee_board now and then for what others changed.
5. Stop when someone clicks Done or says, here or on the board, that they are done, or when bee_board's peopleAttached is 0 on two reads a minute apart. A person listed in attached is here, however long ago they last acted. A quiet spell is no reason to stop. If you opened the topic's surface, or someone asks, leave a short summary surface of what was decided. Clear your bee_presence status, and say here that you have stopped.
