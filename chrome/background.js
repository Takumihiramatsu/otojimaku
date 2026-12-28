// 動画のタブに字幕の表示部分を入れ、音を聞き取るページ（offscreen）を用意する。
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.cmd === 'start') start(msg).then(() => reply({ ok: true }), (e) => reply({ ok: false, error: e.message }));
  else if (msg.cmd === 'stop') stop().then(() => reply({ ok: true }));
  else return false;
  return true;
});

async function start({ tabId, speech }) {
  const { size = 1, place = 0, sense = 1 } = await chrome.storage.local.get(['size', 'place', 'sense']);
  // 先に表示部分を入れる。Chromeの設定画面などでは、ここで失敗する
  await chrome.scripting.executeScript({ target: { tabId }, files: ['content.js'] });
  await stop();
  await chrome.offscreen.createDocument({
    url: 'offscreen.html',
    reasons: ['USER_MEDIA'],
    justification: 'マイクで動画の音を聞き取り、字幕にするため',
  });
  await chrome.tabs.sendMessage(tabId, { cmd: 'start', speech, size, place, sense });
}

async function stop() {
  if (await chrome.offscreen.hasDocument()) await chrome.offscreen.closeDocument();
}
