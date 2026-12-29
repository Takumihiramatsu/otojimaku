// 動画のタブに字幕の表示部分を入れ、音を聞き取るページ（offscreen）を用意する。残すと決めた字幕の出し入れもここで行う。
const jobs = {
  start: (m) => start(m).then(() => ({ ok: true })),
  stop: (m) => stop(m.tabId).then(() => ({ ok: true })),
  keep: (m) => keep(m),
  kept: (m) => kept(m.tabId),
  forget: (m) => chrome.storage.local.remove(m.keys).then(() => ({ ok: true })),
};
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (!jobs[msg.cmd]) return false;
  jobs[msg.cmd](msg).then(reply, (e) => reply({ ok: false, error: e.message }));
  return true;
});

/** mode: prepare=先に字幕化 / kept=残した字幕で見る / speech=すぐ見る（セリフ＋効果音） / sound=効果音だけ */
async function start({ tabId, mode }) {
  const s = await chrome.storage.local.get({ size: 1, place: 0, sense: 1, input: 'tab', from: 'start', keep: 0, bandColor: 0, bandClear: 50 });
  // 先に表示部分を入れる。Chromeの設定画面などでは、ここで失敗する
  await chrome.scripting.executeScript({ target: { tabId }, files: ['band.js', 'content.js'] });
  await stop(tabId);
  if (mode === 'kept') {
    const key = keyOf((await chrome.tabs.get(tabId)).url);
    await chrome.tabs.sendMessage(tabId, { cmd: 'start', mode, entry: (await chrome.storage.local.get(key))[key], ...s });
    return;
  }
  await chrome.offscreen.createDocument({
    url: 'offscreen.html',
    reasons: ['USER_MEDIA'],
    justification: '動画の音を聞き取り、字幕にするため',
  });
  // 再生中のタブの音だけを、このパソコンの中で受け取る
  const streamId = mode === 'prepare' || s.input === 'tab' ? await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId }) : null;
  await chrome.tabs.sendMessage(tabId, { cmd: 'start', mode, streamId, ...s });
}

async function stop(tabId) {
  if (tabId) await chrome.tabs.sendMessage(tabId, { cmd: 'stop' }).catch(() => {}); // 画面の字幕も消す
  if (await chrome.offscreen.hasDocument()) await chrome.offscreen.closeDocument().catch(() => {}); // 続けて2回押された時は、もう閉じている
}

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
    .map(([key, { title, made, from, to, length }]) => ({ key, title, made, from, to, length })).sort((a, b) => b.made - a.made);
  const key = url?.startsWith('http') ? keyOf(url) : '';
  return { all, here: all.find((e) => e.key === key) ?? null };
}
