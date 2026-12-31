// 予約（最大3件）を、本物のChromiumで確かめる。使い方: node chrome/test/line.mjs <make_video.shの出力フォルダ> <画面写真の保存先>
// 動画の自動再生は、ふつうのChromeと同じ制限のままにする。
import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { chromium } from 'playwright';

const [videos, shots] = process.argv.slice(2).map((p) => path.resolve(p));
fs.mkdirSync(shots, { recursive: true });
const ext = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'oto-')), 'ext');
fs.cpSync('dist/otojimaku-chrome', ext, { recursive: true });
const manifest = JSON.parse(fs.readFileSync(ext + '/manifest.json'));
manifest.host_permissions = ['http://localhost/*']; // 本番はボタンを押したタブだけ（activeTab）
fs.writeFileSync(ext + '/manifest.json', JSON.stringify(manifest));
const id = [...crypto.createHash('sha256').update(fs.realpathSync(ext)).digest('hex').slice(0, 32)].map((c) => 'abcdefghijklmnop'[parseInt(c, 16)]).join('');

// 2件目は、前に途中まで見た所から始まり、映像が少し遅れて出る
const html = (n) => `<!DOCTYPE html><meta charset=utf-8><title>作品${n}</title><style>body{margin:0;background:#000}video{width:100vw;height:100vh}</style>
<video id=v controls></video><script>setTimeout(()=>{const v=document.getElementById('v');v.src='/${n === '2' ? 'turned' : 'plain'}.webm';${n === '2' ? 'v.currentTime=20;' : ''}},${n === '2' ? 3000 : 0})</script>`;
const server = http.createServer((q, r) => {
  const name = path.basename(q.url.split('?')[0]);
  if (!name.endsWith('webm')) return r.writeHead(200, { 'content-type': 'text/html' }).end(html(name));
  const f = path.join(videos, name), size = fs.statSync(f).size, m = /bytes=(\d+)-(\d*)/.exec(q.headers.range ?? '');
  const from = m ? +m[1] : 0, to = m?.[2] ? +m[2] : size - 1;
  r.writeHead(m ? 206 : 200, { 'content-type': 'video/webm', 'accept-ranges': 'bytes', 'content-length': to - from + 1, ...(m && { 'content-range': `bytes ${from}-${to}/${size}` }) });
  fs.createReadStream(f, { start: from, end: to }).pipe(r);
}).listen(0);
const url = `http://localhost:${server.address().port}/play/`;

const ctx = await chromium.launchPersistentContext('', {
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : { channel: 'chromium' }), headless: true, viewport: { width: 1280, height: 720 }, ignoreDefaultArgs: ['--mute-audio'],
  args: [`--disable-extensions-except=${ext}`, `--load-extension=${ext}`, `--allowlisted-extension-id=${id}`, ...(process.getuid?.() === 0 ? ['--no-sandbox'] : [])],
});
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(ok ? 'OK ' : 'NG ', name, detail);
  if (!ok) failures.push(name);
};
try {
  const sw = ctx.serviceWorkers()[0] ?? await ctx.waitForEvent('serviceworker');
  const page = await ctx.newPage();
  const popup = async () => {
    const p = await ctx.newPage();
    await p.setViewportSize({ width: 332, height: 860 });
    await p.addInitScript((u) => {
      const query = chrome.tabs.query.bind(chrome.tabs);
      chrome.tabs.query = () => query({ url: u + '*' });
      window.close = () => {};
    }, url);
    await p.goto(`chrome-extension://${id}/popup.html`);
    await p.waitForTimeout(400);
    return p;
  };
  const read = () => page.evaluate(() => {
    const host = [...document.documentElement.children].find((e) => e.shadowRoot), v = document.getElementById('v'), root = host?.shadowRoot;
    return { t: v?.currentTime, rate: v?.playbackRate, paused: v?.paused, panel: root && !root.querySelector('.panel').hidden ? root.querySelector('.panel').innerText : '',
      state: root ? [...root.querySelectorAll('.state')].filter((e) => !e.hidden).map((e) => e.textContent).join('') : '', speech: root ? [...root.querySelectorAll('.bottom .row')].map((e) => e.textContent) : [] };
  }).catch(() => ({ panel: '', state: '', speech: [] }));
  const open = async (n) => { await page.goto(url + n); await page.waitForFunction(() => document.getElementById('v').readyState >= 2, null, { timeout: 15000 }); };
  const list = () => sw.evaluate(async () => (await chrome.storage.local.get('line')).line ?? null);
  const kept = () => sw.evaluate(async () => Object.keys(await chrome.storage.local.get(null)).filter((k) => k.startsWith('kept:')).length);

  for (const n of ['1', '2', '3', '4']) {
    await open(n);
    const p = await popup();
    if (n === '1') await p.click('#line summary');
    await p.click('#reserve');
    await p.waitForTimeout(400);
    const note = await p.textContent('#note');
    if (n === '4') check('4件目は断る', note.includes('3件まで'), note);
    if (n === '3') await p.screenshot({ path: shots + '/9_popup_line.png' });
    if (n === '4') { // 3件目を外す
      await p.click('#line li:nth-child(3) button');
      await p.waitForTimeout(300);
      check('外せる', (await list()).items.map((i) => i.title).join() === '作品1,作品2', JSON.stringify(await list()));
    }
    await p.close();
  }
  await open('1');
  await page.mouse.click(600, 300); // 利用者が動画を触った状態
  await page.evaluate(() => { const v = document.getElementById('v'); v.pause(); v.currentTime = 0; });
  const p = await popup();
  await p.click('#run');
  const seen = [], began = Date.now();
  let r, shot = 0;
  for (;;) {
    r = await read();
    const line = [r.panel.split('\n')[0].replace(/\d+%/, ''), r.state].join('|');
    if (seen.at(-1) !== line) { seen.push(line); console.log(((Date.now() - began) / 1000).toFixed(0), page.url().slice(-1), line, r.panel.split('\n').slice(1).join(' ')); }
    if (r.panel.includes('2/2件目') && !shot++) await page.screenshot({ path: shots + '/9_second.png' });
    if (r.state.includes('件の字幕ができました')) break;
    if (Date.now() - began > 300000) throw new Error('終わりません');
    await page.waitForTimeout(300);
  }
  await page.screenshot({ path: shots + '/9_all_done.png' });
  check('2件目へ自動で進んだ', seen.some((s) => s.includes('（2/2件目）')));
  check('終わると1件目に戻り、すぐ見られる', page.url().endsWith('/1') && r.state.includes('2件の字幕'), r.state);
  check('2件とも残っている', await kept() === 2);
  check('予約は空になる', await list() === null);
  await p.reload();
  await p.waitForSelector('#shelf:not([hidden])');
  check('見終わったら消えると分かる', (await p.textContent('#shelf')).includes('見終わったら消えます'));
  await p.close();
  const watch = async (word, at) => {
    await page.evaluate((from) => { const v = document.getElementById('v'); v.muted = true; v.currentTime = from; v.play(); }, at - 1.5);
    let t = NaN;
    for (let i = 0; i < 200 && Number.isNaN(t); i++) {
      const s = await read();
      if (s.speech.join('').includes(word)) t = s.t;
      else await page.waitForTimeout(20);
    }
    return t - at;
  };
  const one = await watch('打ち上げの', 14.1);
  check('1件目の字幕が映像に合う', Math.abs(one) < 0.5, one.toFixed(2) + '秒');
  await page.evaluate(() => { const v = document.getElementById('v'); v.currentTime = v.duration - 2; });
  await page.waitForTimeout(1200);
  check('見終わった字幕は消える', await kept() === 1);
  await open('2');
  const q = await popup();
  await q.click('#kept');
  await page.waitForTimeout(1000);
  const two = await watch('はぐれた傘', 26.8 - 24.2);
  check('2件目の字幕が映像に合う', Math.abs(two) < 0.5, two.toFixed(2) + '秒');
  await q.close();
  // 作っている途中でページを離れても、次に開いた時に続けられる
  await open('1');
  await sw.evaluate(async (u) => { await reserve({ url: u + '1', title: '作品1' }); await reserve({ url: u + '2', title: '作品2' }); }, url);
  const s = await popup();
  await s.click('#run');
  await page.waitForFunction(() => document.getElementById('v').playbackRate === 3, null, { timeout: 60000 });
  await page.goto(url + '3');
  await s.reload();
  await s.waitForTimeout(800);
  check('途中で離れると止まり、また始められる', await s.isVisible('#run') && (await list()).running === false && (await list()).items.length === 2, JSON.stringify(await list()));
} finally {
  await ctx.close();
  server.close();
}
if (failures.length) {
  console.error('失敗: ' + failures.join(', '));
  process.exit(1);
}
