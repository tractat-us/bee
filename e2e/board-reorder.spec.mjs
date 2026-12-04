// Moving a Board card above or below another, in its own column or another: the drop lands where
// the pointer let go, every page shows the new order, and the record names the card it now sits
// above as `before` and the column it left as `from`, so a following session can see where it
// went, and tell a reorder (`from` is `column`) from an arrival. Each test writes records, so
// the spec runs its own host (host.mjs), and a real bee-mcp bridge (agent.mjs) opens the board and
// reads the records back.
import { test, expect, devices } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

test.describe.configure({ mode: 'serial' });

let host;
let agent;
let contexts = [];

test.beforeAll(async () => {
  test.setTimeout(120_000);
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-reorder-')));
  await host.start();
  agent = await startAgent('e2e-reorder', { port: host.port });
  // bee_wait_action claims through the claims link, so it must be up before a test waits.
  await expect.poll(() => agent.call('bee_board', {}).then((b) => b.claims), { timeout: 30_000 }).toBe('online');
});

test.afterEach(async () => {
  for (const context of contexts) await context.close();
  contexts = [];
});

test.afterAll(async () => {
  await agent?.kill();
  if (host?.process) await host.stop();
});

/** A Board with To do (c1, c2, c3) and Doing (c4). */
async function openBoard(surfaceId) {
  const card = (label, column) => ({ label, column });
  await agent.call('bee_surface_open', {
    surfaceId,
    title: 'Plan',
    components: [{ id: 'root', component: 'Board', columns: { '@path': '/columns' }, cards: { '@path': '/cards' } }],
    data: {
      columns: { items: { todo: { title: 'To do' }, doing: { title: 'Doing' } }, order: ['todo', 'doing'] },
      cards: {
        items: { c1: card('One', 'todo'), c2: card('Two', 'todo'), c3: card('Three', 'todo'), c4: card('Four', 'doing') },
        order: ['c1', 'c2', 'c3', 'c4'],
      },
    },
  });
}

async function open(browser, name, options = {}) {
  const context = await browser.newContext(options);
  contexts.push(context);
  const page = await context.newPage();
  await page.goto(`${host.url}/?name=${name}`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  return page;
}

const board = (page, id) => page.locator(`a2ui-surface[data-surface-id="${id}"] bee-board`);
const cardIn = (page, id, card) => board(page, id).locator(`[data-card="${card}"]`);
const shown = (page, id, column) => board(page, id).locator(`[data-column="${column}"] [data-card]`)
  .evaluateAll((cards) => cards.map((card) => card.dataset.card));

/** Drags `card` onto the top edge of `onto`, so it lands directly above it. */
async function dropAbove(page, id, card, onto) {
  await cardIn(page, id, card).dragTo(cardIn(page, id, onto), { targetPosition: { x: 12, y: 3 } });
}

test('a card dragged between two others sits there on every page, and its record names before', async ({ browser }) => {
  const id = 'reorder-within';
  await openBoard(id);
  const alex = await open(browser, 'alex');
  const sam = await open(browser, 'sam');
  await expect(cardIn(sam, id, 'c1')).toBeVisible({ timeout: 10_000 });

  const waited = agent.call('bee_wait_action', { surfaceId: id, timeoutSeconds: 30 });
  await dropAbove(alex, id, 'c1', 'c3');

  for (const page of [alex, sam]) {
    await expect.poll(() => shown(page, id, 'todo'), { timeout: 5_000 }).toEqual(['c2', 'c1', 'c3']);
  }
  const { record } = await waited;
  expect(record?.name).toBe('drop');
  expect(record?.context).toEqual({ card: 'c1', column: 'todo', from: 'todo', before: 'c3' });
  await agent.call('bee_action_done', { recordId: record.recordId, token: record.token });
});

test('a card dragged from another column lands between the two cards it was dropped between', async ({ browser }) => {
  const id = 'reorder-across';
  await openBoard(id);
  const alex = await open(browser, 'alex');
  const sam = await open(browser, 'sam');
  await expect(cardIn(sam, id, 'c4')).toBeVisible({ timeout: 10_000 });

  const waited = agent.call('bee_wait_action', { surfaceId: id, timeoutSeconds: 30 });
  await dropAbove(alex, id, 'c4', 'c2');

  for (const page of [alex, sam]) {
    await expect.poll(() => shown(page, id, 'todo'), { timeout: 5_000 }).toEqual(['c1', 'c4', 'c2', 'c3']);
    await expect.poll(() => shown(page, id, 'doing')).toEqual([]);
  }
  const { record } = await waited;
  expect(record?.context).toEqual({ card: 'c4', column: 'todo', from: 'doing', before: 'c2' });
  await agent.call('bee_action_done', { recordId: record.recordId, token: record.token });
});

test('on a phone, Move up in the tap menu puts the card above the one before it', async ({ browser }) => {
  const id = 'reorder-phone';
  await openBoard(id);
  const { defaultBrowserType, ...iPhone } = devices['iPhone 13'];
  const phone = await open(browser, 'alex', iPhone);
  const desk = await open(browser, 'sam');
  await expect(cardIn(desk, id, 'c2')).toBeVisible({ timeout: 10_000 });

  const waited = agent.call('bee_wait_action', { surfaceId: id, timeoutSeconds: 30 });
  await cardIn(phone, id, 'c2').tap();
  await cardIn(phone, id, 'c2').locator('.move button', { hasText: 'Move up' }).tap();

  for (const page of [phone, desk]) {
    await expect.poll(() => shown(page, id, 'todo'), { timeout: 5_000 }).toEqual(['c2', 'c1', 'c3']);
  }
  const { record } = await waited;
  expect(record?.context).toEqual({ card: 'c2', column: 'todo', from: 'todo', before: 'c1' });
  await agent.call('bee_action_done', { recordId: record.recordId, token: record.token });
});
