// Local test server for the plugin's drop points (stands in for the clan bot).
// Not part of the plugin. Node 18+, no packages.
//
//   node tools/points-test-server.mjs            # test mode: 1 gp = 1 point, every drop counts
//   node tools/points-test-server.mjs --real     # real rules: 1 point per 1,000,000 gp
//   ./gradlew run -PpointsApi=http://localhost:8787
//
// Open http://localhost:8787 for link codes, points and the drop log.
// Optional: a Discord webhook URL in tools/.points-test/webhook.txt (or DISCORD_WEBHOOK) also posts links and drops to that Discord channel
// (output only, like the bot's points log; nothing is read back from Discord).
// Data is kept in tools/.points-test/data.json (git-ignored); delete it to start over.
import { createServer } from 'node:http';
import { createHmac, randomBytes, timingSafeEqual } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const PORT = Number(process.env.PORT || 8787);
const REAL = process.argv.includes('--real');
const GP_PER_POINT = REAL ? 1_000_000 : 1;
const MIN_VALUE = REAL ? 1_000_000 : 1;
const MAX_SKEW_MS = 5 * 60_000; // signed requests older or newer than this are refused
const PER_MINUTE = 60; // per linked account
const DIR = join(dirname(fileURLToPath(import.meta.url)), '.points-test');
const FILE = join(DIR, 'data.json');

mkdirSync(DIR, { recursive: true });
let db;
try {
  db = JSON.parse(readFileSync(FILE, 'utf8'));
} catch {
  db = { codes: {}, links: {}, drops: [], seen: {} };
}
const save = () => writeFileSync(FILE, JSON.stringify(db, null, 2));

function newCode() {
  const code = 'TEST-' + randomBytes(3).toString('hex').toUpperCase();
  db.codes[code] = { createdAt: Date.now() };
  save();
  return code;
}
if (!Object.keys(db.codes).length) newCode();

const send = (res, status, body) => {
  res.writeHead(status, { 'content-type': 'application/json' });
  res.end(JSON.stringify(body));
};
const readBody = (req) => new Promise((resolve, reject) => {
  let data = '';
  req.on('data', (c) => {
    data += c;
    if (data.length > 20_000) reject(new Error('too big'));
  });
  req.on('end', () => resolve(data));
  req.on('error', reject);
});

// Prices: the server looks items up itself (OSRS Wiki real-time prices) and only
// falls back to the client's value for untradeables. Coins are worth 1 each.
let prices = {};
let pricesAt = 0;
async function priceOf(itemId) {
  if (itemId === 995) return 1;
  if (Date.now() - pricesAt > 10 * 60_000) {
    try {
      const r = await fetch('https://prices.runescape.wiki/api/v1/osrs/latest', {
        headers: { 'User-Agent': 'syndicate-points-test-server (local plugin testing)' },
        signal: AbortSignal.timeout(8000),
      });
      prices = (await r.json()).data || {};
      pricesAt = Date.now();
    } catch (e) {
      console.log('  (wiki prices unavailable: ' + e.message + ')');
    }
  }
  const p = prices[itemId];
  if (!p) return null;
  return p.high && p.low ? Math.round((p.high + p.low) / 2) : p.high || p.low || null;
}

let hook = process.env.DISCORD_WEBHOOK || '';
try {
  hook ||= readFileSync(join(DIR, 'webhook.txt'), 'utf8').trim(); // tools/.points-test/webhook.txt (git-ignored)
} catch {
  /* no file */
}
const WEBHOOK = /^https:\/\/(discord\.com|discordapp\.com)\/api\/webhooks\//.test(hook) ? hook : '';
function discord(embed) {
  if (!WEBHOOK) return;
  fetch(WEBHOOK, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ username: 'Drop points (test)', allowed_mentions: { parse: [] }, embeds: [{ timestamp: new Date().toISOString(), ...embed }] }),
    signal: AbortSignal.timeout(8000),
  }).then((r) => { if (!r.ok) console.log('  (Discord returned ' + r.status + ')'); }).catch((e) => console.log('  (Discord: ' + e.message + ')'));
}

const recent = {}; // linkId -> request times
let linkFails = []; // times of wrong link codes (stops guessing)
const total = (rsnKey) => db.drops.filter((d) => d.rsnKey === rsnKey).reduce((s, d) => s + d.points, 0);
const norm = (s) => String(s || '').toLowerCase().replace(/[_\s ]+/g, ' ').trim();

async function link(req, res) {
  const b = JSON.parse(await readBody(req));
  // Forgiving: "TEST-C09732", "test c09732" and "C09732" are the same code.
  const typed = String(b.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '').replace(/^TEST/, '');
  const code = 'TEST-' + typed;
  const now = Date.now();
  linkFails = linkFails.filter((t) => now - t < 60_000);
  if (linkFails.length >= 10) return send(res, 429, { error: 'Too many wrong codes. Wait a minute and try again.' });
  if (!typed || !db.codes[code]) {
    linkFails.push(now);
    return send(res, 400, { error: 'That code is not valid or was already used.' });
  }
  if (!b.rsn || !/^-?\d+$/.test(String(b.accountHash || ''))) return send(res, 400, { error: 'Log in first.' });
  delete db.codes[code];
  // One link per OSRS account: linking again replaces the old key.
  for (const [id, l] of Object.entries(db.links)) if (l.accountHash === String(b.accountHash)) delete db.links[id];
  const linkId = randomBytes(8).toString('hex');
  const key = randomBytes(32).toString('hex');
  db.links[linkId] = { key, rsn: b.rsn, rsnKey: norm(b.rsn), accountHash: String(b.accountHash), linkedAt: new Date().toISOString() };
  save();
  console.log(`LINKED  ${b.rsn} (code ${code})`);
  discord({ title: 'Account linked', color: 0x2348d8, description: `**${b.rsn}** linked the plugin. Their drops now earn points.` });
  send(res, 200, { linkId, key, rsn: b.rsn, minValue: MIN_VALUE });
}

async function drop(req, res) {
  const raw = await readBody(req);
  const l = db.links[req.headers['x-link']];
  if (!l) return send(res, 401, { error: 'Not linked.' });
  const ts = String(req.headers['x-ts'] || '');
  if (!/^\d+$/.test(ts) || Math.abs(Date.now() - Number(ts)) > MAX_SKEW_MS) return send(res, 400, { error: 'Request too old (check the PC clock).' });
  const want = createHmac('sha256', l.key).update(ts + '.' + raw).digest();
  const got = Buffer.from(String(req.headers['x-sig'] || ''), 'hex');
  if (got.length !== want.length || !timingSafeEqual(got, want)) {
    console.log(`REFUSED bad signature for ${l.rsn}`);
    return send(res, 401, { error: 'Bad signature.' });
  }
  const b = JSON.parse(raw);
  if (String(b.accountHash) !== l.accountHash) return send(res, 403, { error: 'This key belongs to another account.' });
  if (db.seen[b.id]) return send(res, 200, { item: b.item, points: 0, note: 'duplicate' });

  const now = Date.now();
  const times = (recent[req.headers['x-link']] ||= []).filter((t) => now - t < 60_000);
  times.push(now);
  recent[req.headers['x-link']] = times;
  if (times.length > PER_MINUTE) return send(res, 429, { error: 'Too many drops at once.' });

  const qty = Math.max(1, Number(b.qty) || 1);
  const unit = await priceOf(Number(b.itemId));
  const value = unit == null ? Math.max(0, Number(b.value) || 0) : unit * qty;
  const points = Math.floor(value / GP_PER_POINT);
  db.seen[b.id] = now;
  if (points > 0) {
    db.drops.push({ at: new Date().toISOString(), rsn: l.rsn, rsnKey: l.rsnKey, item: b.item, qty, source: b.source, value, priced: unit == null ? 'client' : 'wiki', points });
  }
  save();
  const t = total(l.rsnKey);
  console.log(`DROP    ${l.rsn}: ${qty > 1 ? qty + ' x ' : ''}${b.item} from ${b.source || '?'} = ${value.toLocaleString('en-GB')} gp -> +${points} (total ${t})`);
  if (points > 0) {
    discord({
      title: `${l.rsn}: ${qty > 1 ? qty + ' x ' : ''}${b.item}`,
      color: 0xf0c86a,
      description: `+**${points.toLocaleString('en-GB')}** point${points === 1 ? '' : 's'} (${t.toLocaleString('en-GB')} total)`,
      fields: [
        { name: 'From', value: String(b.source || 'Unknown').slice(0, 100), inline: true },
        { name: 'Value', value: `${value.toLocaleString('en-GB')} gp`, inline: true },
      ],
      footer: { text: REAL ? 'Test server, real rules' : 'Test server, 1 gp = 1 point' },
    });
  }
  send(res, 200, { item: b.item, points, total: t });
}

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
function page(res) {
  const totals = {};
  for (const d of db.drops) totals[d.rsn] = (totals[d.rsn] || 0) + d.points;
  const rows = Object.entries(totals).sort((a, b) => b[1] - a[1]).map(([r, p]) => `<tr><td>${esc(r)}</td><td>${p.toLocaleString('en-GB')}</td></tr>`).join('');
  const drops = db.drops.slice(-40).reverse().map((d) => `<tr><td>${esc(d.at.slice(11, 19))}</td><td>${esc(d.rsn)}</td><td>${d.qty > 1 ? d.qty + ' x ' : ''}${esc(d.item)}</td><td>${esc(d.source || '')}</td><td>${d.value.toLocaleString('en-GB')} gp (${d.priced})</td><td>+${d.points}</td></tr>`).join('');
  const links = Object.values(db.links).map((l) => `<li>${esc(l.rsn)} <small>linked ${esc(l.linkedAt.slice(0, 16).replace('T', ' '))}</small></li>`).join('');
  const codes = Object.keys(db.codes).map((c) => `<code>${c}</code>`).join(' ');
  res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
  res.end(`<!doctype html><meta charset="utf-8"><meta http-equiv="refresh" content="5"><title>Drop points test</title>
<body style="font:15px/1.5 system-ui;max-width:900px;margin:30px auto;padding:0 20px;background:#111;color:#eee">
<h1>Drop points test server</h1><p>Mode: <b>${REAL ? 'real rules, 1 point per 1,000,000 gp' : 'TEST, 1 gp = 1 point'}</b>. Refreshes every 5 seconds.</p>
<h2>Link codes (one use each)</h2><p>${codes || 'none'} <form method="post" action="/new-code" style="display:inline"><button>New code</button></form></p>
<h2>Linked accounts</h2><ul>${links || '<li>none yet</li>'}</ul>
<h2>Points</h2><table cellpadding="4">${rows || '<tr><td>No points yet</td></tr>'}</table>
<h2>Latest drops</h2><table cellpadding="4">${drops}</table></body>`);
}

createServer(async (req, res) => {
  try {
    if (req.method === 'POST' && req.url === '/api/points/link') return await link(req, res);
    if (req.method === 'POST' && req.url === '/api/points/drop') return await drop(req, res);
    if (req.method === 'POST' && req.url === '/new-code') {
      console.log('CODE    ' + newCode());
      res.writeHead(303, { location: '/' });
      return res.end();
    }
    if (req.method === 'GET' && req.url === '/') return page(res);
    send(res, 404, { error: 'Not found' });
  } catch (e) {
    console.error(e);
    send(res, 500, { error: 'Server error' });
  }
}).listen(PORT, '127.0.0.1', () => {
  console.log(`Drop points test server: http://localhost:${PORT}  (${REAL ? 'real rules' : 'TEST: 1 gp = 1 point'})`);
  console.log('Link code(s): ' + Object.keys(db.codes).join(', '));
  console.log(WEBHOOK ? 'Posting to Discord: yes' : 'Posting to Discord: no (set DISCORD_WEBHOOK to turn on)');
});
