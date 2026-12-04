// The board-only view on a shared screen (tractat-us/bee#168): one Tabs surface of Boards in a
// 1920×1080 tab, as a presenter shared it. A short tab grows to fill the screen (never past 2×),
// a switch to a taller or shorter tab fits again, the surface's header is chrome that `i` brings
// back, and a tab's label reads at least as large as the cards under it. Its own host
// (host.mjs), so the shared board's surfaces don't change what fits; a real bee-mcp bridge
// (agent.mjs) opens the surface.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

const TABS = 'board-only-tabs';

test.describe.configure({ mode: 'serial' });
test.use({ viewport: { width: 1920, height: 1080 } });

let host;
let agent;

/** A Board of 3 columns with [perColumn] cards in each. */
function board(perColumn) {
  const columns = { todo: { title: 'To do' }, doing: { title: 'Doing' }, done: { title: 'Done' } };
  const items = {};
  const order = [];
  for (const column of Object.keys(columns)) {
    for (let n = 1; n <= perColumn; n++) {
      const id = `${column}-${n}`;
      items[id] = { label: `${columns[column].title} card ${n}`, column };
      order.push(id);
    }
  }
  return { columns: { items: columns, order: Object.keys(columns) }, cards: { items, order } };
}

test.beforeAll(async () => {
  test.setTimeout(120_000);
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-only-fit-')));
  await host.start();
  agent = await startAgent('e2e-board-only-fit', { port: host.port });
  await agent.call('bee_surface_open', {
    surfaceId: TABS,
    title: 'The talk',
    components: [
      { id: 'root', component: 'Tabs', tabs: [{ title: 'Short', child: 'short' }, { title: 'Tall', child: 'tall' }] },
      { id: 'short', component: 'Board', columns: { '@path': '/short/columns' }, cards: { '@path': '/short/cards' } },
      { id: 'tall', component: 'Board', columns: { '@path': '/tall/columns' }, cards: { '@path': '/tall/cards' } },
    ],
    data: { short: board(4), tall: board(24) },
  });
});

test.afterAll(async () => {
  await agent?.kill();
  if (host?.process) await host.stop();
});

const card = (page) => page.locator(`#board article.bee-card[data-surface-id="${TABS}"]`);
const tab = (page, title) => card(page).locator('a2ui-tabs .a2ui-tab-button', { hasText: title });
const scrolls = (page) => page.evaluate(() => {
  const root = document.documentElement;
  return root.scrollHeight > window.innerHeight || root.scrollWidth > window.innerWidth;
});
const zoom = (page) => page.evaluate(() => Number(getComputedStyle(document.getElementById('board')).zoom));

async function open(page, path) {
  await page.goto(`${host.url}${path}`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  await expect(card(page).locator('bee-board [data-column="done"]')).toBeVisible({ timeout: 10_000 });
}

/** The zoom once fitting settles: the same on two reads a moment apart. */
async function settled(page) {
  let last = -1;
  await expect.poll(async () => {
    const now = await zoom(page);
    const same = now === last;
    last = now;
    return same;
  }, { intervals: [200] }).toBe(true);
  return last;
}

test('a short Board grows to fill a 1920×1080 tab, no scroll either way, never past 2×', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  const grown = await settled(page);
  await page.screenshot({ path: test.info().outputPath('board-only-1920x1080.png') });
  expect(grown).toBeGreaterThan(1);
  expect(grown).toBeLessThanOrEqual(2);
  expect(await scrolls(page)).toBe(false);
  // It fills the tab: the board reaches well down it, not the lower third left empty.
  const bottom = await page.evaluate(() => document.getElementById('board').getBoundingClientRect().bottom);
  expect(bottom).toBeGreaterThan(1080 * 0.85);
});

test('switching to a taller tab shrinks the board to fit, and back to the shorter one grows it again', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  const short = await settled(page);
  expect(short).toBeGreaterThan(1);
  await tab(page, 'Tall').click();
  await expect(card(page).locator('bee-board li.card[data-card="done-24"]')).toBeAttached();
  await expect.poll(() => zoom(page)).toBeLessThan(1);
  expect(await settled(page)).toBeLessThan(1);
  expect(await scrolls(page)).toBe(false);
  await tab(page, 'Short').click();
  await expect.poll(() => zoom(page)).toBeGreaterThan(1);
  expect(await settled(page)).toBeCloseTo(short, 2);
  expect(await scrolls(page)).toBe(false);
});

test("the surface's header is hidden in the view, and i shows it with the bar", async ({ page }) => {
  await open(page, '/?name=alex');
  const head = card(page).locator('.bee-card-head');
  await expect(head).toBeVisible();
  await page.keyboard.press('f');
  await expect(head).toBeHidden();
  await page.keyboard.press('i');
  await expect(page.locator('#bar')).toBeVisible();
  await expect(head).toBeVisible();
  await expect(head.locator('.bee-card-title')).toHaveText('The talk');
  await page.keyboard.press('Escape');
  await expect(head).toBeHidden();
});

test("a tab's label is at least as large as a Board card's label, in either view", async ({ page }) => {
  const sizes = async () => ({
    tab: await tab(page, 'Short').evaluate((el) => parseFloat(getComputedStyle(el).fontSize)),
    card: await card(page).locator('bee-board li.card .label').first().evaluate((el) => parseFloat(getComputedStyle(el).fontSize)),
  });
  await open(page, '/?name=alex');
  const normal = await sizes();
  expect(normal.tab).toBeGreaterThanOrEqual(normal.card);
  await page.keyboard.press('f');
  const boardOnly = await sizes();
  expect(boardOnly.tab).toBeGreaterThanOrEqual(boardOnly.card);
});
