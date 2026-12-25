#!/usr/bin/env node
// Fetches bombadil, once, into .tools/bin (gitignored): the version is pinned here and the
// download is checked against its sha256. Everything else this repository checks comes from pip.
//
// Why the release binary rather than the npm package: the package is a small JavaScript wrapper
// that downloads this same binary when it first runs, so the version would be pinned in one place
// and the download would happen in another, whenever a check happened to need it.
const crypto = require("crypto"),
  fs = require("fs"),
  https = require("https"),
  path = require("path");

const ROOT = path.join(__dirname, "..");
const BIN = path.join(ROOT, ".tools", "bin");

// The one binary this repository fetches. A second one goes here, with its version and the sha256
// of the file it downloads; a release that publishes a tarball needs the member to extract.
const BOMBADIL = {
  name: "bombadil",
  version: "0.9.0",
  url: "https://github.com/antithesishq/bombadil/releases/download/v0.9.0/bombadil-x86_64-linux",
  sha256: "8c5d4a2963a2856931f3251630c5627b8b5e84cd1c5f02f0198f6db23c00b7a4",
};

/**
 * @param {Buffer} buf
 * @returns {string}
 */
function sha256(buf) {
  return crypto.createHash("sha256").update(buf).digest("hex");
}

/**
 * @param {string} url
 * @returns {Promise<Buffer>}
 */
function get(url) {
  return new Promise((resolve, reject) => {
    https
      .get(url, { headers: { "user-agent": "denyut-bootstrap" } }, (res) => {
        const code = Number(res.statusCode);
        if (code >= 300 && code < 400 && res.headers.location)
          return resolve(get(new URL(res.headers.location, url).href));
        if (code !== 200) return reject(new Error(url + " answered " + code));
        /** @type {Buffer[]} */
        const chunks = [];
        res.on("data", (c) => chunks.push(c));
        res.on("end", () => resolve(Buffer.concat(chunks)));
      })
      .on("error", reject);
  });
}

/**
 * @param {{quiet: boolean}} o
 * @returns {Promise<void>}
 */
async function main(o) {
  const say = o.quiet ? () => {} : console.log;
  const target = path.join(BIN, BOMBADIL.name);
  if (fs.existsSync(target))
    return say("have " + BOMBADIL.name + " " + BOMBADIL.version);
  if (process.platform !== "linux" || process.arch !== "x64")
    throw new Error(
      BOMBADIL.name +
        " is pinned for linux-x64; put it on PATH on this platform",
    );
  const body = await get(BOMBADIL.url);
  const got = sha256(body);
  if (got !== BOMBADIL.sha256)
    throw new Error(
      BOMBADIL.name +
        " checksum mismatch: " +
        got +
        " is not " +
        BOMBADIL.sha256,
    );
  fs.mkdirSync(BIN, { recursive: true });
  fs.writeFileSync(target, body);
  fs.chmodSync(target, 0o755);
  say("fetched " + BOMBADIL.name + " " + BOMBADIL.version);
}

if (require.main === module)
  main({ quiet: process.argv.includes("--quiet") }).catch((e) => {
    console.error(e.message);
    process.exitCode = 1;
  });

module.exports = { BOMBADIL, sha256, get, main };
