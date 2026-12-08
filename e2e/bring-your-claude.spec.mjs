// Join's "A Claude" choice: the bar's Join control, switched to it, shows the line that points a viewer's own
// Claude session at this board. A keyed viewer on a `--lan` host's TLS page gets bee's bridge,
// given the join link with this tab's key and the host's CA pin, and their name, for every folder;
// the owner, on loopback, gets the kit's bridge line and a URL for one folder only. Each also gets a
// line for a Codex session.
//
// The keyed viewer opens a `--lan` host of its own at this machine's LAN address, over TLS, with
// the key from that host's join link.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Host, LAN, freePort } from './host.mjs';

const port = process.env.BEE_E2E_PORT;

const toggle = (page) => page.locator('#bar #join-toggle');
/** Opens Join and switches to "A Claude". */
async function openClaude(page) {
  await toggle(page).click();
  await page.locator('#join-claude').click();
}
const panel = (page) => page.locator('#bring-claude');
const command = (page) => page.locator('#bring-claude-command');

const folderCommand = (page) => page.locator('#bring-claude-folder-command');
const codexCommand = (page) => page.locator('#bring-claude-codex-command');

// A teammate's line on a TLS board: bee's bridge, for every folder on their machine, pinning the
// host's CA from the link it's given.
const bridgeVariables = (link, name) => `--env BEE_HOST='${link}' --env BEE_SESSION_NAME='${name}'`;
const bridgeLine = (link, name) => `claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user bee ${bridgeVariables(link, name)} -- bee-mcp`;
const bridgeCodexLine = (link, name) => `codex mcp add bee ${bridgeVariables(link, name)} -- bee-mcp`;
// The owner's: the kit's bridge, as bee-up prints it, then a URL for one folder only.
const KIT_LINE = "claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'";
const folderLine = (origin, query) => `claude mcp add --transport http bee '${origin}/mcp?${query}'`;
// A Codex session's: one run only for the owner.
const ownerCodexLine = (origin, query) =>
  `codex -c 'mcp_servers.bee.url="${origin}/mcp?${query}"'`;

async function openBoard(page, url) {
  await page.goto(url);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
}

test('the owner on loopback gets the kit line first and a one-folder URL, each copied by its own button', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await openBoard(page, '/?name=alex');
  await expect(panel(page)).toBeHidden();

  await openClaude(page);
  const folder = folderLine(`http://127.0.0.1:${port}`, 'name=alex');
  await expect(panel(page)).toBeVisible();
  await expect(command(page)).toHaveText(KIT_LINE);
  await expect(folderCommand(page)).toHaveText(folder);
  await expect(codexCommand(page)).toHaveText(ownerCodexLine(`http://127.0.0.1:${port}`, 'name=alex'));
  await expect(panel(page)).toContainText('the line bee-up printed');
  await expect(panel(page)).toContainText('/mcp__bee__whiteboard <topic>');
  await expect(panel(page)).not.toContainText('--scope user');
  await expect(page.locator('#bring-claude-unnamed')).toHaveCount(0);

  // "Copied." shows under the Claude lines, above the Codex one.
  expect(await page.evaluate(() => document.querySelector('#bring-claude-folder-line').nextElementSibling.id)).toBe('bring-claude-copied');
  await page.locator('#bring-claude-copy').click();
  await expect(page.locator('#bring-claude-copied')).toHaveText('Copied.');
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(KIT_LINE);

  await page.locator('#bring-claude-folder-copy').click();
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(folder);

  await page.locator('#bring-claude-codex-copy').click();
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(ownerCodexLine(`http://127.0.0.1:${port}`, 'name=alex'));
});

test.describe('a keyed viewer on a --lan host', LAN, () => {
  /** @type {Host} */
  let host;

  test.beforeAll(async () => {
    host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-bring-your-claude-')), ['--lan']);
    await host.start();
  });

  test.afterAll(async () => {
    await host?.stop();
  });

  test('gets bee\'s bridge with the join link in the line, its key only there', async ({ page, context, request }) => {
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);
    const link = new URL((await (await request.get(`${host.url}/invite`)).json()).numeric[0]);
    const key = link.searchParams.get('k');
    const pin = link.searchParams.get('ca');
    await openBoard(page, `${link.origin}/?name=sam&k=${key}`);
    // The key left the address bar as the page loaded; the line still has it.
    expect(page.url()).not.toContain(key);

    await openClaude(page);
    const joinsBy = `${link.origin}/?k=${key}&ca=${pin}`;
    const expected = bridgeLine(joinsBy, 'sam');
    await expect(command(page)).toHaveText(expected);
    await expect(folderCommand(page)).toHaveCount(0);
    await expect(codexCommand(page)).toHaveText(bridgeCodexLine(joinsBy, 'sam'));
    await expect(panel(page)).toContainText('This needs bee\'s bridge, bee-mcp');
    expect(await page.evaluate(() => window.isSecureContext)).toBe(true);

    expect(await page.evaluate(() => document.querySelector('#bring-claude-line').nextElementSibling.id)).toBe('bring-claude-copied');
    await page.locator('#bring-claude-copy').click();
    await expect(page.locator('#bring-claude-copied')).toHaveText('Copied.');
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(expected);

    // The key is in the panel's two lines, Claude's and Codex's, and nowhere else on the page.
    const html = await page.content();
    expect(html.split(key).length - 1).toBe(2);
    expect((await panel(page).innerHTML()).split(key).length - 1).toBe(2);
  });
});

test('an unnamed viewer gets the placeholder and is told so, and the panel closes', async ({ page }) => {
  await openBoard(page, '/');
  await openClaude(page);
  await expect(folderCommand(page)).toHaveText(folderLine(`http://127.0.0.1:${port}`, 'name=you'));
  await expect(page.locator('#bring-claude-unnamed')).toContainText('put your own name there');

  await page.keyboard.press('Escape');
  await expect(panel(page)).toBeHidden();
  await expect(toggle(page)).toHaveAttribute('aria-expanded', 'false');
  await openClaude(page);
  await page.locator('#join-close').click();
  await expect(panel(page)).toBeHidden();
});

test('a room screen offers no line', async ({ page }) => {
  await openBoard(page, '/?screen=e2e-room');
  await expect(toggle(page)).toHaveCount(0);
  await expect(page.locator('#join-panel')).toHaveCount(0);
  await expect(panel(page)).toHaveCount(0);
});
