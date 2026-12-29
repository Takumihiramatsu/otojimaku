// 動画のタブに字幕の表示部分を入れ、音を聞き取るページ（offscreen）を用意する。
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.cmd === 'start') start(msg).then(() => reply({ ok: true }), (e) => reply({ ok: false, error: e.message }));
  else if (msg.cmd === 'stop') stop(msg.tabId).then(() => reply({ ok: true }));
  else return false;
  return true;
});

/** mode: prepare=先に字幕化 / speech=すぐ見る（セリフ＋効果音） / sound=効果音だけ */
async function start({ tabId, mode }) {
  const s = await chrome.storage.local.get({ size: 1, place: 0, sense: 1, input: 'tab', from: 'start' });
  // 先に表示部分を入れる。Chromeの設定画面などでは、ここで失敗する
  await chrome.scripting.executeScript({ target: { tabId }, files: ['content.js'] });
  await stop(tabId);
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
  if (tabId) await chrome.tabs.sendMessage(tabId, { cmd: 'stop' }).catch(() => {}); // 準備済みの字幕も消す
  if (await chrome.offscreen.hasDocument()) await chrome.offscreen.closeDocument().catch(() => {}); // 続けて2回押された時は、もう閉じている
}
