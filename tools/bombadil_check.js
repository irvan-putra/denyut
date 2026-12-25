#!/usr/bin/env node
// Property-based testing of the built site: bombadil drives _site/ in a real browser, taking
// random actions, and fails when a page throws, rejects a promise it never handles, logs an error
// or answers 4xx or 5xx. Nothing here describes a particular page: the defaults are the test.
//
// Why this check exists. html-validate parses, the link check resolves, axe passes and the title
// check reads metadata, and none of them notices a page whose own script throws on load. On
// 2026-12-26 bombadil found three such pages on the Kaji site in 35 seconds, with no
// specification of ours; the block sat after the content, so a reader never saw it either.
//
// What it drives is the locally built site, served from this machine on 127.0.0.1, never a
// deployed URL: a check that contacts a real site is an external-site check, and those are manual
// here. The origin is the only boundary, so exploration stays inside the page's own links.
//
// The site is static and published as it is, so the check serves site/ and drives that origin:
// it never contacts the published site, because a check that does is an external-site check.
// The site is one page deep, which is fine: a page that throws on load is what this is for.
//
// Run: npm run bombadil                  sixty seconds of exploration
//      npm run bombadil -- --seconds 20  a shorter run
//      node tools/bombadil_check.js --serve --port 4321
//                                          only serve _site/, to replay a trace against
//
// Exit 0 when nothing was violated, 1 when a property was or the check itself could not run. A
// violation keeps the trace it found, and the run prints the command that replays it.
const fs = require("fs"),
  http = require("http"),
  path = require("path"),
  { spawn, spawnSync } = require("child_process");

const ROOT = path.join(__dirname, "..");
const BASE = "site";
const BIN = path.join(".tools", "bin", "bombadil");
const TRACE = path.join(".tools", "bombadil", "trace.bin");
const DEFAULT_SECONDS = 60;
// How long after bombadil's own time limit the check stops waiting for it. Bombadil stops itself
// at --time-limit; this is the backstop for a wedged browser, so a run cannot hold a job open.
const GRACE_SECONDS = 120;
// `bombadil trace --json` prints one object per state, snapshots included, so the answer is read
// with room to spare rather than the 1 MB a child process gets by default.
const MAX_BUFFER = 64 * 1024 * 1024;

/** What a browser is told each file of the site is. */
const TYPES = /** @type {Record<string, string>} */ ({
  ".css": "text/css; charset=utf-8",
  ".gif": "image/gif",
  ".html": "text/html; charset=utf-8",
  ".ico": "image/x-icon",
  ".jpeg": "image/jpeg",
  ".jpg": "image/jpeg",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json",
  ".map": "application/json",
  ".png": "image/png",
  ".svg": "image/svg+xml",
  ".txt": "text/plain; charset=utf-8",
  ".webmanifest": "application/manifest+json",
  ".webp": "image/webp",
  ".woff2": "font/woff2",
  ".xml": "application/xml",
});

/** A file with no name a browser knows: sent as bytes rather than guessed at. */
const DEFAULT_TYPE = "application/octet-stream";

/**
 * What one run explored, read from the trace it wrote.
 * @typedef {object} Explored
 * @property {number} states how many states the run reached
 * @property {[string, number][]} actions each kind of action and how many times it was taken, most first
 * @property {string[]} locations every URL the run reached
 */

/**
 * One property the run broke, and the page it broke on.
 * @typedef {object} Broken
 * @property {string} property the property's name, as bombadil prints it
 * @property {string} url the page it was broken on
 */

/**
 * What the check found. `skip` is a repository with no site to drive, and it says so rather than
 * passing quietly: a check that did not run must never look like a check that passed.
 * @typedef {object} Result
 * @property {"pass"|"violation"|"skip"|"error"} status
 * @property {string} [reason] why it was skipped, or what stopped it running
 * @property {number} [states]
 * @property {[string, number][]} [actions]
 * @property {string[]} [locations]
 * @property {number} [seconds]
 * @property {Broken[]} [violations]
 * @property {string} [output] what bombadil itself said
 * @property {string} [trace] the trace file the run kept
 * @property {string} [url] the origin the run drove
 */

/**
 * The file a request path names inside the site, or null when it names nothing there. A path
 * that climbs out of the site is not a file the site has, whatever it resolves to on disk.
 * @param {string} base the directory the site was built into
 * @param {string} urlPath the path from the request, query and fragment already gone
 * @returns {string|null}
 */
function fileFor(base, urlPath) {
  let rel;
  try {
    rel = decodeURIComponent(urlPath);
  } catch {
    return null;
  }
  if (rel.endsWith("/")) rel += "index.html";
  const file = path.join(base, rel);
  const inside = path.relative(base, file);
  if (inside === "" || inside.startsWith("..") || path.isAbsolute(inside))
    return null;
  return file;
}

/**
 * Serve the built site from this machine, on a port the operating system picks.
 * @param {string} base the directory to serve
 * @param {{port?: number}} [o] the port to listen on; 0 or missing asks for a free one
 * @returns {Promise<{url: string, close: () => Promise<void>}>}
 */
function serve(base, o) {
  const server = http.createServer((req, res) => {
    const url = String(req.url).split(/[?#]/)[0];
    const file = fileFor(base, url);
    if (file === null) {
      res.writeHead(400, { "content-type": "text/plain; charset=utf-8" });
      res.end("not a path in this site: " + url);
      return;
    }
    fs.readFile(file, (err, body) => {
      if (err) {
        res.writeHead(404, { "content-type": "text/plain; charset=utf-8" });
        res.end("not found: " + url);
        return;
      }
      res.writeHead(200, {
        "content-type": TYPES[path.extname(file)] || DEFAULT_TYPE,
      });
      res.end(body);
    });
  });
  return new Promise((resolve, reject) => {
    server.on("error", reject);
    server.listen((o && o.port) || 0, "127.0.0.1", () => {
      const address = /** @type {import("net").AddressInfo} */ (
        server.address()
      );
      resolve({
        url: "http://127.0.0.1:" + address.port + "/",
        close: () =>
          new Promise((done) => {
            server.closeAllConnections();
            server.close(() => done(undefined));
          }),
      });
    });
  });
}

/**
 * The environment bombadil is given: this machine's Chrome, under the name bombadil reads. The
 * accessibility check looks for `CHROME_PATH`, so a box that sets that one works here too.
 * @param {Record<string, string|undefined>} env
 * @returns {Record<string, string|undefined>}
 */
function chromeEnv(env) {
  if (!env.CHROME && env.CHROME_PATH)
    return Object.assign({}, env, { CHROME: env.CHROME_PATH });
  return env;
}

/**
 * One bombadil run, with a hard stop after the time limit plus the grace. Asynchronous on
 * purpose: the site is served from this process, and a run that blocked the event loop would
 * leave the browser waiting for a page nothing was answering for.
 * @param {{bin: string, url: string, seconds: number, trace: string, cwd: string, env?: Record<string, string|undefined>, grace?: number}} o
 * @returns {Promise<{code: number|null, output: string, timedOut: boolean}>}
 */
function run(o) {
  const grace = o.grace === undefined ? GRACE_SECONDS : o.grace;
  const args = [
    "browser",
    "test",
    "--headless",
    "--no-sandbox",
    "--exit-on-violation",
    "--time-limit",
    o.seconds + "s",
    "--output-path",
    o.trace,
    "--output-path-overwrite",
    o.url,
  ];
  return new Promise((resolve) => {
    const child = spawn(o.bin, args, {
      cwd: o.cwd,
      env: chromeEnv(o.env || process.env),
    });
    /** @type {string[]} */
    const out = [];
    let timedOut = false;
    const timer = setTimeout(
      () => {
        timedOut = true;
        child.kill("SIGKILL");
      },
      (o.seconds + grace) * 1000,
    );
    child.stdout.on("data", (/** @type {Buffer} */ d) => out.push(String(d)));
    child.stderr.on("data", (/** @type {Buffer} */ d) => out.push(String(d)));
    child.on("error", (/** @type {Error} */ e) => {
      clearTimeout(timer);
      resolve({ code: null, output: out.join("") + e.message, timedOut });
    });
    child.on("close", (/** @type {number|null} */ code) => {
      clearTimeout(timer);
      resolve({ code, output: out.join(""), timedOut });
    });
  });
}

/**
 * The trace bombadil wrote, as one JSON object per state. An unreadable or missing trace is an
 * empty string: the run is then reported as having explored nothing, which fails the check.
 * @param {string} root
 * @param {string} bin
 * @returns {string}
 */
function readTrace(root, bin) {
  const r = spawnSync(bin, ["trace", "--json", path.join(root, TRACE)], {
    cwd: root,
    encoding: "utf8",
    maxBuffer: MAX_BUFFER,
  });
  return r.status === 0 ? r.stdout || "" : "";
}

/**
 * What one run explored, read from the trace it wrote.
 * @param {string} json one JSON object per line, as `bombadil trace --json` prints it
 * @returns {Explored}
 */
function explored(json) {
  /** @type {Map<string, number>} */
  const actions = new Map();
  /** @type {Set<string>} */
  const locations = new Set();
  let states = 0;
  for (const line of json.split("\n")) {
    if (!line.trim()) continue;
    const state = JSON.parse(line);
    states++;
    // An action with parameters arrives as {Name: parameters}; one without arrives as its own
    // name. Both count as the same kind of action.
    const action = state.metadata && state.metadata.action;
    const names =
      typeof action === "string" ? [action] : action ? Object.keys(action) : [];
    for (const name of names) actions.set(name, (actions.get(name) || 0) + 1);
    const url =
      state.metadata && state.metadata.state && state.metadata.state.url;
    if (url) locations.add(url);
  }
  const counted = [...actions.entries()].sort(
    (a, b) => b[1] - a[1] || a[0].localeCompare(b[0]),
  );
  return { states, actions: counted, locations: [...locations].sort() };
}

/**
 * The property violations a trace records, in the order the run found them.
 * @param {string} json
 * @returns {Broken[]}
 */
function violations(json) {
  /** @type {Broken[]} */
  const out = [];
  for (const line of json.split("\n")) {
    if (!line.trim()) continue;
    const state = JSON.parse(line);
    const broken = (state.metadata && state.metadata.violations) || [];
    for (const one of broken)
      out.push({
        property: one.name,
        url: (state.metadata.state && state.metadata.state.url) || "",
      });
  }
  return out;
}

/**
 * The number after a flag, or the fallback when the flag is missing or not a number.
 * @param {string[]} argv
 * @param {string} name
 * @param {number} fallback
 * @returns {number}
 */
function flag(argv, name, fallback) {
  const at = argv.indexOf(name);
  const value = at > -1 ? Number(argv[at + 1]) : NaN;
  return Number.isFinite(value) && value > 0 ? value : fallback;
}

/**
 * Everything the check reaches outside node: the server, the run and the trace. The
 * command line is the only place that names the real ones, so a unit test can hand in a fixture
 * instead of a browser and a site.
 * @typedef {object} Deps
 * @property {string} root
 * @property {number} seconds
 * @property {typeof serve} serve
 * @property {typeof run} run
 * @property {(root: string, bin: string) => string} readTrace
 * @property {Record<string, string|undefined>} [env]
 */

/**
 * Run the check.
 * @param {Deps} o
 * @returns {Promise<Result>}
 */
async function main(o) {
  const root = o.root;
  const seconds = o.seconds;
  const bin = path.join(root, BIN);
  const trace = path.join(root, TRACE);
  if (!fs.existsSync(path.join(root, BASE)))
    return {
      status: "skip",
      reason:
        "this repository has no site/ directory, so there is no page to drive",
    };
  fs.mkdirSync(path.dirname(trace), { recursive: true });
  const server = await o.serve(path.join(root, BASE));
  let ran;
  try {
    ran = await o.run({
      bin,
      url: server.url,
      seconds,
      trace,
      cwd: root,
      env: o.env,
    });
  } finally {
    await server.close();
  }
  const json = o.readTrace(root, bin);
  const found = json ? violations(json) : [];
  if (ran.code === 2 || found.length)
    return {
      status: "violation",
      violations: found.length
        ? found
        : [{ property: "a property bombadil checks", url: server.url }],
      states: json ? explored(json).states : 0,
      seconds,
      output: ran.output,
      trace,
      url: server.url,
    };
  if (ran.code !== 0)
    return {
      status: "error",
      reason: ran.timedOut
        ? "the run did not finish within " + (seconds + GRACE_SECONDS) + "s"
        : "bombadil exited " + ran.code,
      output: ran.output,
    };
  const seen = explored(json);
  if (!seen.states || !seen.actions.length)
    return {
      status: "error",
      reason:
        "the run reached " +
        seen.states +
        " states with " +
        seen.actions.length +
        " kinds of action, so a pass here would say nothing about the site",
      output: ran.output,
    };
  return {
    status: "pass",
    states: seen.states,
    actions: seen.actions,
    locations: seen.locations,
    seconds,
  };
}

/**
 * What one run explored, in one line: the count and the kinds of action are what makes a green
 * run different from a run that drove nothing.
 * @param {Explored} seen
 * @param {number} seconds
 * @returns {string}
 */
function summary(seen, seconds) {
  const kinds = seen.actions
    .map(([name, count]) => count + " " + name)
    .join(", ");
  return (
    seen.states +
    " states, " +
    seen.locations.length +
    (seen.locations.length === 1 ? " location" : " locations") +
    ", " +
    kinds +
    ", in " +
    seconds +
    "s"
  );
}

/**
 * Print what the check found, in the shape the other checks print, and set the exit code.
 * @param {Result} r
 * @returns {number}
 */
function report(r) {
  if (r.status === "skip") {
    console.log("bombadil check: skipped: " + r.reason);
    return 0;
  }
  if (r.status === "error") {
    console.log("bombadil check: " + r.reason);
    if (r.output) console.log(r.output.trimEnd());
    return 1;
  }
  if (r.status === "pass") {
    console.log(
      "bombadil check: " +
        summary(
          {
            states: r.states || 0,
            actions: r.actions || [],
            locations: r.locations || [],
          },
          r.seconds || 0,
        ),
    );
    return 0;
  }
  const broken = r.violations || [];
  const origin = r.url || "http://127.0.0.1/";
  for (const one of broken)
    console.log("bombadil check: " + (one.url || origin) + ": " + one.property);
  const port = new URL(origin).port;
  console.log(
    "bombadil check: replay it: .tools/bin/bombadil browser test '" +
      origin +
      "' --headless --no-sandbox --reproduce " +
      TRACE,
  );
  console.log(
    "bombadil check: serve the site on that port first: node tools/bombadil_check.js --serve --port " +
      port,
  );
  if (r.output) {
    console.log("--- bombadil said ---");
    console.log(r.output.trimEnd());
  }
  const states = r.states || 0;
  console.log(
    "bombadil check: " +
      broken.length +
      (broken.length === 1 ? " violation" : " violations") +
      " in " +
      states +
      (states === 1 ? " state" : " states"),
  );
  return 1;
}

/**
 * Serve the built site and print where, which is what a kept trace is replayed against. The
 * server is what keeps the process alive; ctrl-c stops it.
 * @param {string[]} argv
 * @param {string} root
 * @param {typeof serve} start
 * @returns {Promise<number>}
 */
async function serveOnly(argv, root, start) {
  const served = await start(path.join(root, BASE), {
    port: flag(argv, "--port", 0),
  });
  console.log(
    "serving " +
      BASE +
      " at " +
      served.url +
      " - replay a trace against it, then stop this with ctrl-c",
  );
  return 0;
}

/**
 * The command line: `--seconds N` sets the time limit, `--serve --port N` only serves the built
 * site, which is how a kept trace is replayed. Everything else is the run `main` takes.
 * @param {string[]} argv
 * @param {Deps} o
 * @returns {Promise<number>}
 */
async function entry(argv, o) {
  if (argv.includes("--serve")) return serveOnly(argv, o.root, o.serve);
  return report(
    await main(
      Object.assign({}, o, {
        seconds: flag(argv, "--seconds", DEFAULT_SECONDS),
      }),
    ),
  );
}

/* c8 ignore start */
// The command line itself: covered by running the check (`npm run bombadil`), and by the unit
// test that runs `--serve` against a fixture site.
if (require.main === module)
  entry(process.argv.slice(2), {
    root: ROOT,
    seconds: DEFAULT_SECONDS,
    serve,
    run,
    readTrace,
    env: process.env,
  }).then((code) => {
    process.exitCode = code;
  });
/* c8 ignore stop */

module.exports = {
  BASE,
  DEFAULT_SECONDS,
  GRACE_SECONDS,
  TRACE,
  chromeEnv,
  entry,
  explored,
  fileFor,
  flag,
  main,
  readTrace,
  report,
  run,
  serve,
  serveOnly,
  summary,
  violations,
};
