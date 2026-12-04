// "Join": one control in the bar whose first choice, "A phone or laptop", shows the host's join
// link as a QR code, and whose second, "A Claude", the lines that bring a Claude session. Only a
// host started with --lan has a link to give, and it gives it only to its own machine, so these
// tests start one of their own beside the shared host, which isn't on the network. Elsewhere the
// phone choice says why there is no code, and what to do.
//
// The keyed viewer is reached by a LAN name, `bee-lan.test`, which Chromium resolves to 127.0.0.1
// (as in bring-your-claude.spec.mjs): the page takes itself for a LAN device holding a join link's
// key. The host sees 127.0.0.1 and asks for no key, so any key will do here.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Host, freePort } from './host.mjs';

const LAN_NAME = 'bee-lan.test';
test.use({ launchOptions: { args: [`--host-resolver-rules=MAP ${LAN_NAME} 127.0.0.1`] } });

const toggle = (page) => page.locator('#bar #join-toggle');
const panel = (page) => page.locator('#join-panel');
const phone = (page) => page.locator('#invite');
const claude = (page) => page.locator('#bring-claude');

/** @type {Host} */
let host;

test.beforeAll(async () => {
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-invite-')), ['--lan', '--host-name', LAN_NAME]);
  await host.start();
});

test.afterAll(async () => {
  await host?.stop();
});

async function openBoard(page, url) {
  await page.goto(url);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
}

/** Every request the page makes to the invite route, from now on. */
function inviteRequests(page) {
  const seen = [];
  page.on('request', (request) => {
    if (new URL(request.url()).pathname === '/invite') seen.push(request.url());
  });
  return seen;
}

test('the owner on loopback opens Join on the phone choice: a QR code of the join link, the link, and Copy', async ({ page, context, request }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  const links = await (await request.get(`${host.url}/invite`)).json();
  const link = links.numeric[0] ?? links.named;
  expect(link).toMatch(new RegExp(`^http://[^/]+:${host.port}/\\?k=[A-Za-z0-9_-]+$`));

  await openBoard(page, `${host.url}/?name=iain`);
  await expect(toggle(page)).toHaveText('Join');
  await expect(panel(page)).toBeHidden();
  await toggle(page).click();
  await expect(panel(page)).toBeVisible();
  await expect(toggle(page)).toHaveAttribute('aria-expanded', 'true');
  await expect(page.locator('#join-phone')).toHaveAttribute('aria-selected', 'true');
  await expect(phone(page)).toBeVisible();
  await expect(claude(page)).toBeHidden();
  await expect(page.locator('#invite-link')).toHaveText(link);
  await expect(phone(page)).toContainText('Scan to join on a phone or laptop on this network.');

  const qr = page.locator('#invite-qr');
  await expect(qr).toHaveAttribute('data-text', link);
  const box = await qr.boundingBox();
  expect(box.width).toBeGreaterThanOrEqual(280);
  expect(box.height).toBe(box.width);
  expect((await qr.locator('path').getAttribute('d')).length).toBeGreaterThan(1000);

  // The host's other links, small: its `.local` name among them, never the one the code carries.
  await expect(page.locator('#invite-others li')).toContainText([links.named]);
  await expect(page.locator('#invite-others')).not.toContainText(link);

  await page.locator('#invite-copy').click();
  await expect(page.locator('#invite-copied')).toHaveText('Copied.');
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(link);

  // The other choice: the lines that bring a Claude session, and no code.
  await page.locator('#join-claude').click();
  await expect(page.locator('#join-claude')).toHaveAttribute('aria-selected', 'true');
  await expect(claude(page)).toBeVisible();
  await expect(phone(page)).toBeHidden();
  await expect(page.locator('#bring-claude-command')).toBeVisible();
  await expect(page.locator('#bring-claude-folder-command')).toContainText('/mcp?name=iain');

  await page.keyboard.press('Escape');
  await expect(panel(page)).toBeHidden();
  await expect(toggle(page)).toHaveAttribute('aria-expanded', 'false');
  // Opening again shows the phone choice first, and × closes it.
  await toggle(page).click();
  await expect(phone(page)).toBeVisible();
  await expect(claude(page)).toBeHidden();
  await page.locator('#join-close').click();
  await expect(panel(page)).toBeHidden();
  // The control again closes it too.
  await toggle(page).click();
  await toggle(page).click();
  await expect(panel(page)).toBeHidden();
});

// A keyed page asks, since on a hosted board its owner is a keyed page too (bee#145); a LAN host
// refuses it, even from this machine by the LAN name, so its key goes no further.
test('a keyed viewer gets no code: the host refuses it the link, and the phone choice sends it to the board\'s computer', async ({ page }) => {
  const refused = page.waitForResponse((response) => new URL(response.url()).pathname === '/invite');
  await openBoard(page, `http://${LAN_NAME}:${host.port}/?name=sam&k=e2e-lan-key`);
  expect((await refused).status()).toBe(403);
  await toggle(page).click();
  await expect(page.locator('#invite-unreachable')).toHaveText(
    "Only the board's own computer can show a code to scan. Open Join there to bring in a phone.",
  );
  await expect(page.locator('#invite-qr')).toHaveCount(0);
  await page.locator('#join-claude').click();
  await expect(page.locator('#bring-claude-command')).toContainText('k=e2e-lan-key');
});

test('a room screen gets no Join, and never asks for the link', async ({ page }) => {
  const asked = inviteRequests(page);
  await openBoard(page, `${host.url}/?screen=e2e-room`);
  await expect(toggle(page)).toHaveCount(0);
  await expect(panel(page)).toHaveCount(0);
  expect(asked).toEqual([]);
});

test('on a host without --lan the phone choice says how to restart it, in place of a code', async ({ page }) => {
  // The shared host, Playwright's baseURL, is on loopback alone.
  const answered = page.waitForResponse((response) => new URL(response.url()).pathname === '/invite');
  await openBoard(page, '/?name=alex');
  expect((await answered).status()).toBe(404);
  await toggle(page).click();
  await expect(phone(page)).toBeVisible();
  await expect(page.locator('#invite-unreachable')).toHaveText(
    'This board answers only on this computer. To join from a phone on the same Wi-Fi, restart it with bee-up (without --local), or bee-host --lan.',
  );
  // Each command is set in code, so none breaks across lines.
  await expect(page.locator('#invite-unreachable code')).toHaveText(['bee-up', '--local', 'bee-host --lan']);
  await expect(page.locator('#invite-qr')).toHaveCount(0);
  await expect(page.locator('#invite-link')).toHaveCount(0);
});

test('a caller off loopback is refused the link, whatever header it sends', async ({ request }) => {
  const links = await (await request.get(`${host.url}/invite`)).json();
  const lan = links.numeric[0];
  test.skip(lan === undefined, 'This runner has no IPv4 address on a network, so no call can reach the host off loopback.');
  // Dialled at the machine's own LAN address, the TCP peer is that address, not loopback: a
  // header claiming loopback must not stand in for it.
  const key = new URL(lan).searchParams.get('k');
  const response = await fetch(new URL('/invite', lan), { headers: { 'X-Forwarded-For': '127.0.0.1' } });
  expect(response.status).toBe(403);
  expect(await response.text()).not.toContain(key);
});

// A proxy can hold a response back for ever (bee#209): the page gives up on the link after a few
// seconds and says so, rather than say "Asking…" for good.
test('a host that never answers for the link gets the couldn\'t-ask message, not "Asking…" for ever', async ({ page }) => {
  await page.route((url) => url.pathname === '/invite', () => {});
  await openBoard(page, '/?name=alex');
  await toggle(page).click();
  await expect(page.locator('#invite-unreachable')).toHaveText(
    "Couldn't ask the board for a join link. Reload the page to try again.",
    { timeout: 10_000 },
  );
});

// The ARIA tabs pattern: only the selected tab is in the Tab order, the arrows, Home and End switch
// tabs and move focus with them, and a pane with nothing to focus takes focus itself.
test('the arrow keys, Home and End switch Join\'s tabs, and focus follows', async ({ page }) => {
  await openBoard(page, '/?name=alex');
  await toggle(page).click();
  const phoneTab = page.locator('#join-phone');
  const claudeTab = page.locator('#join-claude');
  const selected = async (tab, other) => {
    await expect(tab).toHaveAttribute('aria-selected', 'true');
    await expect(tab).toHaveAttribute('tabindex', '0');
    await expect(tab).toBeFocused();
    await expect(other).toHaveAttribute('aria-selected', 'false');
    await expect(other).toHaveAttribute('tabindex', '-1');
  };
  await expect(phoneTab).toHaveAttribute('tabindex', '0');
  await expect(claudeTab).toHaveAttribute('tabindex', '-1');
  // On a host without --lan the phone pane holds only words, so it takes focus itself.
  await expect(page.locator('#invite-unreachable')).toBeVisible();
  await expect(phone(page)).toHaveAttribute('tabindex', '0');

  await phoneTab.focus();
  await page.keyboard.press('ArrowRight');
  await selected(claudeTab, phoneTab);
  await expect(claude(page)).toBeVisible();
  await expect(phone(page)).toBeHidden();
  await page.keyboard.press('ArrowRight');
  await selected(phoneTab, claudeTab);
  await expect(phone(page)).toBeVisible();
  await page.keyboard.press('ArrowLeft');
  await selected(claudeTab, phoneTab);
  await page.keyboard.press('Home');
  await selected(phoneTab, claudeTab);
  await page.keyboard.press('End');
  await selected(claudeTab, phoneTab);
});
