#!/usr/bin/env node
// Measures what the site's own script executes in a real browser.
//
//     node tools/coverage.mjs
//
// Serves site/ over http (the page fetches its Python files and its Pyodide
// runtime, which file:// refuses), loads it in headless Chrome, waits for the
// assistant to boot, talks to it, saves a note and refuses a broken behaviour
// file, then prints the ranges V8 executed in the page's own script. Exits
// non-zero when a check fails, so a run that breaks the page is red.
//
// Needs Node 22 or newer (the CDP client is the global WebSocket) and a
// Chrome/Chromium binary (CHROME_PATH overrides the search).

import { cpSync, mkdirSync, mkdtempSync, copyFileSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { dirname, extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const { collect } = require('./v8-coverage.cjs');

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
// The pages workflow copies the unmodified Python core into site/py before it
// publishes, so the harness builds the same layout in a temporary directory
// rather than committing a copy of the core.
const SITE = mkdtempSync(join(tmpdir(), 'denyut-site-'));
cpSync(join(ROOT, 'site'), SITE, { recursive: true });
mkdirSync(join(SITE, 'py', 'denyut', 'skills'), { recursive: true });
for (const f of ['__init__.py', 'behavior.py', 'core.py', 'models.py']) {
  copyFileSync(join(ROOT, 'denyut', f), join(SITE, 'py', 'denyut', f));
}
for (const f of ['__init__.py', 'memory.py', 'notes.py', 'reminders.py']) {
  copyFileSync(join(ROOT, 'denyut', 'skills', f), join(SITE, 'py', 'denyut', 'skills', f));
}
for (const f of ['behavior.json', 'LICENSE']) {
  copyFileSync(join(ROOT, f), join(SITE, 'py', f));
}
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.py': 'text/plain; charset=utf-8',
  '.png': 'image/png',
  '.wasm': 'application/wasm',
  '.zip': 'application/zip',
  '.whl': 'application/octet-stream',
};

const server = createServer(async (request, response) => {
  const path = normalize(decodeURIComponent(new URL(request.url, 'http://x').pathname));
  const file = join(SITE, path === '/' ? 'index.html' : path);
  try {
    const body = await readFile(file);
    response.writeHead(200, { 'content-type': TYPES[extname(file)] || 'application/octet-stream' });
    response.end(body);
  } catch {
    response.writeHead(404);
    response.end('not found');
  }
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}/`;

const checks = [];
function check(name, ok, detail) {
  checks.push({ name, ok, detail });
}

async function evaluate(cdp, sessionId, expression) {
  const result = await cdp.send(
    'Runtime.evaluate',
    { expression, returnByValue: true, awaitPromise: true },
    sessionId
  );
  if (result.exceptionDetails) {
    throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
  }
  return result.result.value;
}

async function waitFor(cdp, sessionId, sleep, expression, done, tries = 900) {
  let value = '';
  for (let i = 0; i < tries; i += 1) {
    value = await evaluate(cdp, sessionId, expression);
    if (done(value)) return value;
    await sleep(100);
  }
  return value;
}

const say = (text) =>
  `(function () { var t = document.getElementById("t"); t.value = ${JSON.stringify(text)};` +
  ' document.getElementById("f").dispatchEvent(new Event("submit", {cancelable: true, bubbles: true}));' +
  ' return document.querySelectorAll("#log .m").length; })()';

let result;
try {
  result = await collect({
    url: base,
    settleMs: 300,
    setup: async ({ cdp, sessionId, sleep }) => {
      const status = await waitFor(
        cdp,
        sessionId,
        sleep,
        'document.getElementById("st").textContent',
        (v) => v.startsWith('Ready.') || v.startsWith('Could not start') || v.includes('could not be loaded')
      );
      check('the assistant boots and names itself', status.startsWith('Ready. Assistant name: '), status);

      const before = await evaluate(
        cdp,
        sessionId,
        'JSON.stringify([document.querySelectorAll("#log .m.bot").length, document.querySelectorAll("#log .m.sys").length])'
      );
      await evaluate(cdp, sessionId, say('/help'));
      const answered = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify([document.querySelectorAll("#log .m.bot").length, document.querySelectorAll("#log .m.sys").length])',
        (v) => JSON.parse(v)[0] > JSON.parse(before)[0],
        200
      );
      check(
        '/help gets an answer from the assistant, not an error',
        JSON.parse(answered)[0] > JSON.parse(before)[0] && JSON.parse(answered)[1] === JSON.parse(before)[1],
        `${before} -> ${answered}`
      );

      await evaluate(cdp, sessionId, say('/note buy milk'));
      await evaluate(cdp, sessionId, say('/notes'));
      const notes = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify(Array.from(document.querySelectorAll("#log .m.bot")).map(function (d) { return d.textContent; }).slice(-1))',
        (v) => JSON.stringify(v).includes('buy milk'),
        200
      );
      check('a note is stored and listed back by the assistant', notes.includes('buy milk'), notes.slice(0, 160));

      await evaluate(
        cdp,
        sessionId,
        '(function () { document.getElementById("b").value = "{ not json"; document.getElementById("apply").click(); })()'
      );
      const refused = await evaluate(cdp, sessionId, 'document.getElementById("bs").textContent');
      check('a broken behaviour file is refused', refused.startsWith('Not valid JSON'), refused);
    },
  });
} finally {
  server.close();
}

for (const { name, ok, detail } of checks) {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: got ' + detail}`);
}

const totals = new Map();
for (const entry of result.scripts) {
  if (!entry.url) continue;
  let covered = 0;
  let total = 0;
  for (const fn of entry.functions) {
    for (const range of fn.ranges) {
      total += 1;
      if (range.count > 0) covered += 1;
    }
  }
  const previous = totals.get(entry.url) || { covered: 0, total: 0 };
  totals.set(entry.url, { covered: previous.covered + covered, total: previous.total + total });
}
const files = [...totals.entries()]
  .map(([url, counts]) => ({ url, ...counts }))
  .sort((a, b) => a.url.localeCompare(b.url));
const covered = files.reduce((n, f) => n + f.covered, 0);
const total = files.reduce((n, f) => n + f.total, 0);
console.log(`browser coverage (denyut): ${files.length} scripts, ranges ${covered}/${total}`);
for (const f of files) console.log(`  ${new URL(f.url).pathname} ${f.covered}/${f.total}`);
for (const error of result.consoleErrors) console.error(`page error: ${error}`);

process.exit(checks.every((c) => c.ok) ? 0 : 1);
