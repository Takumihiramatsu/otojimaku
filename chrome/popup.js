const $ = (id) => document.getElementById(id);
const KEYS = ['size', 'place', 'sense'];

chrome.storage.local.get({ size: 1, place: 0, sense: 1 }).then((s) => {
  for (const k of KEYS) {
    $(k).value = s[k];
    $(k).addEventListener('change', () => {
      chrome.storage.local.set({ [k]: +$(k).value });
      $('note').textContent = '次に開始した時から変わります。';
    });
  }
});

// 許可の後は、使うマイクを選べる
Promise.all([navigator.mediaDevices.enumerateDevices(), chrome.storage.local.get({ mic: 'auto' })]).then(([devices, { mic }]) => {
  for (const d of devices) {
    if (d.kind === 'audioinput' && d.label && d.deviceId !== 'default') $('mic').add(new Option(d.label, d.deviceId));
  }
  $('mic').value = mic;
  if (!$('mic').value) $('mic').value = 'auto';
  $('mic').addEventListener('change', () => {
    chrome.storage.local.set({ mic: $('mic').value });
    $('note').textContent = '次に開始した時から変わります。';
  });
});

async function start(speech) {
  const mic = await navigator.permissions.query({ name: 'microphone' });
  if (mic.state !== 'granted') {
    chrome.tabs.create({ url: 'mic.html' }); // 許可の確認は、専用のページでしか出せない
    return;
  }
  $('note').textContent = '開始しています…';
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  const r = await chrome.runtime.sendMessage({ cmd: 'start', tabId: tab.id, speech });
  if (r.ok) window.close();
  else $('note').textContent = 'このページでは使えません。動画のページを開いてから押してください。';
}

$('speech').addEventListener('click', () => start(true));
$('sound').addEventListener('click', () => start(false));
$('stop').addEventListener('click', async () => {
  await chrome.runtime.sendMessage({ cmd: 'stop' });
  window.close();
});
