// Browser end-to-end check of the client against a running stack (`docker compose up --build`).
//
//  1. Opens the landing page, edits the default `solve` example (so the result cache is not hit)
//     and submits it with "Analyze Algorithm".
//  2. Expects an immediate navigation to /results/:publicId, STOMP MEASUREMENT frames over the
//     SockJS WebSocket, and the time chart filling in point by point before the job is DONE.
//  3. Reloads /results/:publicId and expects the same finished report (survives refresh).
//  4. Exports JSON (downloaded file must be the analysis) and PDF (the printable report is
//     rendered and saved as a PDF with Chromium).
//  5. Signs in with an emailed code (read from the server log, where it is printed when no Resend
//     key is set), analyzes, finds the job in History, reloads, deletes it and signs out.
//
//   CLIENT_URL   default http://localhost:5173
//   E2E_ARTIFACTS directory for screenshots / exported files (default ./artifacts)
import { execFileSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { chromium } from 'playwright';

const CLIENT_URL = (process.env.CLIENT_URL || 'http://localhost:5173').replace(/\/+$/, '');
const ARTIFACTS = path.resolve(process.env.E2E_ARTIFACTS || 'artifacts');
const JOB_TIMEOUT_MS = 180_000;
const RESULTS_URL = /\/results\/([0-9a-f-]{36})$/;
const REPO_ROOT = new URL('../..', import.meta.url);

/** The newest sign-in code the server printed for this address, waiting for the log to catch up. */
async function signInCode(email) {
  for (let i = 0; i < 20; i++) {
    const log = execFileSync('docker', ['compose', 'logs', '--no-color', 'app'], { cwd: REPO_ROOT, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
    const codes = [...log.matchAll(new RegExp(`sign-in code for ${email} is (\\d{6})`, 'g'))];
    if (codes.length) return codes.at(-1)[1];
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`no sign-in code for ${email} in the server log`);
}

let failures = 0;
const ok = (msg) => console.log(`  ok:   ${msg}`);
const fail = (msg) => {
  console.log(`  FAIL: ${msg}`);
  failures += 1;
};
const check = (cond, msg) => (cond ? ok(msg) : fail(msg));

await mkdir(ARTIFACTS, { recursive: true });
const browser = await chromium.launch();
const context = await browser.newContext({ acceptDownloads: true, viewport: { width: 1280, height: 900 } });
const page = await context.newPage();
page.on('pageerror', (err) => console.log(`  [page error] ${err.message}`));

// Count STOMP frames received over the socket (SockJS wraps them, so match on the event type).
const frames = { MEASUREMENT: 0, STATUS: 0, RESULT: 0 };
page.on('websocket', (ws) => {
  ws.on('framereceived', ({ payload }) => {
    const text = typeof payload === 'string' ? payload : payload.toString();
    for (const type of Object.keys(frames)) {
      const matches = text.match(new RegExp(`\\\\?"type\\\\?":\\\\?"${type}\\\\?"`, 'g'));
      if (matches) frames[type] += matches.length;
    }
  });
});

try {
  // ------------------------------------------------------------------ submit from the editor
  console.log(`Opening ${CLIENT_URL}/#analyze`);
  await page.goto(`${CLIENT_URL}/#analyze`);
  const editor = page.locator('.monaco-editor').first();
  await editor.waitFor({ timeout: 60_000 });
  check((await page.locator('.monaco-editor .view-lines').innerText()).includes('solve'), 'editor shows the solve example');

  // A unique first line changes the code hash, so this is a fresh job and not a cache hit.
  await page.locator('.monaco-editor .view-lines').click();
  await page.keyboard.press('Control+Home');
  await page.keyboard.type(`// browser e2e ${Date.now()}`);
  await page.keyboard.press('Enter');

  await page.getByRole('button', { name: /Analyze Algorithm/ }).first().click();
  await page.waitForURL(RESULTS_URL, { timeout: 15_000 });
  const jobId = page.url().match(RESULTS_URL)[1];
  ok(`navigated to /results/${jobId} right after submit`);

  // ------------------------------------------------------------------ live chart
  const dots = page.locator('.recharts-line-dots circle');
  const exportJson = page.getByRole('button', { name: /JSON/ });
  const liveCounts = [];
  const deadline = Date.now() + JOB_TIMEOUT_MS;
  while (Date.now() < deadline) {
    if (await exportJson.isVisible()) break;
    liveCounts.push(await dots.count());
    await page.waitForTimeout(250);
  }
  check(await exportJson.isVisible(), 'job reached DONE and the report table is shown');
  const distinct = [...new Set(liveCounts.filter((c) => c > 0))];
  check(distinct.length >= 3, `time chart filled in live before DONE (point counts seen: ${distinct.join(', ') || 'none'})`);
  check(frames.MEASUREMENT > 0, `received ${frames.MEASUREMENT} STOMP MEASUREMENT frames`);
  check(frames.RESULT > 0, `received ${frames.RESULT} STOMP RESULT frame(s)`);
  await page.screenshot({ path: path.join(ARTIFACTS, 'results.png'), fullPage: true });

  const report = page.locator('table').last();
  const reportBefore = (await report.innerText()).trim();
  const pointsBefore = await dots.count();
  console.log(`  report table:\n${reportBefore.replace(/^/gm, '    ')}`);
  check(/O\(n²\)/.test(reportBefore), 'report shows measured O(n²) for bubble sort');

  // ------------------------------------------------------------------ refresh
  await page.reload();
  await exportJson.waitFor({ timeout: 30_000 });
  const reportAfter = (await page.locator('table').last().innerText()).trim();
  check(reportAfter === reportBefore, 'results survive a page refresh (same report table)');
  check((await dots.count()) === pointsBefore, `time chart restored after refresh (${pointsBefore} points)`);
  await page.screenshot({ path: path.join(ARTIFACTS, 'results-after-refresh.png'), fullPage: true });

  // ------------------------------------------------------------------ JSON export
  const [download] = await Promise.all([page.waitForEvent('download'), exportJson.click()]);
  const jsonPath = path.join(ARTIFACTS, download.suggestedFilename());
  await download.saveAs(jsonPath);
  const exported = JSON.parse(await readFile(jsonPath, 'utf8'));
  check(exported.publicId === jobId && exported.status === 'DONE', `JSON export ${download.suggestedFilename()} is job ${exported.publicId} (${exported.status})`);
  check(Array.isArray(exported.timeCurve) && exported.timeCurve.length > 0, 'JSON export contains the time curve');

  // ------------------------------------------------------------------ PDF export
  // The PDF button opens the print dialog for a report rendered in a hidden iframe. Stub print()
  // so headless Chromium does not block, then render that report to a real PDF.
  await page.evaluate(() => {
    window.__printed = 0;
    const original = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, 'contentWindow').get;
    Object.defineProperty(HTMLIFrameElement.prototype, 'contentWindow', {
      configurable: true,
      get() {
        const win = original.call(this);
        if (win) win.print = () => { window.__printed += 1; };
        return win;
      },
    });
  });
  await page.getByRole('button', { name: /PDF/ }).click();
  await page.waitForFunction(() => window.__printed > 0, null, { timeout: 10_000 });
  const reportHtml = await page.evaluate(() => document.querySelector('iframe[aria-hidden="true"]')?.contentDocument?.documentElement.outerHTML ?? '');
  check(reportHtml.includes(`Analysis #${jobId}`) && reportHtml.includes('Measurements'), 'PDF export renders the printable report and calls print()');
  const pdfPage = await context.newPage();
  await pdfPage.setContent(reportHtml, { waitUntil: 'load' });
  const pdf = await pdfPage.pdf({ format: 'A4' });
  await writeFile(path.join(ARTIFACTS, `algologs-analysis-${jobId}.pdf`), pdf);
  check(pdf.subarray(0, 5).toString() === '%PDF-' && pdf.length > 1000, `report saved as PDF (${pdf.length} bytes)`);

  // ------------------------------------------------------------------ sign in
  const email = `e2e-${Date.now()}@example.com`;
  const signIn = page.getByRole('button', { name: 'Sign in', exact: true }).first();
  const accountMenu = page.getByRole('button', { name: 'Account menu' });
  await page.goto(`${CLIENT_URL}/#analyze`);
  await signIn.click();
  await page.getByLabel('Email').fill(email);
  await page.getByRole('button', { name: 'Send code' }).click();
  await page.getByLabel('Digit 1').waitFor();
  await page.getByLabel('Digit 1').pressSequentially(await signInCode(email));
  await accountMenu.waitFor({ timeout: 15_000 });
  ok('signed in with an emailed code');

  // ------------------------------------------------------------------ history
  await page.locator('.monaco-editor').first().waitFor({ timeout: 60_000 });
  await page.getByRole('button', { name: /Analyze Algorithm/ }).first().click();
  await page.waitForURL(RESULTS_URL, { timeout: 15_000 });
  const ownId = page.url().match(RESULTS_URL)[1];
  check(ownId !== jobId, 'a signed-in analysis is a new job, not the anonymous one');
  await exportJson.waitFor({ timeout: JOB_TIMEOUT_MS });

  await accountMenu.click();
  await page.getByRole('link', { name: 'History' }).click();
  const row = page.locator(`a[href="/results/${ownId}"]`);
  await row.waitFor({ timeout: 15_000 });
  ok('the analysis is listed in History');

  await page.reload();
  await row.waitFor({ timeout: 15_000 });
  ok('still signed in after a reload');
  await page.screenshot({ path: path.join(ARTIFACTS, 'history.png'), fullPage: true });

  page.once('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: /^Delete / }).click();
  await page.getByText('No analyses yet.').waitFor({ timeout: 15_000 });
  ok('deleted from History');

  // ------------------------------------------------------------------ sign out
  await accountMenu.click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await page.getByText('Sign in to see your history.').waitFor({ timeout: 15_000 });
  await page.reload();
  await page.getByText('Sign in to see your history.').waitFor({ timeout: 15_000 });
  ok('signed out, and still signed out after a reload');
} catch (err) {
  fail(`unexpected error: ${err.stack || err}`);
  await page.screenshot({ path: path.join(ARTIFACTS, 'failure.png'), fullPage: true }).catch(() => {});
} finally {
  await browser.close();
}

console.log(failures ? `\n${failures} browser check(s) failed` : '\nAll browser checks passed');
process.exit(failures ? 1 : 0);
