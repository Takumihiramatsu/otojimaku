// 「先に字幕化して見る」を、本物のChromiumで動画を再生して確かめる。
// 使い方: node chrome/test/prepare.mjs <make_video.shの出力フォルダ> <画面写真の保存先>
// SLOW=1 を付けると、処理が追いつかず映像を何度も待たせる状況で確かめる。暗号化した locked.mp4 があれば、それも確かめる。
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
if (process.env.SLOW) {
  const js = fs.readFileSync(ext + '/offscreen.js', 'utf8'), from = 'HOLD = 120, GO = 30';
  if (!js.includes(from)) throw new Error('テスト用の差し込み位置が見つかりません');
  fs.writeFileSync(ext + '/offscreen.js', js.replace(from, 'HOLD = 3, GO = 0'));
}
// LAG=0.2 のように付けると、音の出力が0.2秒遅れる機器（Bluetoothなど）を再現し、自動の時刻合わせを確かめる
if (process.env.LAG) {
  const js = fs.readFileSync(ext + '/content.js', 'utf8'), from = 'media: video.currentTime, wall';
  if (!js.includes(from)) throw new Error('テスト用の差し込み位置が見つかりません');
  fs.writeFileSync(ext + '/content.js', js.replace(from, `media: video.currentTime - video.playbackRate * ${+process.env.LAG}, wall`));
}
// フォルダの場所から決まる拡張機能のID。ボタンを押す代わりに、タブの音の受け取りを許す
const id = [...crypto.createHash('sha256').update(fs.realpathSync(ext)).digest('hex').slice(0, 32)].map((c) => 'abcdefghijklmnop'[parseInt(c, 16)]).join('');

const html = `<!DOCTYPE html><meta charset=utf-8><title>テスト動画</title><style>body{margin:0;background:#000}video{width:100vw;height:100vh}</style>
<video id=v controls></video><script>
const v=document.getElementById('v'),b=(h)=>btoa(String.fromCharCode(...h.match(/../g).map((x)=>parseInt(x,16)))).replace(/\\+/g,'-').replace(/\\//g,'_').replace(/=/g,'');
(async()=>{if(location.search!=='?locked'){v.src='/plain.webm';return}
const a=await navigator.requestMediaKeySystemAccess('org.w3.clearkey',[{initDataTypes:['cenc','keyids'],audioCapabilities:[{contentType:'audio/mp4; codecs="opus"'}]}]);
const k=await a.createMediaKeys();await v.setMediaKeys(k);const s=k.createSession();
s.addEventListener('message',(e)=>s.update(new TextEncoder().encode(JSON.stringify({keys:[{kty:'oct',kid:b('101112131415161718191a1b1c1d1e1f'),k:b('000102030405060708090a0b0c0d0e0f')}]}))));
await s.generateRequest('keyids',new TextEncoder().encode(JSON.stringify({kids:[b('101112131415161718191a1b1c1d1e1f')]})));
const ms=new MediaSource();v.src=URL.createObjectURL(ms);await new Promise((r)=>ms.onsourceopen=r);
const sb=ms.addSourceBuffer('audio/mp4; codecs="opus"');sb.appendBuffer(await(await fetch('/locked.mp4')).arrayBuffer());sb.onupdateend=()=>ms.readyState==='open'&&ms.endOfStream();
})().catch((e)=>document.title='エラー '+e.message);</script>`;
const server = http.createServer((q, r) => {
  const f = path.join(videos, path.basename(q.url.split('?')[0]));
  if (!/webm|mp4/.test(q.url)) return r.writeHead(200, { 'content-type': 'text/html' }).end(html);
  const size = fs.statSync(f).size, m = /bytes=(\d+)-(\d*)/.exec(q.headers.range ?? '');
  const from = m ? +m[1] : 0, to = m?.[2] ? +m[2] : size - 1;
  r.writeHead(m ? 206 : 200, { 'content-type': f.endsWith('webm') ? 'video/webm' : 'video/mp4', 'accept-ranges': 'bytes', 'content-length': to - from + 1,
    ...(m && { 'content-range': `bytes ${from}-${to}/${size}` }) });
  fs.createReadStream(f, { start: from, end: to }).pipe(r);
}).listen(0);
const url = `http://localhost:${server.address().port}/`;

const ctx = await chromium.launchPersistentContext('', {
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : { channel: 'chromium' }), headless: true, viewport: { width: 1280, height: 720 },
  ignoreDefaultArgs: ['--mute-audio'],
  args: [`--disable-extensions-except=${ext}`, `--load-extension=${ext}`, `--allowlisted-extension-id=${id}`, '--autoplay-policy=no-user-gesture-required',
    ...(process.getuid?.() === 0 ? ['--no-sandbox'] : [])],
});
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(ok ? 'OK ' : 'NG ', name, detail);
  if (!ok) failures.push(name);
};
try {
  const sw = ctx.serviceWorkers()[0] ?? await ctx.waitForEvent('serviceworker');
  const read = (page) => page.evaluate(() => {
    const host = [...document.documentElement.children].find((e) => e.shadowRoot), v = document.getElementById('v');
    const root = host?.shadowRoot, rows = (q) => [...root.querySelectorAll(q)].map((e) => e.textContent);
    return { t: v.currentTime, paused: v.paused, rate: v.playbackRate, pitch: v.preservesPitch, muted: v.muted, volume: v.volume,
      ...(root && { panel: root.querySelector('.panel').hidden ? '' : root.querySelector('.panel').innerText, state: rows('.state').join(''),
        sounds: rows('.top .row:not(.state)'), speech: rows('.bottom .row') }), on: !!root };
  });
  const run = (mode) => sw.evaluate(async ([u, mode]) => {
    const [tab] = await chrome.tabs.query({ url: u + '*' });
    await start({ tabId: tab.id, mode });
  }, [url, mode]);
  const tell = (cmd) => sw.evaluate(async ([u, cmd]) => {
    const [tab] = await chrome.tabs.query({ url: u + '*' });
    return chrome.tabs.sendMessage(tab.id, { cmd });
  }, [url, cmd]);
  const alive = () => sw.evaluate(() => chrome.offscreen.hasDocument());
  const prepared = async (page, limit = 180) => {
    const states = new Set(), began = Date.now();
    let shot = 0;
    for (;;) {
      const r = await read(page);
      if (r.panel) states.add(r.panel.split('\n')[0]);
      if (/ [2-9]\d%|　[2-9]\d%/.test(r.panel ?? '') && !shot++) await page.screenshot({ path: shots + '/4_prepare.png' });
      if (r.state && !r.panel) return { ...r, sec: (Date.now() - began) / 1000 };
      if (Date.now() - began > limit * 1000) throw new Error('準備が終わりません: ' + JSON.stringify([r, ...states]));
      await page.waitForTimeout(200);
    }
  };

  for (const kind of ['plain', 'locked'].filter((k) => k === 'plain' || fs.existsSync(videos + '/locked.mp4'))) {
    const page = await ctx.newPage();
    await page.goto(url + (kind === 'locked' ? '?locked' : ''));
    await page.waitForFunction(() => document.getElementById('v').readyState >= 2, null, { timeout: 15000 });
    await page.evaluate(() => Object.assign(document.getElementById('v'), { volume: 0.4, muted: true }));
    await run('prepare');
    const waits = page.evaluate(() => new Promise((done) => {
      const v = document.getElementById('v');
      let n = 0;
      v.addEventListener('pause', () => n++);
      v.addEventListener('ratechange', () => v.playbackRate === 1 && done(n));
    }));
    const other = await ctx.newPage(); // 準備の間、別のタブを前に出しておく
    await other.goto('about:blank');
    await other.bringToFront();
    const r = await prepared(page);
    console.log('準備中のタブの状態', await page.evaluate(() => document.visibilityState));
    await other.close();
    await page.bringToFront();
    if (process.env.SLOW) check(kind + ': 途中で何度も待たせた', (await waits) >= 3, (await waits) + '回');
    console.log(kind, '準備', r.sec.toFixed(0), '秒', r.state);
    check(kind + ': 準備できた', r.state.includes('準備ができました'));
    check(kind + ': 動画の設定が元に戻る', r.t < 0.1 && r.paused && r.rate === 1 && r.pitch && r.muted && Math.abs(r.volume - 0.4) < 0.01, JSON.stringify(r));
    check(kind + ': 音の受け取りを終えている', !(await alive()));
    // 等速で最後まで流し、字幕が出た時刻を記録する
    await page.evaluate(() => {
      const v = document.getElementById('v'), log = (window.log = []), root = [...document.documentElement.children].find((e) => e.shadowRoot).shadowRoot;
      let last = '';
      setInterval(() => {
        const s = [...root.querySelectorAll('.bottom .row, .top .row')].filter((e) => !e.hidden).map((e) => e.textContent);
        if (s.join() !== last) log.push([v.currentTime, ...s]);
        last = s.join();
      }, 20);
      v.play();
    });
    await page.waitForFunction(() => document.getElementById('v').currentTime > 9);
    await page.screenshot({ path: `${shots}/5_watch_${kind}.png` });
    await page.waitForFunction(() => document.getElementById('v').currentTime > 59, null, { timeout: 110000 });
    const log = await page.evaluate(() => window.log);
    for (const l of log) console.log('  ', l[0].toFixed(2), l.slice(1).join(' ／ '));
    const first = (w) => log.find((l) => l.slice(1).some((s) => s.includes(w)))?.[0] ?? NaN;
    // 音の実際の始まり（秒）：テスト音声の作り方から決まる
    for (const [w, at] of [['ヤンバルクイナ', 7.09], ['打ち上げの', 14.1], ['はぐれた傘', 26.8]]) {
      check(`${kind}: 「${w}」のズレ`, Math.abs(first(w) - at) < 0.5, (first(w) - at).toFixed(2) + '秒');
    }
    // 2人が間を置かずに話す掛け合いを、話す人ごとに分けて出しているか
    const talk = ['おじいさん', '成功率は高い', '話を聞かせた', '打ち上げ費用'].map((w) => log.filter((l) => l[0] > 47).flatMap((l) => l.slice(1)).find((s) => s.includes(w)) ?? '');
    const who = talk.map((s) => /^話者(.)/.exec(s)?.[1]);
    const split = new Set(talk).size === 4 && who[0] && who[1] && who[0] !== who[1] && who[2] === who[0] && who[3] === who[1];
    // 4つのセリフだけでは声の材料が少なく、音の切れ目の位置によって20回に1回ほど分けきれない（正しさは、788セリフの測定で見る）。
    // ここでは、2人以上に分かれていることを条件にする。映像を何度も止める条件では、記録だけにする
    if (process.env.SLOW) console.log('（参考）', talk.join(' ／ '));
    else check(kind + ': 掛け合いに2人以上の話者', new Set(who.filter(Boolean)).size >= 2, (split ? '' : '（分けきれない所あり）') + talk.join(' ／ '));
    check(kind + ': 犬', Math.abs(first('犬') - 2) < 1, first('犬').toFixed(2) + '（音は2.0秒から）');
    check(kind + ': 雨', Math.abs((first('雨') || first('水の音')) - 41.9) < 1.5, (first('雨') || first('水の音')).toFixed(2) + '（音は41.9秒から）');
    // 巻き戻しても、その場面の字幕が出るか
    await page.evaluate(() => { const v = document.getElementById('v'); v.pause(); v.currentTime = 15; });
    await page.waitForTimeout(600);
    check(kind + ': 巻き戻し・一時停止でも出る', (await read(page)).speech.join('').includes('打ち上げ'));
    if (kind === 'plain' && !process.env.SLOW && !process.env.LAG) {
      const kept = await sw.evaluate(async () => JSON.stringify([await chrome.storage.local.get(null), await caches.keys(), await indexedDB.databases()]));
      const pageKept = await page.evaluate(async () => JSON.stringify([{ ...localStorage }, { ...sessionStorage }, await caches.keys(), await indexedDB.databases()]));
      check('初期設定では、文字も音も保存していない', kept === '[{},[],[]]' && pageKept === '[{},{},[],[]]', kept + pageKept);
      await tell('stop');
      check('停止で字幕が消える', !(await read(page)).on);
      // 途中で切り上げる
      await run('prepare');
      await page.waitForFunction(() => { const v = document.getElementById('v'); return v.playbackRate === 3 && v.currentTime > 18 && v.currentTime < 40; }, null, { timeout: 60000, polling: 50 });
      await tell('finish');
      const half = await prepared(page);
      check('途中で切り上げられる', /準備ができました（0分00秒〜0分[12]\d秒）/.test(half.state), half.state);
      await page.evaluate(() => { const v = document.getElementById('v'); v.currentTime = 40; v.play(); });
      await page.waitForTimeout(700);
      check('準備していない所では知らせる', (await read(page)).state.includes('準備ができていません'));
      await page.waitForTimeout(6500);
      check('その知らせは、しばらくで消える', (await read(page)).state === '');
      // 準備の途中で停止すると、元の状態に戻るか
      await page.evaluate(() => { const v = document.getElementById('v'); v.pause(); v.currentTime = 30; });
      await run('prepare');
      await page.waitForFunction(() => document.getElementById('v').playbackRate === 3, null, { timeout: 60000 });
      await tell('stop');
      await page.waitForTimeout(500);
      const back = await read(page);
      check('準備中の停止で元に戻る', !back.on && back.rate === 1 && Math.abs(back.t - 30) < 0.5, JSON.stringify(back));
      // 残す設定にすると、ページを開き直しても、準備なしで見られるか
      await sw.evaluate(() => chrome.storage.local.set({ keep: 1 }));
      await page.evaluate(() => { const v = document.getElementById('v'); v.pause(); v.currentTime = 0; });
      await run('prepare');
      const saved = await prepared(page);
      check('字幕を残せる', saved.state.includes('このパソコンに残しました'), saved.state);
      const box = await sw.evaluate(async () => (await chrome.storage.local.get(null)));
      const [name, entry] = Object.entries(box).find(([k]) => k.startsWith('kept:')) ?? [];
      check('残すのは文字と時刻だけ', !!entry && Object.keys(entry).sort().join() === 'from,length,made,shift,sounds,speech,title,to'
        && entry.speech.every((c) => Object.values(c).every((v) => ['string', 'number', 'undefined'].includes(typeof v))), `${name} ${JSON.stringify(entry).length}文字`);
      await run('prepare'); // 途中で切り上げても、前に残した長い字幕は消えない（60秒より短い作品なので、長さを変えて確かめる）
      await sw.evaluate(async (k) => { const e = (await chrome.storage.local.get(k))[k]; await chrome.storage.local.set({ [k]: { ...e, from: -100 } }); }, name);
      const older = await prepared(page);
      check('短い字幕で上書きしない', older.state.includes('前に残した長い字幕は、そのままです'), older.state);
      await sw.evaluate(([k, e]) => chrome.storage.local.set({ [k]: e }), [name, entry]);
      await page.reload();
      await page.waitForFunction(() => document.getElementById('v').readyState >= 2, null, { timeout: 15000 });
      await run('kept');
      const again = await read(page);
      check('残した字幕を、待たずに読み込める', again.state.includes('残しておいた字幕を読み込みました') && !again.panel && !(await alive()), again.state);
      await page.evaluate(() => { const v = document.getElementById('v'); v.muted = true; v.currentTime = 13; v.play(); });
      let seenAt = NaN;
      for (let i = 0; i < 150 && Number.isNaN(seenAt); i++) {
        const s = await read(page);
        if (s.speech.join('').includes('打ち上げの')) seenAt = s.t;
        else await page.waitForTimeout(20);
      }
      check('残した字幕も映像に合う', Math.abs(seenAt - 14.1) < 0.5, (seenAt - 14.1).toFixed(2) + '秒');
      // ボタンの画面：残した字幕で見る・消す
      const popup = await ctx.newPage();
      await popup.setViewportSize({ width: 332, height: 760 });
      await popup.addInitScript((u) => {
        const query = chrome.tabs.query.bind(chrome.tabs);
        chrome.tabs.query = () => query({ url: u + '*' });
      }, url);
      await popup.goto(`chrome-extension://${id}/popup.html`);
      await popup.waitForSelector('#shelf:not([hidden])');
      await popup.click('#shelf summary');
      await popup.click('#looks summary');
      await popup.screenshot({ path: shots + '/7_popup_kept.png' });
      check('ボタンの画面に、残した字幕が出る', (await popup.textContent('#shelf')).includes('テスト動画') && (await popup.inputValue('#keep')) === '1', await popup.textContent('#kept'));
      check('見ている間は、止める・合わせるボタンが最初に出る', await popup.isVisible('#stop') && await popup.isVisible('#timing') && await popup.isHidden('#prepare'), await popup.textContent('#doing'));
      // 帯の色と透過：再生中の字幕と見本が、すぐに変わる
      const bandOf = (p, inPage) => p.evaluate((inPage) => {
        const root = inPage ? [...document.documentElement.children].find((e) => e.shadowRoot).shadowRoot : document.getElementById('look');
        const row = [...root.querySelectorAll('.row')].find((r) => !r.hidden && r.textContent);
        return getComputedStyle(row).backgroundColor + ' ' + getComputedStyle(row).webkitTextStrokeColor;
      }, inPage);
      await page.evaluate(() => { const v = document.getElementById('v'); v.pause(); v.currentTime = 14.6; });
      await page.waitForTimeout(400);
      const usual = await bandOf(page, true);
      check('帯は、初めは黒・透過50%', usual.startsWith('rgba(0, 0, 0, 0.5)'), usual);
      await page.screenshot({ path: shots + '/8_band_black50.png' });
      for (const [name, color, clear, want] of [['white30', '5', '30', 'rgba(255, 255, 255, 0.7) rgb(255, 255, 255)'], ['navy0', '2', '0', 'rgb(11, 35, 80) rgb(0, 0, 0)'], ['none', '0', '100', 'rgba(0, 0, 0, 0) rgb(0, 0, 0)']]) {
        await popup.selectOption('#bandColor', color);
        await popup.evaluate((v) => { const e = document.getElementById('bandClear'); e.value = v; e.dispatchEvent(new Event('input')); }, clear);
        await page.waitForTimeout(300);
        const got = [await bandOf(page, true), await bandOf(popup, false)];
        check(`帯を変えると、すぐ変わる（${name}）`, got.every((g) => g === want), JSON.stringify(got));
        await page.screenshot({ path: `${shots}/8_band_${name}.png` });
        await popup.screenshot({ path: `${shots}/8_popup_${name}.png` });
      }
      await popup.selectOption('#size', '3');
      await popup.selectOption('#place', '1');
      await popup.click('#timing [data-step="1"]');
      await page.waitForTimeout(300);
      const big = await page.evaluate(() => {
        const h = [...document.documentElement.children].find((e) => e.shadowRoot), r = [...h.shadowRoot.querySelectorAll('.bottom .row')][0];
        return { size: parseFloat(getComputedStyle(r).fontSize) / innerWidth, side: getComputedStyle(h.shadowRoot.querySelector('.top')).alignItems };
      });
      check('文字の大きさと場所も、すぐ変わる', Math.abs(big.size - 0.039) < 0.002 && big.side.endsWith('end'), JSON.stringify(big));
      check('タイミングを0.1秒ずつ変えられる', (await popup.textContent('#timing .nudge')) === '0.1秒 遅く');
      await popup.screenshot({ path: shots + '/8_popup_watch.png', fullPage: true });
      await popup.click('#forget');
      await popup.waitForSelector('#shelf', { state: 'hidden' });
      check('残した字幕を消せる', (await sw.evaluate(async () => Object.keys(await chrome.storage.local.get(null)))).every((k) => !k.startsWith('kept:')) && await popup.evaluate(() => document.getElementById('kept').hidden));
      await popup.close();
      await tell('stop');
      await run('kept');
      check('消した後は、残っていないと知らせる', (await read(page)).state.includes('残っていません'));
      await tell('stop');
      await sw.evaluate(() => chrome.storage.local.clear());
      // 待たずに見る方法でも、動画の音を直接使う
      await page.evaluate(() => { const v = document.getElementById('v'); v.muted = false; v.currentTime = 0; });
      await run('speech');
      await page.waitForFunction(() => [...document.documentElement.children].find((e) => e.shadowRoot)?.shadowRoot.querySelector('.state').hidden, null, { timeout: 60000 });
      await page.evaluate(() => { document.getElementById('v').play(); });
      const seen = new Set();
      for (let i = 0; i < 90; i++) { (await read(page)).speech.forEach((s) => seen.add(s)); await page.waitForTimeout(200); }
      check('すぐ見る：動画の音から字幕', [...seen].join('').includes('十八歳'), JSON.stringify([[...seen], await read(page), await alive()]));
      await tell('stop');
      await sw.evaluate(() => stop());
    }
    await page.close();
  }
} finally {
  await ctx.close();
  server.close();
}
if (failures.length) {
  console.error('失敗: ' + failures.join(', '));
  process.exit(1);
}
