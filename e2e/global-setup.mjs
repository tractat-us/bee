// Seeds the fixture surfaces onto the host Playwright started, through a JVM BoardClient
// (`:bee-host:e2eSeed`, E2eSeederMain). Playwright starts `webServer` before globalSetup, so
// the host is up; the seeder returns once a second client reads every fixture back from it.
//
// Where this machine has a LAN address it then mints the run's one TLS identity (host.mjs), and
// hands it to the workers through the environment, which they inherit: every `--lan` host copies
// it, the `lan-tls` project's Chromium trusts its CA by SPKI (playwright.config.mjs), and Node's
// `fetch` by NODE_EXTRA_CA_CERTS, which a worker reads as it starts.
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { LAN_ADDRESS, mintSharedTls } from './host.mjs';

export default async function globalSetup() {
  const repo = join(dirname(fileURLToPath(import.meta.url)), '..');
  const host = `http://127.0.0.1:${process.env.BEE_E2E_PORT}`;
  execFileSync(join(repo, 'gradlew'), [':bee-host:e2eSeed', `-Pbee.e2e.host=${host}`, '--console=plain'], {
    // A seeder that can't reach the host fails the run instead of hanging it.
    timeout: 120_000,
    cwd: repo,
    stdio: 'inherit',
  });

  if (!LAN_ADDRESS) return;
  const tls = await mintSharedTls();
  process.env.BEE_E2E_TLS_IDENTITY = tls.identity;
  process.env.BEE_E2E_CA_SPKI = tls.spki;
  process.env.NODE_EXTRA_CA_CERTS = tls.caFile;
}
