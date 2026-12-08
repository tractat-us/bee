// A bee-host of a spec's own, beside the shared one Playwright starts: from the same installDist,
// on its own port and data dir, started and stopped as a process. For a spec that stops the host
// (durability) or needs a board no other spec has seeded (empty-board).
//
// A `--lan` host serves plain HTTP on loopback and TLS on this machine's LAN addresses
// (docs/architecture/transport.md). Every one of them here serves one certificate authority,
// minted once a run ([mintSharedTls], from global-setup.mjs), so the `lan-tls` project's browser
// can trust it at launch and Node's `fetch` through NODE_EXTRA_CA_CERTS.
import { execFileSync, spawn } from 'node:child_process';
import { X509Certificate, createHash } from 'node:crypto';
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { networkInterfaces, tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const repo = join(dirname(fileURLToPath(import.meta.url)), '..');

/** A port free on loopback now. The host binds it a moment later. */
export async function freePort() {
  return new Promise((resolve, reject) => {
    const server = createServer();
    server.unref();
    server.on('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

/** A bee-host on [port] with its data in [dataDir], any further [flags] and [env] beside this process's, started and stopped as a process. */
export class Host {
  constructor(port, dataDir, flags = [], env = {}) {
    this.port = port;
    this.dataDir = dataDir;
    this.flags = flags;
    this.env = env;
    this.url = `http://127.0.0.1:${port}`;
    this.process = null;
    this.log = [];
  }

  /** [path] and [query] at this machine's LAN address, over TLS: where a phone in the room opens a `--lan` host. */
  lanUrl(path = '/') {
    return `https://${LAN_ADDRESS}:${this.port}${path}`;
  }

  async start() {
    if (this.flags.includes('--lan')) shareTls(this.dataDir);
    const bin = join(repo, 'bee-host/build/install/bee-host/bin/bee-host');
    this.process = spawn(bin, ['--port', String(this.port), '--data-dir', this.dataDir, ...this.flags], { stdio: 'pipe', env: { ...process.env, ...this.env } });
    for (const stream of [this.process.stdout, this.process.stderr]) {
      stream.on('data', (chunk) => this.log.push(chunk.toString()));
    }
    const deadline = Date.now() + 60_000;
    while (Date.now() < deadline) {
      try {
        if ((await fetch(`${this.url}/`)).ok) return;
      } catch {
        // Not listening yet.
      }
      await new Promise((resolve) => setTimeout(resolve, 200));
    }
    throw new Error(`host on ${this.port} didn't come up:\n${this.log.join('')}`);
  }

  /** SIGTERM, as a shutdown would: the host saves its board on the way down. */
  async stop() {
    const exited = new Promise((resolve) => this.process.once('exit', resolve));
    this.process.kill('SIGTERM');
    await exited;
    this.process = null;
  }

  /** A wiped host: the next start begins from an empty data dir, so a new board. */
  wipe() {
    this.dataDir = mkdtempSync(join(tmpdir(), 'bee-durability-wiped-'));
  }

  seed() {
    execFileSync(join(repo, 'gradlew'), [':bee-host:e2eSeed', `-Pbee.e2e.host=${this.url}`, '--console=plain'], {
      timeout: 120_000,
      cwd: repo,
      stdio: 'inherit',
    });
  }
}

/**
 * The status of a page online as [name]. A plain page off loopback says `, unencrypted` too
 * (StatusLine), as hosted.spec.mjs's page does at its stand-in public URL over plain HTTP.
 */
export function onlineAs(name) {
  return new RegExp(`^online as ${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(, unencrypted)?$`);
}

/**
 * This machine's first site-local IPv4 address (10/8, 172.16/12, 192.168/16), one the host's leaf
 * names and serves TLS on, or undefined. The `lan-tls` project runs only where there is one.
 */
export const LAN_ADDRESS = Object.values(networkInterfaces())
  .flat()
  .find((a) => a.family === 'IPv4' && !a.internal && /^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)/.test(a.address))?.address;

/** Why the `lan-tls` project didn't run, where it didn't. */
export const NO_LAN = 'This machine has no site-local IPv4 address (10/8, 172.16/12, 192.168/16), so the lan-tls project, ' +
  "whose specs open a --lan host's TLS at that address, is skipped.";

/** A test's details that put it in the `lan-tls` project: its pages open a `--lan` host at [LAN_ADDRESS], over TLS. */
export const LAN = { tag: '@lan' };

/**
 * Mints the run's one TLS identity, by starting a `--lan` host once on a data dir of its own, and
 * returns where it's kept, its CA as PEM, and the CA's SPKI SHA-256 in base64: what Chromium's
 * `--ignore-certificate-errors-spki-list` takes. The join link's `ca=` pin is the same hash, base64url.
 */
export async function mintSharedTls() {
  const dir = mkdtempSync(join(tmpdir(), 'bee-e2e-tls-'));
  const host = new Host(await freePort(), dir, ['--lan']);
  await host.start();
  await host.stop();
  const identity = join(dir, 'tls', 'identity.pem');
  const ca = readFileSync(identity, 'utf8')
    .match(/-----BEGIN CERTIFICATE-----[\s\S]+?-----END CERTIFICATE-----/g)
    .map((pem) => new X509Certificate(pem))
    .find((certificate) => certificate.ca);
  const caFile = join(dir, 'ca.pem');
  writeFileSync(caFile, ca.toString());
  const spki = createHash('sha256').update(ca.publicKey.export({ type: 'spki', format: 'der' })).digest('base64');
  return { identity, caFile, spki };
}

/**
 * Puts the run's TLS identity into [dataDir] before a `--lan` host starts there, so it serves the
 * CA the browser and Node trust. The host re-signs the leaf for its own names, same CA. Without a
 * shared identity (no LAN address) the host mints its own.
 */
export function shareTls(dataDir) {
  const shared = process.env.BEE_E2E_TLS_IDENTITY;
  if (!shared) return;
  const dir = join(dataDir, 'tls');
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  chmodSync(dir, 0o700);
  const file = join(dir, 'identity.pem');
  copyFileSync(shared, file);
  chmodSync(file, 0o600);
}
