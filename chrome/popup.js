const $ = (id) => document.getElementById(id);
const LATER = '次に開始した時から変わります。';
const current = chrome.tabs.query({ active: true, currentWindow: true }).then(([t]) => t);

for (let i = 15; i >= -15; i--) {
  $('nudge').add(new Option(i ? `${Math.abs(i / 10).toFixed(1)}秒 ${i > 0 ? '遅く' : '早く'}` : '自動のまま', i / 10));
}
chrome.storage.local.get({ nudge: 0 }).then(({ nudge }) => {
  $('nudge').value = nudge;
  $('nudge').addEventListener('change', () => {
    chrome.storage.local.set({ nudge: +$('nudge').value });
    $('note').textContent = 'すぐに変わります。「先に字幕化して見る」で使います。';
  });
});

chrome.storage.local.get({ size: 1, place: 0, sense: 1, from: 'start' }).then((s) => {
  for (const k of Object.keys(s)) {
    $(k).value = s[k];
    $(k).addEventListener('change', () => {
      chrome.storage.local.set({ [k]: k === 'from' ? $(k).value : +$(k).value });
      $('note').textContent = LATER;
    });
  }
});

// マイクを使う場合は、許可の後に機器を選べる
Promise.all([navigator.mediaDevices.enumerateDevices(), chrome.storage.local.get({ input: 'tab' })]).then(([devices, { input }]) => {
  for (const d of devices) {
    if (d.kind === 'audioinput' && d.label && d.deviceId !== 'default') $('input').add(new Option('マイク：' + d.label, d.deviceId));
  }
  $('input').value = input;
  if (!$('input').value) $('input').value = 'auto';
  $('input').addEventListener('change', () => {
    chrome.storage.local.set({ input: $('input').value });
    $('note').textContent = LATER;
  });
});

// 字幕を準備している間は、途中で切り上げるボタンを出す
current.then((tab) => chrome.tabs.sendMessage(tab.id, { cmd: 'status' })).then((r) => {
  $('finish').hidden = !r?.preparing;
  $('prepare').hidden = !!r?.preparing;
}).catch(() => {});

async function start(mode) {
  if (mode !== 'prepare' && $('input').value !== 'tab') {
    const mic = await navigator.permissions.query({ name: 'microphone' });
    if (mic.state !== 'granted') {
      chrome.tabs.create({ url: 'mic.html' }); // 許可の確認は、専用のページでしか出せない
      return;
    }
  }
  $('note').textContent = '開始しています…';
  const r = await chrome.runtime.sendMessage({ cmd: 'start', tabId: (await current).id, mode });
  if (r.ok) window.close();
  else $('note').textContent = 'このページでは使えません。動画のページを開いてから押してください。';
}

for (const mode of ['prepare', 'speech', 'sound']) $(mode).addEventListener('click', () => start(mode));
$('finish').addEventListener('click', async () => {
  await chrome.tabs.sendMessage((await current).id, { cmd: 'finish' });
  window.close();
});
$('stop').addEventListener('click', async () => {
  await chrome.runtime.sendMessage({ cmd: 'stop', tabId: (await current).id });
  window.close();
});
