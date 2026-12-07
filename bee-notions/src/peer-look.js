// How a Notion shows a peer it names (Chat's authors, Poll's voters), as bee-web's PeerLook.kt shows
// one in the page's chrome: an agent as `🤖 <name>`, a person or the host as the name alone, and each
// in its own colour, the page's `--peer-0`… tokens. Keep the two in step: the same identity must
// read the same, in the same colour, in a card's header and in its Chat. One difference: the chrome
// adds an agent's short instance (`🤖 iain #6b3c`) while two agents it shows share a name
// (PeerLook.alike). A Notion has no view of the board's peers, so it shows the name alone; the whole
// identity is still its tooltip.
import { html } from 'lit';

/** How many colours peers are drawn in (PeerLook.HUES). */
export const HUES = 8;

/** What marks an agent's name (PeerLook.AGENT_MARK). */
export const AGENT_MARK = '🤖';

// The light scheme's tokens, as fallbacks for a page that doesn't define them.
const FALLBACK = ['#1d4ed8', '#c2410c', '#15803d', '#7e22ce', '#0e7490', '#be185d', '#854d0e', '#b91c1c'];

// An identity may end with its person, `@persona:z…` (PeerIdentity.kt, bee#302). A name may hold
// `@` itself, so the name is matched lazily and the person only as the whole suffix.
const IDENTITY = /^(agent|human|host):([^:#]+?)(?:#[0-9a-f]{8})?(?:@persona:z[1-9A-HJ-NP-Za-km-z]+)?$/;

/**
 * A peer as the page shows its name: `🤖 scout` for an agent, `sam` for a person. Anything that
 * isn't an identity shows as it is.
 */
export function peerLabel(peer) {
  const match = IDENTITY.exec(String(peer));
  if (!match) return String(peer);
  return match[1] === 'agent' ? `${AGENT_MARK} ${match[2]}` : match[2];
}

/**
 * A peer's colour slot, 0 to HUES - 1, from its name (PeerLook.hue): a person's agents take the
 * slot HUES / 2 on from theirs. Null for the host, or for anything that isn't an identity.
 */
export function peerHue(peer) {
  const match = IDENTITY.exec(String(peer));
  if (!match || match[1] === 'host') return null;
  const own = nameHash(match[2]) % HUES;
  return match[1] === 'agent' ? (own + HUES / 2) % HUES : own;
}

/**
 * FNV-1a over `name`'s UTF-16 units, then MurmurHash3's finalizer, unsigned: PeerLook.kt's
 * nameHash computes the same. Its pinned values: `human:iain` is 6, `agent:iain` 2, `human:alex` 3.
 */
function nameHash(name) {
  let hash = 0x811c9dc5;
  for (let i = 0; i < name.length; i += 1) {
    hash = Math.imul(hash ^ name.charCodeAt(i), 0x01000193);
  }
  hash = Math.imul(hash ^ (hash >>> 16), 0x85ebca6b);
  hash = Math.imul(hash ^ (hash >>> 13), 0xc2b2ae35);
  return (hash ^ (hash >>> 16)) >>> 0;
}

/** A peer's colour as an inline `color:` style, or nothing for one without a hue. */
export function peerColor(peer) {
  const hue = peerHue(peer);
  return hue === null ? '' : `color:var(--peer-${hue},${FALLBACK[hue]})`;
}

/**
 * A peer's name as a `span.who` in its colour, the whole identity its tooltip and `data-peer`, as
 * the page's chrome shows one (PeerLook.element). `style` is any further inline style.
 */
export function peerElement(peer, style = '') {
  const hue = peerHue(peer);
  return html`<span class="who" data-peer=${peer} data-hue=${hue ?? ''} title=${peer}
      style="${style};${peerColor(peer)}">${peerLabel(peer)}</span>`;
}
