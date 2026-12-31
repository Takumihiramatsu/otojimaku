const $ = (id) => document.getElementById(id);
const LATER = '次に始めた時から変わります。', NOW = 'すぐに変わります。';
const current = chrome.tabs.query({ active: true, currentWindow: true }).then(([t]) => t);
$('ver').textContent = '版 ' + chrome.runtime.getManifest().version;

// 字幕のタイミング。0.1秒ずつ、見ながら合わせる
chrome.storage.local.get({ nudge: 0 }).then(({ nudge }) => {
  const show = () => document.querySelectorAll('.nudge').forEach((o) => {
    o.value = nudge ? `${Math.abs(nudge).toFixed(1)}秒 ${nudge > 0 ? '遅く' : '早く'}` : '自動のまま';
  });
  show();
  document.querySelectorAll('[data-step]').forEach((b) => b.addEventListener('click', () => {
    nudge = Math.max(-1.5, Math.min(1.5, Math.round(nudge * 10 + +b.dataset.step) / 10));
    chrome.storage.local.set({ nudge });
    show();
  }));
});

chrome.storage.local.get({ sense: 1, from: 'start', keep: 0 }).then((s) => {
  for (const k of Object.keys(s)) {
    $(k).value = s[k];
    $(k).addEventListener('change', () => {
      chrome.storage.local.set({ [k]: k === 'from' ? $(k).value : +$(k).value });
      $('note').textContent = k === 'keep' && $(k).value === '1'
        ? '次に作る字幕から、文字と時刻だけを残します。音声と映像は残しません。自分で見る時だけに使い、人には渡さないでください。' : LATER;
      tuned();
    });
  }
  tuned();
});
const tuned = () => { $('tune').querySelector('.val').textContent = $('keep').value === '1' ? '字幕を残す' : ''; };

// 字幕の見た目。見本と、再生中の字幕がすぐに変わる
document.head.append(Object.assign(document.createElement('style'), { textContent: otoBand.CSS }));
otoBand.COLORS.forEach(([name], i) => $('bandColor').add(new Option(name, i)));
chrome.storage.local.get({ size: 1, place: 0, ...otoBand.DEFAULT }).then((s) => {
  const keys = ['size', 'place', 'bandColor', 'bandClear'];
  for (const k of keys) $(k).value = s[k];
  const show = () => {
    const now = Object.fromEntries(keys.map((k) => [k, +$(k).value]));
    otoBand.paint($('look'), now);
    $('look').style.fontSize = [13, 15, 18, 21][now.size] + 'px';
    $('look').firstElementChild.style.alignSelf = ['flex-start', 'flex-end', 'center'][now.place];
    $('percent').value = now.bandClear + '%';
    $('looks').querySelector('.val').textContent = `${$('size').selectedOptions[0].text}・${$('bandColor').selectedOptions[0].text}${now.bandClear}%`;
    return now;
  };
  show();
  for (const k of keys) {
    $(k).addEventListener('input', () => {
      chrome.storage.local.set(show());
      $('note').textContent = NOW;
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
  $('shelf').querySelector('.val').textContent = `${all.length}作品`;
  $('shelf').querySelector('ul').replaceChildren(...all.map((e) => {
    const li = document.createElement('li'), b = document.createElement('button');
    b.textContent = '消す';
    b.className = 'sub';
    b.setAttribute('aria-label', `${e.title}の字幕を消す`);
    b.addEventListener('click', () => forget([e.key]));
    li.append(`${e.title}（${day(e.made)}${e.once ? '・見終わったら消えます' : ''}）`, b);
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

// 予約。見たい作品のページで追加し、まとめて作る
async function line() {
  const { line: l } = await chrome.storage.local.get('line');
  const items = l?.items ?? [];
  $('line').querySelector('.val').textContent = items.length ? `${items.length}件` : '';
  $('line').open ||= items.length > 0;
  $('line').querySelector('ul').replaceChildren(...items.map((e, index) => {
    const li = document.createElement('li'), b = document.createElement('button');
    b.textContent = '外す';
    b.className = 'sub';
    b.setAttribute('aria-label', `${e.title}を予約から外す`);
    b.addEventListener('click', async () => {
      await chrome.runtime.sendMessage({ cmd: 'unreserve', index });
      line();
    });
    const now = l.running && !e.done && items.findIndex((i) => !i.done) === index;
    li.append(`${index + 1}　${e.title}${e.done ? '（できました）' : now ? '（作成中）' : ''}`);
    if (!e.done && !now) li.append(b);
    return li;
  }));
  $('run').hidden = !items.some((i) => !i.done) || l.running;
}
chrome.runtime.sendMessage({ cmd: 'check' }).then(line);
chrome.storage.onChanged.addListener((c) => c.line && line());
$('reserve').addEventListener('click', async () => {
  const { url, title } = await current;
  const r = url?.startsWith('http') ? await chrome.runtime.sendMessage({ cmd: 'reserve', url, title }) : { error: '動画のページを開いてから押してください。' };
  $('note').textContent = r.ok ? '予約に追加しました。次の作品のページでも、同じように追加できます。' : r.error;
});
$('run').addEventListener('click', async () => {
  chrome.runtime.sendMessage({ cmd: 'line', tabId: (await current).id });
  window.close();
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

// 動いている間は、今していることと、止める・合わせるボタンを最初に出す
const DOING = { prepare: '字幕を準備しています', watch: '字幕を、映像に合わせて出しています', live: '聞きながら、字幕を出しています', error: '止まっています。画面の案内を見てください' };
current.then((tab) => chrome.tabs.sendMessage(tab.id, { cmd: 'status' })).then((r) => {
  if (!r?.doing) return;
  $('now').hidden = false;
  $('start').hidden = true;
  $('doing').textContent = DOING[r.doing];
  $('timing').hidden = r.doing !== 'watch';
  $('finish').hidden = r.doing !== 'prepare';
}).catch(() => {});

async function start(mode) {
  if (mode !== 'prepare' && mode !== 'kept' && $('input').value !== 'tab') {
    const mic = await navigator.permissions.query({ name: 'microphone' });
    if (mic.state !== 'granted') {
      chrome.tabs.create({ url: 'mic.html' }); // 許可の確認は、専用のページでしか出せない
      return;
    }
  }
  $('note').textContent = '始めています…';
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
