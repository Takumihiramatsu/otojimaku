// 動画のタブに字幕の表示部分を入れ、音を聞き取るページ（offscreen）を用意する。残すと決めた字幕の出し入れもここで行う。
const jobs = {
  start: (m) => start(m).then(() => ({ ok: true })),
  stop: (m) => edit((l) => { l.running = false; }).then(() => stop(m.tabId)).then(() => ({ ok: true })),
  keep: (m) => keep(m),
  kept: (m) => kept(m.tabId),
  forget: (m) => chrome.storage.local.remove(m.keys).then(() => ({ ok: true })),
  reserve: (m) => reserve(m),
  unreserve: (m) => edit((l) => { l.items.splice(m.index, 1); }).then(() => ({ ok: true })),
  line: (m) => runLine(m.tabId).then(() => ({ ok: true })),
  made: (m, tabId) => made(tabId).then(() => ({ ok: true })),
  check: () => check().then(() => ({ ok: true })),
  broken: () => edit((l) => { l.running = false; }).then(() => ({ ok: true })),
};
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (!jobs[msg.cmd]) return false;
  jobs[msg.cmd](msg, sender.tab?.id).then(reply, (e) => reply({ ok: false, error: e.message }));
  return true;
});

/** mode: prepare=先に字幕化 / kept=残した字幕で見る / speech=すぐ見る（セリフ＋効果音） / sound=効果音だけ */
async function start({ tabId, mode, line }) {
  if (!line) await edit((l) => { l.running = false; });
  const s = await chrome.storage.local.get({ size: 1, place: 0, sense: 1, input: 'tab', from: 'start', keep: 0, bandColor: 0, bandClear: 50 });
  // 先に表示部分を入れる。Chromeの設定画面などでは、ここで失敗する
  await chrome.scripting.executeScript({ target: { tabId }, files: ['band.js', 'content.js'] });
  await stop(tabId);
  if (mode === 'kept') {
    const key = keyOf((await chrome.tabs.get(tabId)).url);
    await chrome.tabs.sendMessage(tabId, { cmd: 'start', mode, entry: (await chrome.storage.local.get(key))[key], key, line, ...s });
    return;
  }
  await chrome.offscreen.createDocument({
    url: 'offscreen.html',
    reasons: ['USER_MEDIA'],
    justification: '動画の音を聞き取り、字幕にするため',
  });
  // 再生中のタブの音だけを、このパソコンの中で受け取る
  const streamId = mode === 'prepare' || s.input === 'tab' ? await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId }) : null;
  await chrome.tabs.sendMessage(tabId, { cmd: 'start', mode, streamId, line, ...s, keep: s.keep || line ? 1 : 0, once: !s.keep });
}

async function stop(tabId) {
  if (tabId) await chrome.tabs.sendMessage(tabId, { cmd: 'stop' }).catch(() => {}); // 画面の字幕も消す
  if (await chrome.offscreen.hasDocument()) await chrome.offscreen.closeDocument().catch(() => {}); // 続けて2回押された時は、もう閉じている
}

// ---- 予約。最大3件を、同じタブで順に開いて作る。できた字幕は、見終わるまで残す ----

const MOST = 3;

/** 予約の一覧を読み、変えた時だけ書く。items: {url, title, done} */
async function edit(change) {
  const { line } = await chrome.storage.local.get('line');
  const l = line ?? { items: [], running: false }, before = JSON.stringify(l);
  change?.(l);
  if (JSON.stringify(l) === before) return l;
  await (l.items.length ? chrome.storage.local.set({ line: l }) : chrome.storage.local.remove('line'));
  return l;
}

async function reserve({ url, title }) {
  let error = '';
  await edit((l) => {
    if (!l.running) l.items = l.items.filter((i) => !i.done);
    const here = keyOf(url);
    if (l.items.some((i) => keyOf(i.url) === here)) error = 'この作品は、もう予約に入っています。';
    else if (l.items.length >= MOST) error = '予約は3件までです。1つ外してから追加してください。';
    else if (l.items.some((i) => new URL(i.url).origin !== new URL(url).origin)) error = '続けて作れるのは、同じサイトの作品だけです。';
    else l.items.push({ url, title });
  });
  return { ok: !error, error };
}

/** 予約の、まだ作っていない最初の作品を作る。 */
async function runLine(tabId) {
  visiting++;
  const l = await edit((x) => { x.running = true; x.tabId = tabId; });
  const at = l.items.findIndex((i) => !i.done);
  const line = { number: at + 1, all: l.items.length };
  try {
    await visit(tabId, l.items[at].url, `予約の${line.number}件目の動画を待っています。始まらない時は、動画の再生ボタンを押してください`);
    await start({ tabId, mode: 'prepare', line });
  } catch (e) {
    await edit((x) => { x.running = false; });
    await chrome.tabs.sendMessage(tabId, { cmd: 'tell', text: `予約の${line.number}件目を始められませんでした。「おとじまく」を押し、「予約の順に作る」で続けられます（${e.message}）` }).catch(() => {});
    throw e;
  } finally {
    visiting--;
  }
}

/** 作っていたタブが閉じられたり、別のページに移ったりしていたら、止まっていると分かるようにする。 */
let visiting = 0;
async function check() {
  const l = await edit();
  if (!l.running || visiting) return;
  const r = await chrome.tabs.sendMessage(l.tabId, { cmd: 'status' }).catch(() => null);
  if (r?.doing !== 'prepare') await edit((x) => { x.running = false; });
}

/** 1件できた。残りがあれば次へ、なければ1件目に戻って、見られるようにする。 */
async function made(tabId) {
  const l = await edit((x) => { const i = x.items.find((y) => !y.done); if (i) i.done = true; });
  if (!l.running) return;
  if (l.items.some((i) => !i.done)) return runLine(tabId);
  const all = l.items.length;
  await edit((x) => { x.items = []; x.running = false; });
  await visit(tabId, l.items[0].url, '');
  await start({ tabId, mode: 'kept', line: { all } });
}

/** そのページを開き、動画の準備ができるまで待つ。 */
async function visit(tabId, url, text) {
  const inside = () => chrome.scripting.executeScript({ target: { tabId }, files: ['band.js', 'content.js'] });
  const here = (await chrome.tabs.get(tabId)).url;
  if (!here || keyOf(here) !== keyOf(url)) {
    await stop(tabId);
    await inside(); // ページの中から移ると、「利用者が操作したページ」という扱いが引き継がれ、再生を断られにくい
    await chrome.tabs.sendMessage(tabId, { cmd: 'go', url });
    for (let i = 0; i < 120; i++) {
      await wait(500);
      const t = await chrome.tabs.get(tabId);
      if (t.status === 'complete' && t.url && keyOf(t.url) === keyOf(url)) break;
    }
  }
  for (let i = 0; i < 600; i++) {
    await inside().catch(() => {});
    const r = await chrome.tabs.sendMessage(tabId, { cmd: 'ready', text: i > 5 ? text : '' }).catch(() => null);
    if (r?.ok) return;
    if (!(await edit()).running && text) throw new Error('停止しました');
    await wait(1000);
  }
  throw new Error('動画が始まりませんでした');
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

// ---- 残した字幕。字幕の文字と時刻だけを、このパソコンのChromeの中に置く。書き出す・送る機能は作らない ----

const PREFIX = 'kept:';

/** 作品を見分ける名前。U-NEXTは、住所の後ろに付く印が見るたびに変わることがあるので使わない。 */
function keyOf(url) {
  const u = new URL(url);
  u.searchParams.delete('t');
  return PREFIX + u.host + u.pathname + (u.host === 'video.unext.jp' ? '' : u.search);
}

async function keep({ url, entry }) {
  const key = keyOf(url), old = (await chrome.storage.local.get(key))[key];
  // 途中までの字幕で、前に残した長い字幕を消さない
  if (old && old.to - old.from > entry.to - entry.from + 60) return { ok: true, older: true };
  await chrome.storage.local.set({ [key]: { ...entry, made: Date.now() } });
  return { ok: true };
}

async function kept(tabId) {
  const { url } = await chrome.tabs.get(tabId);
  const all = Object.entries(await chrome.storage.local.get(null)).filter(([k]) => k.startsWith(PREFIX))
    .map(([key, { title, made, from, to, length, once }]) => ({ key, title, made, from, to, length, once })).sort((a, b) => b.made - a.made);
  const key = url?.startsWith('http') ? keyOf(url) : '';
  return { all, here: all.find((e) => e.key === key) ?? null };
}
