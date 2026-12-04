// The board-only view (tractat-us/bee#168): the board as the whole tab, for a projector or a
// shared screen. `?view=board` opens it, `f` toggles it (never from a field), and a tall Board
// zooms out to fit a 1280×720 tab with no scroll. Its own host (host.mjs), so the shared board's
// surfaces don't change what fits; a real bee-mcp bridge (agent.mjs) opens the surfaces.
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
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-only-')));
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
  const zoom = await page.evaluate(() => Number(getComputedStyle(document.getElementById('board')).zoom));
  expect(zoom).toBeLessThan(1);
  expect(zoom).toBeGreaterThanOrEqual(0.5);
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

test('i shows who is attached over the board, and Escape hides them before leaving', async ({ page }) => {
  await open(page, '/?name=alex&view=board');
  await expect(page.locator('#bar')).toBeHidden();
  await page.keyboard.press('i');
  await expect(page.locator('#bar')).toBeVisible();
  await expect(page.locator('#peers li.bee-peer').first()).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('#bar')).toBeHidden();
  expect(await view(page)).toBe('board');
  await page.keyboard.press('Escape');
  expect(await view(page)).toBeNull();
});
