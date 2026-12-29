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

chrome.storage.local.get({ size: 1, place: 0, sense: 1, from: 'start', keep: 0 }).then((s) => {
  for (const k of Object.keys(s)) {
    $(k).value = s[k];
    $(k).addEventListener('change', () => {
      chrome.storage.local.set({ [k]: k === 'from' ? $(k).value : +$(k).value });
      $('note').textContent = k === 'keep' && $(k).value === '1'
        ? '次に作る字幕から、文字と時刻だけを残します。音声と映像は残しません。自分で見る時だけに使い、人には渡さないでください。' : LATER;
    });
  }
});

// 帯の色と透過。見本と、再生中の字幕がすぐに変わる
document.head.append(Object.assign(document.createElement('style'), { textContent: otoBand.CSS }));
otoBand.COLORS.forEach(([name], i) => $('bandColor').add(new Option(name, i)));
chrome.storage.local.get(otoBand.DEFAULT).then((s) => {
  $('bandColor').value = s.bandColor;
  $('bandClear').value = s.bandClear;
  const show = () => {
    const now = { bandColor: +$('bandColor').value, bandClear: +$('bandClear').value };
    otoBand.paint($('look'), now);
    $('percent').value = now.bandClear + '%';
    return now;
  };
  show();
  for (const k of ['bandColor', 'bandClear']) {
    $(k).addEventListener('input', () => {
      chrome.storage.local.set(show());
      $('note').textContent = 'すぐに変わります。0%は透けない、100%は帯なしです。';
    });
  }
});

// 残した字幕があれば、待たずに見るボタンと、消すための一覧を出す
const day = (t) => new Date(t).toLocaleDateString('ja-JP', { month: 'long', day: 'numeric' });
async function shelf() {
  const r = await chrome.runtime.sendMessage({ cmd: 'kept', tabId: (await current).id });
  if (!r?.all) return;
  const { here, all } = r;
  $('kept').hidden = !here;
  $('prepare').classList.toggle('more', !!here);
  if (here) {
    const part = here.to < here.length - 2 || here.from > 1 ? `${Math.floor(here.from / 60)}〜${Math.floor(here.to / 60)}分だけ。` : '';
    $('prepare').querySelector('small').textContent = '初めから作り直す。2時間の作品で約40分待つ';
    $('kept').querySelector('small').textContent = `待ち時間なし。${part}${day(here.made)}に作成`;
  }
  $('shelf').hidden = !all.length;
  $('shelf').querySelector('summary').textContent = `残した字幕（${all.length}作品）`;
  $('shelf').querySelector('ul').replaceChildren(...all.map((e) => {
    const li = document.createElement('li'), b = document.createElement('button');
    b.textContent = '消す';
    b.className = 'sub';
    b.setAttribute('aria-label', `${e.title}の字幕を消す`);
    b.addEventListener('click', () => forget([e.key]));
    li.append(`${e.title}（${day(e.made)}）`, b);
    return li;
  }));
  $('forget').onclick = () => forget(all.map((e) => e.key));
}
async function forget(keys) {
  await chrome.runtime.sendMessage({ cmd: 'forget', keys });
  $('note').textContent = '残した字幕を消しました。';
  shelf();
}
shelf();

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
  if (r?.preparing) $('kept').disabled = true;
}).catch(() => {});

async function start(mode) {
  if (mode !== 'prepare' && mode !== 'kept' && $('input').value !== 'tab') {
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

for (const mode of ['prepare', 'kept', 'speech', 'sound']) $(mode).addEventListener('click', () => start(mode));
$('finish').addEventListener('click', async () => {
  await chrome.tabs.sendMessage((await current).id, { cmd: 'finish' });
  window.close();
});
$('stop').addEventListener('click', async () => {
  await chrome.runtime.sendMessage({ cmd: 'stop', tabId: (await current).id });
  window.close();
});
