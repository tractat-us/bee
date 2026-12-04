// A Board card's `busy`: while an agent works on a card it sets busy true, and the card shows a
// quiet working marker after its label, with aria-busy and the word "working" for screen readers.
// Reduced motion holds the marker still. Busy is display only: the card still opens its menu and
// moves. Clearing busy (false) removes the marker. Its own host (host.mjs), since it writes records.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

const BOARD = 'board-busy';

test.describe.configure({ mode: 'serial' });
test.use({ viewport: { width: 1280, height: 720 } });

let host;
let agent;

test.beforeAll(async () => {
  test.setTimeout(120_000);
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-busy-')));
  await host.start();
  agent = await startAgent('e2e-board-busy', { port: host.port });
  await agent.call('bee_surface_open', {
    surfaceId: BOARD,
    title: 'Questions',
    components: [{ id: 'root', component: 'Board', columns: { '@path': '/columns' }, cards: { '@path': '/cards' } }],
    data: {
      columns: { items: { asked: { title: 'Asked' }, answered: { title: 'Answered' } }, order: ['asked', 'answered'] },
      cards: {
        items: {
          q1: { label: 'Why does the build cache miss?', column: 'asked', detail: 'Looking into it', busy: true },
          q2: { label: 'Which port does the host use?', column: 'asked' },
        },
        order: ['q1', 'q2'],
      },
    },
  });
});

test.afterAll(async () => {
  await agent?.kill();
  if (host?.process) await host.stop();
});

const surface = (page) => page.locator(`#board article.bee-card[data-surface-id="${BOARD}"]`);
const card = (page, id) => surface(page).locator(`bee-board li[data-card="${id}"]`);
const column = (page, id) => surface(page).locator(`bee-board [data-column="${id}"]`);
const animation = (page, id) => card(page, id).locator('.busy-dot').evaluate((dot) => getComputedStyle(dot).animationName);

async function open(page) {
  await page.goto(`${host.url}/?name=alex`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  await expect(card(page, 'q1')).toBeVisible({ timeout: 10_000 });
}

test('a busy card shows a working marker and aria-busy; a card that is not busy shows neither', async ({ page }) => {
  await open(page);
  await expect(card(page, 'q1')).toHaveAttribute('aria-busy', 'true');
  await expect(card(page, 'q1').locator('.busy-dot')).toBeVisible();
  await expect(card(page, 'q1').locator('.busy-dot')).toHaveAttribute('aria-hidden', 'true');
  await expect(card(page, 'q1').locator('.busy')).toHaveText('working');
  await expect(card(page, 'q2')).not.toHaveAttribute('aria-busy', /.*/);
  await expect(card(page, 'q2').locator('.busy')).toHaveCount(0);
  // The marker pulses, unless reduced motion is asked for.
  expect(await animation(page, 'q1')).toBe('bee-board-busy');
  await page.screenshot({ path: test.info().outputPath('board-busy-light-1280x720.png') });
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.screenshot({ path: test.info().outputPath('board-busy-dark-1280x720.png') });
});

test('with reduced motion the marker holds still', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await open(page);
  await expect(card(page, 'q1').locator('.busy-dot')).toBeVisible();
  expect(await animation(page, 'q1')).toBe('none');
});

test('a busy card still opens its menu and moves', async ({ page }) => {
  await open(page);
  await card(page, 'q1').click();
  const move = card(page, 'q1').locator('button[data-move="answered"]');
  await expect(move).toBeEnabled();
  await move.click();
  await expect(column(page, 'answered').locator('[data-card="q1"]')).toBeVisible();
  await expect(card(page, 'q1')).toHaveAttribute('aria-busy', 'true');
});

test('clearing busy removes the marker and aria-busy', async ({ page }) => {
  await open(page);
  await expect(card(page, 'q1')).toHaveAttribute('aria-busy', 'true');
  const cleared = await agent.call('bee_surface_update', { surfaceId: BOARD, data: { '/cards/items/q1/busy': false } });
  expect(cleared.isError ?? false).toBe(false);
  await expect(card(page, 'q1').locator('.busy')).toHaveCount(0);
  await expect(card(page, 'q1')).not.toHaveAttribute('aria-busy', /.*/);
});
