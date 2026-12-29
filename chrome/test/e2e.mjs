// 本物のChromiumに拡張機能を入れ、マイクに音声ファイルを流して、動画ページの字幕を確認する。
// 使い方: node chrome/test/e2e.mjs <音声.wav> <画面写真の保存先>
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { chromium } from 'playwright';

const [wav, shots] = process.argv.slice(2).map((p) => path.resolve(p));
fs.mkdirSync(shots, { recursive: true });
const ext = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'oto-')), 'ext');
fs.cpSync('dist/otojimaku-chrome', ext, { recursive: true });
// 本番はボタンを押したタブだけを操作できる（activeTab）。テストではボタンの代わりに、localhostへの許可を足す
const manifest = JSON.parse(fs.readFileSync(ext + '/manifest.json'));
manifest.host_permissions = ['http://localhost/*'];
fs.writeFileSync(ext + '/manifest.json', JSON.stringify(manifest));
// マイクが切れた状況を、テストから起こせるようにする
const off = fs.readFileSync(ext + '/offscreen.js', 'utf8');
const hook = '  attach();\n}\n';
if (!off.includes(hook)) throw new Error('テスト用の差し込み位置が見つかりません');
fs.writeFileSync(ext + '/offscreen.js', off.replace(hook, `  attach();
    chrome.runtime.onMessage.addListener((m) => {
      if (m.cmd !== 'test-mic-end') return;
      const [t] = stream.getAudioTracks();
      t.stop();
      t.dispatchEvent(new Event('ended'));
    });
}
`));

const page_ = `<!DOCTYPE html><meta charset=utf-8><title>テスト動画</title><style>body{margin:0;background:#000}
#v{width:100vw;height:100vh;background:linear-gradient(#5b87a8,#c9a66b)}</style><div id=v></div>`;
const server = http.createServer((_, r) => r.end(page_)).listen(0);
const url = `http://localhost:${server.address().port}/`;

const ctx = await chromium.launchPersistentContext('', {
  ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : { channel: 'chromium' }), headless: true, viewport: { width: 1280, height: 720 },
  args: [`--disable-extensions-except=${ext}`, `--load-extension=${ext}`, '--use-fake-ui-for-media-stream',
    ...(process.getuid?.() === 0 ? ['--no-sandbox'] : []), '--use-fake-device-for-media-stream', `--use-file-for-fake-audio-capture=${wav}`],
});
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(ok ? 'OK ' : 'NG ', name, detail);
  if (!ok) failures.push(name);
};
try {
  const sw = ctx.serviceWorkers()[0] ?? await ctx.waitForEvent('serviceworker');
  const page = await ctx.newPage();
  await page.goto(url);
  page.on('pageerror', (e) => check('ページのエラーなし', false, e.message));
  const read = () => page.evaluate(() => {
    const host = [...document.documentElement.children].find((e) => e.shadowRoot);
    if (!host) return null;
    const [top, bottom] = host.shadowRoot.querySelectorAll('.area');
    return { state: top.querySelector('.state').textContent, sounds: [...top.querySelectorAll('.row:not(.state)')].map((e) => e.textContent),
      speech: [...bottom.querySelectorAll('.row')].map((e) => e.textContent) };
  });
  await page.bringToFront();
  const began = Date.now();
  await sw.evaluate(async (u) => {
    const [tab] = await chrome.tabs.query({ url: u + '*' });
    await chrome.storage.local.set({ input: 'auto' }); // マイクで聞き取る
    await start({ tabId: tab.id, mode: 'speech' });
  }, url);

  const sounds = new Set(), speech = new Set(), states = new Set();
  let ready = 0, shot = 0;
  while (Date.now() - began < 110000) {
    const r = await read();
    if (r) {
      if (r.state) states.add(r.state);
      else if (!ready) console.log('準備完了まで', ((ready = Date.now()) - began) / 1000, '秒');
      r.sounds.forEach((s) => sounds.add(s));
      r.speech.forEach((s) => speech.add(s));
      if (r.speech.some((s) => s.startsWith('話者')) && r.sounds.length && !shot++) await page.screenshot({ path: shots + '/1_page.png' });
    }
    await page.waitForTimeout(100);
    if (ready && Date.now() - ready > 75000) break;
  }
  console.log('状態', [...states], '\n効果音', [...sounds], '\nセリフ（確定）', [...speech].filter((s) => !s.endsWith('…')));
  const all = [...speech].join('');
  check('効果音: 犬', [...sounds].some((s) => s.startsWith('犬')));
  check('効果音: 雨', [...sounds].some((s) => /^(雨|水の音)/.test(s)));
  for (const w of ['ヤンバルクイナ', '十八歳', '打ち上げ', '看板']) check('セリフ: ' + w, all.includes(w));
  check('話している途中の表示', [...speech].some((s) => s.endsWith('…')));
  check('話者の表示', /話者A/.test(all));
  const by = (w) => /^話者(.)/.exec([...speech].find((s) => s.includes(w) && !s.endsWith('…')) ?? '')?.[1];
  check('掛け合いを話す人ごとに分ける', by('おじいさん') && by('およそ百億円') && by('おじいさん') !== by('およそ百億円'), by('おじいさん') + by('およそ百億円'));
  check('処理が追いついている', ![...states].some((s) => s.includes('追いつかず')));

  // 全画面でも手前に出るか
  await page.evaluate(() => document.addEventListener('click', () => document.getElementById('v').requestFullscreen(), { once: true }));
  await page.mouse.click(600, 300);
  await page.waitForFunction(() => document.fullscreenElement);
  await page.waitForFunction(() => {
    const h = [...document.documentElement.children].find((e) => e.shadowRoot);
    return h?.matches(':popover-open') && h.shadowRoot.querySelector('.bottom .row');
  }, null, { timeout: 60000 });
  await page.screenshot({ path: shots + '/2_fullscreen.png' });
  check('全画面での表示', true);

  // 動画の一時停止中は、部屋の物音を字幕にしないか
  await page.evaluate(async () => {
    const c = Object.assign(document.createElement('canvas'), { width: 400, height: 200 });
    const g = c.getContext('2d');
    setInterval(() => g.fillRect(Math.random() * 400, 0, 9, 200), 100);
    const v = Object.assign(document.createElement('video'), { srcObject: c.captureStream(10), id: 'mv' });
    v.style.cssText = 'position:absolute;left:0;top:0;width:400px';
    document.getElementById('v').append(v);
    await v.play();
  });
  const count = async (sec) => {
    let n = 0;
    for (let i = 0; i < sec * 5; i++) {
      const r = await read();
      n += r.sounds.length + r.speech.length;
      await page.waitForTimeout(200);
    }
    return n;
  };
  await page.evaluate(() => document.getElementById('mv').pause());
  await page.waitForTimeout(15000); // 出ている字幕を読み終えるまで
  check('一時停止中は字幕を出さない', (await count(20)) === 0);
  await page.evaluate(() => document.getElementById('mv').play());
  check('再生すると字幕が戻る', (await count(25)) > 0);
  await page.evaluate(() => { document.getElementById('mv').muted = true; });
  await page.waitForTimeout(700);
  check('消音を知らせる', (await read()).state.includes('消音'));
  await page.evaluate(() => document.getElementById('mv').remove());

  // マイクが切れても、自動でつなぎ直して字幕が続くか
  await sw.evaluate(() => chrome.runtime.sendMessage({ cmd: 'test-mic-end' }).catch(() => {}));
  let cut = false, back = false;
  for (let i = 0; i < 400 && !back; i++) {
    const r = await read();
    if (r?.state.includes('つなぎ直し')) cut = true;
    if (cut && !r?.state && r?.sounds.length) back = true;
    await page.waitForTimeout(100);
  }
  check('マイクが切れても自動で復帰', cut && back);

  // 停止すると、字幕もマイクも消えるか
  await sw.evaluate(() => stop());
  await page.waitForTimeout(500);
  check('停止で字幕が消える', (await read()) === null);
  check('停止でマイクも止まる', await sw.evaluate(async () => !(await chrome.offscreen.hasDocument())));

  // もう一度開始 → タブを閉じたらマイクも止まるか
  await sw.evaluate(async (u) => {
    const [tab] = await chrome.tabs.query({ url: u + '*' });
    await start({ tabId: tab.id, mode: 'sound' });
  }, url);
  await page.waitForTimeout(3000);
  check('再開できる', (await read()) !== null);
  await page.close();
  await new Promise((r) => setTimeout(r, 1500));
  check('タブを閉じるとマイクも止まる', await sw.evaluate(async () => !(await chrome.offscreen.hasDocument())));

  const popup = await ctx.newPage();
  await popup.setViewportSize({ width: 332, height: 560 });
  await popup.goto(sw.url().replace('background.js', 'popup.html'));
  await popup.screenshot({ path: shots + '/3_popup.png' });
} finally {
  await ctx.close();
  server.close();
}
if (failures.length) {
  console.error('失敗: ' + failures.join(', '));
  process.exit(1);
}
