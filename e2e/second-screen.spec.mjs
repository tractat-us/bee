// A second screen pairs and joins (Task 10, spike 7; spec §5.7).
//
// The "remote" page opens a `--lan` host at this machine's LAN address, over TLS, as a phone in
// the room would, so the host sees a device off loopback, which needs a key. The page shows a code
// and nothing of the board until a person on the laptop, on loopback, types that code, and then
// joins with the key it was given.
import { test, expect, devices, webkit } from '@playwright/test';
import { existsSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Host, LAN, LAN_ADDRESS, freePort } from './host.mjs';

// The tests pair devices and read the seeded fixtures back, so this spec runs a seeded host of its
// own, which also keeps its pairing requests off every other spec's board (bee#74).
//
// Every remote page here comes from this machine's one LAN address, which the host limits as it
// would a phone (Pairing): one pairing at a time, one per COOLDOWN, and a fifth of the hour's
// budget. So the host allows 100 join requests an hour, 20 from one address, each pairing waits
// out the last one's cooldown ([pairingTurn]), and a page told to wait asks again ([codeShown]).
const host = new Host(await freePort(), mkdtempSync(join(tmpdir(), 'bee-second-screen-')), ['--lan', '--join-requests-per-hour', '100']);
test.use({ baseURL: host.url });

/** Pairing.COOLDOWN, and a margin. */
const COOLDOWN_MS = 10_500;
let lastPairing = 0;

/** Waits until this machine's LAN address may open a pairing again, and marks it opened now. */
async function pairingTurn() {
  const wait = lastPairing + COOLDOWN_MS - Date.now();
  if (wait > 0) await new Promise((resolve) => setTimeout(resolve, wait));
  lastPairing = Date.now();
}

/**
 * Waits for [page]'s pairing code. A pairing the last test left open still holds the address's
 * one place until the host ends it, so a page told to wait asks again, as a person would.
 */
async function codeShown(page) {
  await expect(async () => {
    const again = page.locator('#pairing-again');
    if (await again.isVisible()) {
      lastPairing = Date.now();
      await again.click();
    }
    await expect(page.locator('#pairing-code')).toHaveText(/^[0-9]{6}$/, { timeout: 3_000 });
  }).toPass({ timeout: 45_000, intervals: [2_000] });
}

let contexts = [];

test.beforeAll(async () => {
  test.setTimeout(240_000);
  await host.start();
  host.seed();
});

test.afterAll(async () => {
  if (host.process) await host.stop();
});

test.afterEach(async () => {
  for (const context of contexts) await context.close();
  contexts = [];
});

/**
 * Opens the page as a room screen named `screen`, at the LAN address, logging every socket it
 * opens and every request it makes.
 */
async function openRemote(browser, screen) {
  const context = await browser.newContext();
  contexts.push(context);
  const page = await context.newPage();
  const sockets = [];
  const requests = [];
  page.on('websocket', (ws) => sockets.push(new URL(ws.url())));
  page.on('request', (r) => requests.push({ url: new URL(r.url()), method: r.method(), accept: r.headers()['accept'] }));
  await pairingTurn();
  await page.goto(host.lanUrl(`/?screen=${screen}`));
  await codeShown(page);
  return { page, sockets, requests };
}

/** Opens the page on the laptop, from 127.0.0.1, as `name`. */
async function openLaptop(browser, name = 'iain') {
  return (await openTappedLaptop(browser, name)).page;
}

/**
 * Opens the page on the laptop as `name`, keeping every board frame it sends (`up`) and receives
 * (`down`) as bytes, so a test can search what crossed the wire.
 */
async function openTappedLaptop(browser, name) {
  const context = await browser.newContext();
  contexts.push(context);
  const page = await context.newPage();
  const frames = { up: [], down: [] };
  await page.routeWebSocket(/\/ws\/board/, (ws) => {
    const server = ws.connectToServer();
    ws.onMessage((m) => {
      frames.up.push(Buffer.from(m));
      server.send(m);
    });
    server.onMessage((m) => {
      frames.down.push(Buffer.from(m));
      ws.send(m);
    });
  });
  await page.goto(`/?name=${name}`);
  await expect(page.locator('#status')).toHaveText(/^online/, { timeout: 15_000 });
  return { page, frames };
}

/** How many of `frames` carry `text`. The board's wire is CBOR, which keeps a string's UTF-8 bytes whole. */
const carrying = (frames, text) => frames.filter((frame) => frame.includes(Buffer.from(text))).length;

const code = (page) => page.locator('#pairing-code');

/** The join request naming `screen`, on the laptop's board. */
const request = (page, screen) =>
  page.locator('a2ui-surface[data-surface-id^="bee-pair-"]').filter({ hasText: `"${screen}"` });

/** Types the remote page's code into its join request on the laptop, and admits it. */
async function admit(laptop, remote, screen) {
  await expect(code(remote.page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
  const shown = await code(remote.page).textContent();
  const joining = request(laptop, screen);
  await joining.locator('a2ui-basic-textfield input').fill(shown);
  await joining.getByRole('button', { name: 'Admit' }).click();
  await expect(remote.page.locator('#status')).toHaveText(`online as ${screen}`, { timeout: 15_000 });
}

test('keyless remote page shows a code and no board', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-a');

  await expect(code(remote.page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
  const shown = await code(remote.page).textContent();
  await expect(remote.page.locator('#pairing-prompt')).toHaveText('Enter this code on the board to join');
  // The laptop's board asks for the code, and names the device, without showing the code.
  await expect(request(laptop, 'room-a')).toContainText('enter the code it shows', { timeout: 10_000 });
  await expect(request(laptop, 'room-a')).toContainText(`From ${LAN_ADDRESS}`);
  expect(await laptop.locator('body').innerText()).not.toContain(shown);

  // Nothing of the board reached the remote page: no surface, no record, no status, and no
  // socket at all. Pairing is plain requests by poll (bee#209), never a stream.
  await expect(remote.page.locator('a2ui-surface')).toHaveCount(0);
  await expect(remote.page.locator('#status')).toHaveCount(0);
  await expect(remote.page.locator('#records')).toHaveCount(0);
  expect(remote.sockets).toEqual([]);
  const pairing = remote.requests.filter((r) => r.url.pathname === '/pair');
  expect(pairing.map((r) => r.method), 'one pairing opened, never reopened').toEqual(['POST']);
  await expect.poll(() => remote.requests.filter((r) => r.url.pathname === '/pair/poll').length, { timeout: 10_000 }).toBeGreaterThan(1);
  for (const r of remote.requests) expect(r.accept ?? '').not.toContain('text/event-stream');

  // Admitted, so its pairing holds no place a later test needs: one address has one waiting at a time.
  await admit(laptop, remote, 'room-a');
});

// bee#209: a TLS-inspecting proxy at work held the pairing stream back until it ended, so the page
// waited for ever. Here every event stream the page might open is held the same way, sent nothing:
// the page still shows its code and is admitted, since it pairs by plain requests.
test('a page whose event streams are held back still pairs', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const context = await browser.newContext();
  contexts.push(context);
  await context.route('**/*', (route) =>
    route.request().headers()['accept']?.includes('text/event-stream') ? new Promise(() => {}) : route.continue(),
  );
  const page = await context.newPage();
  await pairingTurn();
  await page.goto(host.lanUrl('/?screen=room-held'));
  await codeShown(page);

  await admit(laptop, { page }, 'room-held');
});

// A TLS-inspecting proxy may answer with a page of its own, a 200 that isn't the host's. The page
// says it couldn't get a code, rather than freeze. Then, polls answered that way are asked again,
// and the pairing still completes once the host's own answers get through.
test('a proxy page in place of the host answer is a failed request, not a frozen page', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const context = await browser.newContext();
  contexts.push(context);
  const proxyPage = { status: 200, contentType: 'text/html', body: '<html><body>Acceptable use policy</body></html>' };
  await context.route(/\/pair(\?|$)/, (route) => route.fulfill(proxyPage), { times: 1 });
  let interstitials = 2;
  await context.route(/\/pair\/poll$/, (route) => (interstitials-- > 0 ? route.fulfill(proxyPage) : route.continue()));
  const page = await context.newPage();
  await page.goto(host.lanUrl('/?screen=room-proxy'));

  await expect(page.locator('#pairing-prompt')).toHaveText("Couldn't get a code from the host.", { timeout: 15_000 });
  await pairingTurn();
  await page.locator('#pairing-again').click();
  await codeShown(page);
  await admit(laptop, { page }, 'room-proxy');
  expect(interstitials, 'rig: polls met the proxy page first').toBeLessThan(0);
});

// bee#212: someone joining from elsewhere sends the code by chat, so copying it is the main thing
// they do with it. One click selects the whole code, the copy is the six digits alone, and pasted
// into the join request it admits. The paste event reads what the clipboard really holds.
test('one click selects the code, and a copy is its six digits alone', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-copy');
  await expect(code(remote.page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
  const shown = await code(remote.page).textContent();

  await code(remote.page).click();
  expect(await remote.page.evaluate(() => window.getSelection().toString())).toBe(shown);
  await remote.page.keyboard.press('ControlOrMeta+C');

  const joining = request(laptop, 'room-copy');
  const field = joining.locator('a2ui-basic-textfield input');
  const pasted = laptop.evaluate(() => new Promise((resolve) => {
    document.addEventListener('paste', (e) => resolve(e.clipboardData.getData('text/plain')), { once: true, capture: true });
  }));
  await field.focus();
  await laptop.keyboard.press('ControlOrMeta+V');
  expect(await pasted).toBe(shown);
  await joining.getByRole('button', { name: 'Admit' }).click();
  await expect(remote.page.locator('#status')).toHaveText('online as room-copy', { timeout: 15_000 });
});

// A phone's WebKit sends no mouse events for a tap on an element nothing listens to, so
// `user-select: all` alone selects nothing there (bee#212). Chromium selects either way, and the
// project's CA trust is a Chromium flag, so this test drives WebKit itself, which takes the host's
// certificate unchecked. CI installs Chromium only, so it runs wherever WebKit is installed.
test('one tap on a phone selects the code', LAN, async ({ browser }) => {
  test.skip(!existsSync(webkit.executablePath()), 'WebKit is not installed');
  const laptop = await openLaptop(browser);
  const phone = await webkit.launch();
  try {
    const context = await phone.newContext({ ...devices['iPhone 15'], ignoreHTTPSErrors: true });
    const page = await context.newPage();
    await pairingTurn();
    await page.goto(host.lanUrl('/?screen=room-tap'));
    await codeShown(page);
    await expect(code(page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
    const shown = await code(page).textContent();

    await code(page).tap();
    await expect.poll(() => page.evaluate(() => window.getSelection().toString())).toBe(shown);

    // Admitted, so its pairing holds no place a later test needs.
    const joining = request(laptop, 'room-tap');
    await joining.locator('a2ui-basic-textfield input').fill(shown);
    await joining.getByRole('button', { name: 'Admit' }).click();
    await expect(joining).toHaveCount(0, { timeout: 10_000 });
  } finally {
    await phone.close();
  }
});

// A code typed or pasted with spaces in and around it still admits (bee#212).
test('a code entered with spaces admits', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-spaced');
  await expect(code(remote.page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
  const shown = await code(remote.page).textContent();

  const joining = request(laptop, 'room-spaced');
  await joining.locator('a2ui-basic-textfield input').fill(` ${shown.slice(0, 3)} ${shown.slice(3)} `);
  await joining.getByRole('button', { name: 'Admit' }).click();
  await expect(remote.page.locator('#status')).toHaveText('online as room-spaced', { timeout: 15_000 });
});

test('typing the code on the laptop admits the remote page', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-b');

  await admit(laptop, remote, 'room-b');
  // The remote page holds the board now, fixtures and all, and the request is gone.
  await expect(remote.page.locator('#pairing')).toHaveCount(0);
  await expect(remote.page.locator('a2ui-surface[data-surface-id="typing"]')).toBeVisible();
  await expect(request(laptop, 'room-b')).toHaveCount(0, { timeout: 10_000 });
});

test('page reached at the LAN address connects back to it, over TLS', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-c');

  await admit(laptop, remote, 'room-c');
  const board = remote.sockets.filter((url) => url.pathname === '/ws/board');
  expect(board.length).toBeGreaterThan(0);
  for (const url of remote.sockets) {
    expect(url.hostname).toBe(LAN_ADDRESS);
    expect(url.protocol).toBe('wss:');
  }
  // The board socket carries the key pairing gave the page.
  for (const url of board) expect(url.searchParams.get('k')).toMatch(/^[A-Za-z0-9_-]{43}$/);
});

// A person's page opens a claims link, to propose its person's answers to orphan decisions; a
// screen's page opens none (spec §6.4, A7). This pins that: a screen never dials /ws/claims or
// proposes a claim.
test('a screen peer never proposes a claim', LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-d');
  await admit(laptop, remote, 'room-d');

  // The screen acts, as anyone on the board may: its click is a record, and no claim.
  const press = remote.page.locator('a2ui-surface[data-surface-id="records"]').getByRole('button', { name: 'Press' });
  await press.click();
  await expect(laptop.locator('#records li[data-surface-id="records"]').last()).toHaveText(/^room-d press on press-button/, {
    timeout: 5_000,
  });
  await remote.page.waitForTimeout(1_000);
  expect(remote.sockets.map((url) => url.pathname)).not.toContain('/ws/claims');
});

// §5.7: "The code itself is never written to the board". Live typing syncs a bound field as it is
// typed, so the join request's code field must stay on the page that types it: the code leaves
// that page only inside the admit record.
test('a code typed but not yet admitted stays on the page that typed it', LAN, async ({ browser }) => {
  const typist = await openTappedLaptop(browser, 'iain');
  const watcher = await openTappedLaptop(browser, 'sam');
  const remote = await openRemote(browser, 'room-e');

  await expect(code(remote.page)).toHaveText(/^[0-9]{6}$/, { timeout: 15_000 });
  const shown = await code(remote.page).textContent();
  const joining = request(typist.page, 'room-e');
  await joining.locator('a2ui-basic-textfield input').pressSequentially(shown, { delay: 40 });
  // Well past live typing's 150 ms debounce: a synced field would have been written by now.
  await typist.page.waitForTimeout(1_500);
  const upBeforeAdmit = carrying(typist.frames.up, shown);
  const downBeforeAdmit = carrying(watcher.frames.down, shown);
  const watcherField = await request(watcher.page, 'room-e').locator('a2ui-basic-textfield input').inputValue();

  // The control: Admit sends the code inside the record, from the typing page's own data model,
  // and the watcher's tap sees it arrive.
  await joining.getByRole('button', { name: 'Admit' }).click();
  await expect(remote.page.locator('#status')).toHaveText('online as room-e', { timeout: 15_000 });
  await expect.poll(() => carrying(watcher.frames.down, shown), { timeout: 5_000 }).toBeGreaterThan(0);

  expect(upBeforeAdmit, 'frames the typing page sent with the code in them, before Admit').toBe(0);
  expect(downBeforeAdmit, 'frames another page received with the code in them, before Admit').toBe(0);
  expect(watcherField).toBe('');
});

// A person's page opens a claims link, to propose its person's answers to orphan decisions (spec
// §6.4). Reached over the LAN, it carries the same key and board as the board socket, or a LAN host
// would refuse it. Since #280 a claims link proves a device key, which a browser signs with
// WebCrypto, so this needs the secure context TLS gives a LAN page (#282).
test("a person's page dials /ws/claims with its key and board", LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-h');
  await admit(laptop, remote, 'room-h');
  const key = await remote.page.evaluate(() => sessionStorage.getItem('bee.lan.key'));

  const context = await browser.newContext();
  contexts.push(context);
  const person = await context.newPage();
  const sockets = [];
  person.on('websocket', (ws) => sockets.push(new URL(ws.url())));
  await person.goto(host.lanUrl(`/?name=ada&k=${key}`));
  await expect(person.locator('#status')).toHaveText('online as ada', { timeout: 15_000 });
  await expect.poll(() => sockets.filter((url) => url.pathname === '/ws/claims').length, { timeout: 10_000 }).toBeGreaterThan(0);

  const board = sockets.find((url) => url.pathname === '/ws/board');
  for (const claims of sockets.filter((url) => url.pathname === '/ws/claims')) {
    expect(claims.hostname).toBe(LAN_ADDRESS);
    expect(claims.searchParams.get('k')).toBe(key);
    expect(claims.searchParams.get('board')).toMatch(/.+/);
    expect(claims.searchParams.get('board')).toBe(board.searchParams.get('board'));
  }
});

// A join link's key goes from the address bar into this tab's storage, then leaves the address
// bar, so a screenshot, a shared screen or a copied URL doesn't carry it on.
test("a join link's key leaves the address bar once the page holds it", LAN, async ({ browser }) => {
  const laptop = await openLaptop(browser);
  const remote = await openRemote(browser, 'room-f');
  await admit(laptop, remote, 'room-f');
  const key = await remote.page.evaluate(() => sessionStorage.getItem('bee.lan.key'));

  const context = await browser.newContext();
  contexts.push(context);
  const linked = await context.newPage();
  await linked.goto(host.lanUrl(`/?screen=room-g&k=${key}`));
  await expect(linked.locator('#status')).toHaveText('online as room-g', { timeout: 15_000 });
  const search = await linked.evaluate(() => location.search);
  const kept = await linked.evaluate(() => sessionStorage.getItem('bee.lan.key'));

  expect(new URLSearchParams(search).has('k'), `location.search is ${search}`).toBe(false);
  expect(new URLSearchParams(search).get('screen'), 'the rest of the query stays').toBe('room-g');
  expect(kept).toBe(key);
  await expect(linked.locator('#pairing')).toHaveCount(0);
});
