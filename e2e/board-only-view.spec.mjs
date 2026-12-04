// The board-only view (tractat-us/bee#168): the board as the whole tab, for a projector or a
// shared screen. `?view=board` opens it, `f` toggles it (never from a field), and a tall Board
// zooms out to fit a 1280×720 tab with no scroll. Its own host (host.mjs), so the shared board's
// surfaces don't change what fits; a real bee-mcp bridge (agent.mjs) opens the surfaces. The host
// runs with --lan, so the owner's page on loopback has Join's join code, which `i` must not open.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

const BOARD = 'board-only-board';
const NOTE = 'board-only-note';

test.describe.configure({ mode: 'serial' });
test.use({ viewport: { width: 1280, height: 720 } });

let host;
let agent;

/** A Board of 3 columns of 9 cards each, the kind that overflowed a presenter's page. */
function tallBoard() {
  const columns = { todo: { title: 'To do' }, doing: { title: 'Doing' }, done: { title: 'Done' } };
  const items = {};
  const order = [];
  for (const column of Object.keys(columns)) {
    for (let n = 1; n <= 9; n++) {
      const id = `${column}-${n}`;
      items[id] = { label: `${columns[column].title} card ${n}`, detail: 'A line of detail under the card.', column };
      order.push(id);
    }
  }
  return { columns: { items: columns, order: Object.keys(columns) }, cards: { items, order } };
}

test.beforeAll(async () => {
  test.setTimeout(120_000);
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-only-')), ['--lan']);
  await host.start();
  agent = await startAgent('e2e-board-only', { port: host.port });
  await agent.call('bee_surface_open', {
    surfaceId: BOARD,
    title: 'The plan',
    components: [{ id: 'root', component: 'Board', columns: { '@path': '/columns' }, cards: { '@path': '/cards' } }],
    data: tallBoard(),
  });
  await agent.call('bee_surface_open', {
    surfaceId: NOTE,
    title: 'Say something',
    components: [
      { id: 'root', component: 'Column', children: ['say'] },
      { id: 'say', component: 'TextField', label: 'Say', value: { '@path': '/say' } },
    ],
    data: { say: '' },
  });
});

test.afterAll(async () => {
  await agent?.kill();
  if (host?.process) await host.stop();
});

const card = (page, id) => page.locator(`#board article.bee-card[data-surface-id="${id}"]`);
const view = (page) => page.evaluate(() => document.documentElement.getAttribute('data-view'));
const scrolls = (page) => page.evaluate(() => document.documentElement.scrollHeight > window.innerHeight);
const zoom = (page) => page.evaluate(() => Number(getComputedStyle(document.getElementById('board')).zoom));

async function open(page, path) {
  await page.goto(`${host.url}${path}`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  await expect(card(page, BOARD).locator('bee-board [data-column="done"]')).toBeVisible({ timeout: 10_000 });
}

test('?view=board hides the chrome and fits a tall Board in the tab with no scroll', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  expect(await view(page)).toBe('board');
  await expect(page.locator('#bar')).toBeHidden();
  await expect(page.locator('#details')).toBeHidden();
  await expect(page.locator('#history')).toBeHidden();
  // Full-bleed: the board spans the tab, not the normal view's 880px column.
  expect((await page.locator('#board').boundingBox()).width).toBeGreaterThan(1200);
  await expect.poll(() => scrolls(page)).toBe(false);
  const fitted = await zoom(page);
  expect(fitted).toBeLessThan(1);
  expect(fitted).toBeGreaterThanOrEqual(0.5);
  await page.screenshot({ path: test.info().outputPath('board-only-1280x720.png') });
});

test('f toggles the view and keeps it in the URL; Escape leaves it', async ({ page }) => {
  await open(page, '/?name=alex');
  expect(await view(page)).toBeNull();
  await expect(page.locator('#bar')).toBeVisible();
  // The normal view scrolls a board this tall: what the view is for.
  expect(await scrolls(page)).toBe(true);
  await page.screenshot({ path: test.info().outputPath('normal-1280x720.png') });

  await page.keyboard.press('f');
  expect(await view(page)).toBe('board');
  await expect(page.locator('#bar')).toBeHidden();
  expect(new URL(page.url()).searchParams.get('view')).toBe('board');
  expect(new URL(page.url()).searchParams.get('name')).toBe('alex');

  await page.reload();
  await expect(card(page, BOARD)).toBeVisible({ timeout: 15_000 });
  expect(await view(page)).toBe('board');

  await page.keyboard.press('f');
  expect(await view(page)).toBeNull();
  await expect(page.locator('#bar')).toBeVisible();
  expect(new URL(page.url()).searchParams.has('view')).toBe(false);

  await page.keyboard.press('f');
  await page.keyboard.press('Escape');
  expect(await view(page)).toBeNull();
});

test('f typed into a field types, and leaves the view as it is', async ({ page }) => {
  await open(page, '/?name=alex');
  const field = card(page, NOTE).locator('a2ui-basic-textfield input');
  await field.click();
  await page.keyboard.type('fff');
  await expect(field).toHaveValue('fff');
  expect(await view(page)).toBeNull();
  await expect(page.locator('#bar')).toBeVisible();
});

test('i shows who is attached over the board, never Join, and Escape hides them before leaving', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  await expect(page.locator('#bar')).toBeHidden();
  await page.keyboard.press('i');
  await expect(page.locator('#bar')).toBeVisible();
  await expect(page.locator('#peers li.bee-peer').first()).toBeVisible();
  // The revealed bar carries Join, but `i` leaves it closed: its join link isn't for the audience.
  await expect(page.locator('#bar #join-toggle')).toBeVisible();
  await expect(page.locator('#join-panel')).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(page.locator('#bar')).toBeHidden();
  expect(await view(page)).toBe('board');
  await page.keyboard.press('Escape');
  expect(await view(page)).toBeNull();
});

test('Escape with a panel open closes the panel and stays in the view', async ({ page }) => {
  await open(page, '/?name=alex');
  await page.locator('#bar #join-toggle').click();
  await expect(page.locator('#join-panel')).toBeVisible();
  await page.keyboard.press('f');
  expect(await view(page)).toBe('board');
  await page.keyboard.press('Escape');
  await expect(page.locator('#join-panel')).toBeHidden();
  expect(await view(page)).toBe('board');
  await page.keyboard.press('Escape');
  expect(await view(page)).toBeNull();
});

// The bee mark in the bar links to the docs (PageShell.DOCS_URL), in a new tab: a click never
// takes a presenter's tab off a live board. Routed, so the test never leaves the machine.
const DOCS = 'https://tractat-us.github.io/bee/';

test('the bee mark links to the docs in a new tab, and the board stays', async ({ page, context }) => {
  await context.route(`${DOCS}**`, (route) => route.fulfill({ contentType: 'text/html', body: '<title>bee docs</title>' }));
  await open(page, '/?name=alex');
  const brand = page.locator('#bar #brand');
  await expect(brand).toHaveAttribute('href', DOCS);
  await expect(brand).toHaveAttribute('target', '_blank');
  await expect(brand).toHaveAttribute('rel', /\bnoopener\b/);
  await expect(brand).toHaveAccessibleName('bee docs');
  await expect(brand).toHaveAttribute('title', 'bee docs');
  const [docs] = await Promise.all([context.waitForEvent('page'), brand.click()]);
  await docs.waitForLoadState();
  expect(docs.url()).toBe(DOCS);
  await docs.close();
  expect(new URL(page.url()).pathname).toBe('/');
  await expect(card(page, BOARD)).toBeVisible();
});

test('with focus on the bee mark in the revealed bar, f and Escape still work', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  await page.keyboard.press('i');
  await page.locator('#bar #brand').focus();
  await expect(page.locator('#bar #brand')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.locator('#bar')).toBeHidden();
  expect(await view(page)).toBe('board');

  await page.keyboard.press('i');
  await page.locator('#bar #brand').focus();
  await page.keyboard.press('f');
  expect(await view(page)).toBeNull();
  await expect(page.locator('#bar')).toBeVisible();
});

// Last: it closes the tall Board the tests above need.
// A board that gets shorter by itself holds its zoom, so it never moves under a presenter; the
// next refit, here the surface closing, grows it past full size to fill the tab.
test('a board that gets shorter holds its zoom until a surface closing grows it past full size', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  await expect.poll(() => zoom(page)).toBeLessThan(1);
  const shrunk = await zoom(page);
  // Each card loses its detail line, so the Board gets shorter within its surface.
  const noDetail = Object.fromEntries(tallBoard().cards.order.map((id) => [`/cards/items/${id}/detail`, '']));
  await agent.call('bee_surface_update', { surfaceId: BOARD, data: noDetail });
  await expect(card(page, BOARD).locator('bee-board li.card .detail')).toHaveCount(0);
  await page.waitForTimeout(500);
  expect(await zoom(page)).toBe(shrunk);
  await agent.call('bee_surface_close', { surfaceId: BOARD });
  await expect(card(page, BOARD)).toHaveCount(0);
  await expect.poll(() => zoom(page)).toBeGreaterThan(1);
  expect(await zoom(page)).toBeLessThanOrEqual(2);
  expect(await scrolls(page)).toBe(false);
});
