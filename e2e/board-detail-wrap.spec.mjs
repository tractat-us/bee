// A Board card's `detail` is one muted line, cut with an ellipsis. A Board with `wrapDetail: true`
// shows every detail in full, wrapped, since on a shared screen nobody can hover to read the rest
// (bee#350). Two Boards, the same long detail on each: one wraps it, the other keeps one line.
// Its own host (host.mjs), so no other spec's surfaces share its board.
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

const WRAPPED = 'questions-wrapped';
const ONE_LINE = 'questions-one-line';
const ANSWER = 'The host listens on 8240 unless you pass --port; a hosted board is reached over https on 443, '
  + 'and the bridge finds either from the address in ~/.bee/mcp.json, so nothing else needs to know the port. '
  + 'If 8240 is taken, bee-up says which process holds it and leaves it alone.';

test.describe.configure({ mode: 'serial' });
test.use({ viewport: { width: 1280, height: 720 } });

let host;
let agent;

function board(surfaceId, extra) {
  return {
    surfaceId,
    title: 'Questions',
    components: [{ id: 'root', component: 'Board', columns: { '@path': '/columns' }, cards: { '@path': '/cards' }, ...extra }],
    data: {
      columns: { items: { answered: { title: 'Answered' } }, order: ['answered'] },
      cards: { items: { q1: { label: 'Which port does the host use?', column: 'answered', detail: ANSWER } }, order: ['q1'] },
    },
  };
}

test.beforeAll(async () => {
  test.setTimeout(120_000);
  host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-board-detail-wrap-')));
  await host.start();
  agent = await startAgent('e2e-board-detail-wrap', { port: host.port });
  for (const [surfaceId, extra] of [[ONE_LINE, {}], [WRAPPED, { wrapDetail: true }]]) {
    const opened = await agent.call('bee_surface_open', board(surfaceId, extra));
    expect(opened.isError ?? false).toBe(false);
  }
});

test.afterAll(async () => {
  await agent?.kill();
  if (host?.process) await host.stop();
});

const detail = (page, surfaceId) => page
  .locator(`#board article.bee-card[data-surface-id="${surfaceId}"] bee-board li[data-card="q1"] .detail`);

/** How [surfaceId]'s detail lays out: its height in lines, and whether any of its text is cut. */
const layout = (page, surfaceId) => detail(page, surfaceId).evaluate((el) => {
  const { height } = el.getBoundingClientRect();
  const lineHeight = parseFloat(getComputedStyle(el).lineHeight) || parseFloat(getComputedStyle(el).fontSize) * 1.2;
  return {
    lines: Math.round(height / lineHeight),
    cut: el.scrollWidth > el.clientWidth || el.scrollHeight > el.clientHeight,
  };
});

test('a Board with wrapDetail shows a long detail in full; without it, the detail stays one line', async ({ page }) => {
  await page.goto(`${host.url}/?name=alex`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  await expect(detail(page, WRAPPED)).toHaveText(ANSWER, { timeout: 10_000 });
  await expect(detail(page, ONE_LINE)).toHaveText(ANSWER);

  const wrapped = await layout(page, WRAPPED);
  const oneLine = await layout(page, ONE_LINE);
  expect(oneLine).toEqual({ lines: 1, cut: true });
  expect(wrapped.cut).toBe(false);
  expect(wrapped.lines).toBeGreaterThan(1);
  await page.screenshot({ path: test.info().outputPath('board-detail-wrap-1280x720.png'), fullPage: true });
});
