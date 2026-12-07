// Ask: one field with its own Send. Enter sends, and the session waiting on the board hears the
// text in the record, as it hears a Button's click; nothing is written to the surface's data.
// Shift-Enter starts a new line in a multiline Ask. The field and Send are one height, in a
// centred Row too, where a TextField and a Button are not. An Ask needs no label.
//
// The agent is a real bee-mcp bridge (agent.mjs). The page writes records, so the spec runs a host
// of its own (host.mjs).
import { test, expect } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startAgent } from './agent.mjs';
import { Host, freePort } from './host.mjs';

const host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-ask-')));
test.use({ baseURL: host.url, viewport: { width: 1280, height: 720 } });

const SEEN = { timeout: 10_000 };

let agent;

test.beforeAll(async () => {
  test.setTimeout(120_000);
  await host.start();
  agent = await startAgent('ask-scout', { port: host.port });
});

test.afterAll(async () => {
  if (agent) await agent.kill();
  if (host.process) await host.stop();
});

const ask = (page, surfaceId) => page.locator(`a2ui-surface[data-surface-id="${surfaceId}"] bee-ask`);
const field = (page, surfaceId) => ask(page, surfaceId).locator('[name="text"]');
const send = (page, surfaceId) => ask(page, surfaceId).locator('button[type="submit"]');

async function openPage(page) {
  await page.goto('/?name=alex');
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
}

/** The next record on `surfaceId` past everything already there, as a waiting session hears it. */
async function nextRecord(surfaceId, act) {
  const { cursor } = await agent.call('bee_list_actions', { surfaceId });
  const waited = agent.call('bee_wait_action', { surfaceId, cursor, timeoutSeconds: 20 });
  await act();
  const { record } = await waited;
  if (record) await agent.call('bee_action_done', { recordId: record.recordId, token: record.token });
  return record;
}

test('Enter sends, a blank field sends nothing, and the waiting session hears the text', async ({ page }) => {
  // No label: the bridge takes it and the page draws it.
  await agent.call('bee_surface_open', {
    surfaceId: 'questions',
    title: 'Questions',
    components: [{ id: 'root', component: 'Ask', placeholder: 'Ask a question' }],
  });
  await openPage(page);
  await expect(ask(page, 'questions')).toBeVisible(SEEN);
  await expect(page.locator('.bee-invalid-surface')).toHaveCount(0);
  // Its accessible name is its placeholder, with no label to give one.
  await expect(page.getByRole('textbox', { name: 'Ask a question' })).toBeVisible();
  await expect(send(page, 'questions')).toBeDisabled();

  // A blank Enter records nothing: the wait's first record is the question that follows it.
  const record = await nextRecord('questions', async () => {
    await field(page, 'questions').fill('   ');
    await field(page, 'questions').press('Enter');
    await field(page, 'questions').fill('Where do the docs live?');
    await field(page, 'questions').press('Enter');
  });
  expect(record?.name, 'the wait heard the question').toBe('ask');
  expect(record.context.text).toBe('Where do the docs live?');
  expect(record.context.id).toMatch(/^[0-9a-f]{32}$/);
  // A loopback page acts as its person's persona (bee#302).
  expect(record.actor).toMatch(/^human:alex@persona:z\w+$/);
  await expect(field(page, 'questions')).toHaveValue('');
  await expect(field(page, 'questions')).toBeFocused();

  // It writes nothing to the surface's data: the record is the whole message.
  const board = await agent.call('bee_board', {});
  const data = board.open.find((surface) => surface.surfaceId === 'questions')?.data ?? {};
  expect(data).toEqual({});
});

test('Shift-Enter starts a new line in a multiline Ask, and Enter sends both lines under its action', async ({ page }) => {
  await agent.call('bee_surface_open', {
    surfaceId: 'notes',
    title: 'Notes',
    components: [{ id: 'root', component: 'Ask', label: 'A note', action: 'note', multiline: true }],
  });
  await openPage(page);
  await expect(ask(page, 'notes')).toBeVisible(SEEN);
  await expect(page.getByRole('textbox', { name: 'A note' })).toBeVisible();

  const record = await nextRecord('notes', async () => {
    const box = field(page, 'notes');
    await box.click();
    await box.pressSequentially('line one');
    await box.press('Shift+Enter');
    await box.pressSequentially('line two');
    await expect(box).toHaveValue('line one\nline two');
    await box.press('Enter');
  });
  expect(record?.name).toBe('note');
  expect(record.context.text).toBe('line one\nline two');
});

test('the field and Send are one height in a centred Row, and the field takes the width', async ({ page }) => {
  await agent.call('bee_surface_open', {
    surfaceId: 'row',
    title: 'In a row',
    components: [
      { id: 'root', component: 'Card', child: 'line' },
      { id: 'line', component: 'Row', justify: 'center', align: 'center', children: ['q'] },
      { id: 'q', component: 'Ask', placeholder: 'Ask a question' },
    ],
  });
  await openPage(page);
  await expect(ask(page, 'row')).toBeVisible(SEEN);
  const input = await field(page, 'row').boundingBox();
  const button = await send(page, 'row').boundingBox();
  expect(Math.abs(input.height - button.height), `field ${input.height}px, Send ${button.height}px`).toBeLessThanOrEqual(0.5);
  expect(Math.abs(input.y - button.y)).toBeLessThanOrEqual(0.5);
  expect(input.width, 'the field takes the remaining width').toBeGreaterThan(button.width * 3);
});

test('a Questions tab: an Ask over a Board, for the screenshot', async ({ page }, testInfo) => {
  await agent.call('bee_surface_open', {
    surfaceId: 'questions-tab',
    title: 'Questions',
    components: [
      { id: 'root', component: 'Column', children: ['q', 'board'] },
      { id: 'q', component: 'Ask', placeholder: 'Ask the team a question' },
      { id: 'board', component: 'Board', columns: { '@path': '/columns' }, cards: { '@path': '/cards' } },
    ],
    data: {
      columns: { items: { asked: { title: 'Asked' }, answered: { title: 'Answered' } }, order: ['asked', 'answered'] },
      cards: {
        items: {
          c1: { label: 'Where do the docs live?', column: 'answered', detail: 'docs/ in the repo' },
          c2: { label: 'Who reviews the deploy?', column: 'asked' },
        },
        order: ['c1', 'c2'],
      },
    },
  });
  await openPage(page);
  await expect(ask(page, 'questions-tab')).toBeVisible(SEEN);
  await field(page, 'questions-tab').fill('Can a phone join without the app?');
  await page.screenshot({ path: testInfo.outputPath('ask.png') });
});

test('an Ask never waits on its last send: two questions record before either is handled', async ({ page }) => {
  await agent.call('bee_surface_open', {
    surfaceId: 'parallel',
    title: 'Questions',
    components: [{ id: 'root', component: 'Ask', placeholder: 'Ask a question' }],
  });
  await openPage(page);
  await expect(ask(page, 'parallel')).toBeVisible(SEEN);

  // Nobody claims or marks either record done, as a session still working on the first would not.
  await field(page, 'parallel').fill('First question?');
  await field(page, 'parallel').press('Enter');
  await field(page, 'parallel').fill('Second question?');
  await field(page, 'parallel').press('Enter');
  const texts = async () => (await agent.call('bee_list_actions', { surfaceId: 'parallel' })).records.map((r) => r.context.text);
  await expect.poll(texts, SEEN).toEqual(['First question?', 'Second question?']);
});
