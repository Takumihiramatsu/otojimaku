// 動画のページに字幕を重ねる。効果音は上、セリフは下。
(() => {
  if (window.__otojimaku) return;
  window.__otojimaku = true;

  const SCALE = [0.9, 1, 1.15];
  const SIZE = [2.0, 2.5, 3.1, 3.9]; // 画面の幅に対する割合（%）
  const SPEAKERS = ['#ffe066', '#7dd3fc', '#ffa0b4', '#96e696', '#ffb464', '#cdb4ff', '#78e6d7', '#e6e6e6'];
  let host, port, timer, ui;

  chrome.runtime.onMessage.addListener((m) => {
    if (m.cmd === 'start') start(m);
  });

  function start(m) {
    stop();
    ui = build(m);
    let items = [], closed = 0, notice = '', stoppedAt = 0;
    const draw = () => {
      const now = performance.now();
      const video = playing();
      stoppedAt = video.stopped ? stoppedAt || now : 0;
      if (stoppedAt) ui.sounds.replaceChildren(); // 停止中は部屋の物音しか聞こえないので出さない
      const text = video.muted ? '動画が消音になっています。音を出すと字幕が出ます'
        : stoppedAt && notice.includes('音が入っていません') ? '' : notice;
      ui.state.textContent = text && 'おとじまく：' + text;
      ui.state.hidden = !text;
      items = items.filter((i) => i.until > now || (closed = Math.max(closed, i.line.id), false));
      ui.speech.replaceChildren(...items.map(({ line }) => speechRow(line)));
    };
    notice = '開始しています';
    draw();
    const mine = (port = chrome.runtime.connect({ name: 'otojimaku' }));
    mine.onDisconnect.addListener(() => mine === port && stop()); // 停止ボタンで聞き取り側が閉じた時
    port.onMessage.addListener(({ sounds, line, state: s }) => {
      if (s !== undefined) {
        notice = s;
        draw();
      }
      if (sounds && !stoppedAt) ui.sounds.replaceChildren(...sounds.map(soundRow));
      // 止める直前のセリフは、認識が終わるまで少し待って出す
      const late = stoppedAt && performance.now() - stoppedAt > 3000;
      if (line && !late && line.id > closed) {
        const old = items.find((i) => i.line.id === line.id);
        if (!line.text) {
          items = items.filter((i) => i !== old);
        } else {
          const until = performance.now() + (line.fin ? Math.min(8000, 1800 + 150 * line.text.length) : 5000);
          if (old) Object.assign(old, { line, until });
          else items.push({ line, until });
          while (items.length > 2) closed = Math.max(closed, items.shift().line.id);
        }
        draw();
      }
    });
    timer = setInterval(draw, 300);
    document.addEventListener('fullscreenchange', raise);
    port.postMessage({ speech: m.speech, sense: m.sense, mic: m.mic });
  }

  function stop() {
    clearInterval(timer);
    document.removeEventListener('fullscreenchange', raise);
    port?.disconnect();
    host?.remove();
    port = host = null;
  }

  /** ページ内の動画の状態。動画が見つからないページでは、常に再生中とみなす。 */
  function playing() {
    const videos = [...document.querySelectorAll('video')].filter((v) => v.readyState > 0 && v.offsetWidth > 200);
    const active = videos.filter((v) => !v.paused && !v.ended);
    return { stopped: videos.length > 0 && !active.length, muted: active.length > 0 && active.every((v) => v.muted || v.volume === 0) };
  }

  /** 全画面にした後も、動画より手前に出す。 */
  function raise() {
    if (!host) return;
    host.hidePopover();
    host.showPopover();
  }

  function build({ size, place }) {
    host = document.createElement('div');
    host.popover = 'manual';
    host.style.cssText = 'all:initial;position:fixed;inset:0;width:100vw;height:100vh;margin:0;padding:0;border:0;'
      + 'background:none;overflow:hidden;pointer-events:none;';
    const root = host.attachShadow({ mode: 'open' });
    const style = document.createElement('style');
    style.textContent = `
      .area { position: absolute; display: flex; flex-direction: column; gap: .3em; max-width: 90vw;
        font: 700 max(16px, ${SIZE[size]}vw)/1.35 "Hiragino Sans", "Noto Sans JP", "Noto Sans CJK JP", system-ui, sans-serif; color: #fff; }
      .top { top: 4vh; ${['left: 3vw; align-items: flex-start', 'right: 3vw; align-items: flex-end',
        'left: 0; right: 0; margin: auto; align-items: center'][place]}; }
      .bottom { bottom: 6vh; left: 0; right: 0; margin: auto; align-items: center; }
      .row { background: rgba(0,0,0,.76); border-radius: .3em; padding: .12em .5em .18em; overflow-wrap: anywhere; white-space: pre-line; }
      .name { font-size: .72em; margin-right: .6em; color: #ffc94a; } .music .name { color: #8cd2ff; }
      .trend { font-size: .6em; margin-left: .7em; color: #ccc; }
      .who { font-size: .62em; margin-right: .7em; }
      .state { font-size: .6em; } [hidden] { display: none; }`;
    const area = (c) => root.appendChild(Object.assign(document.createElement('div'), { className: 'area ' + c }));
    root.append(style);
    const top = area('top');
    const speech = area('bottom');
    const state = top.appendChild(Object.assign(document.createElement('div'), { className: 'row state' }));
    const sounds = top.appendChild(document.createElement('div'));
    sounds.style.cssText = 'display:flex;flex-direction:column;gap:.3em;align-items:inherit';
    document.documentElement.append(host);
    host.showPopover();
    return { sounds, speech, state };
  }

  const span = (text, cls) => Object.assign(document.createElement('span'), { textContent: text, className: cls });

  function soundRow(s) {
    const row = Object.assign(document.createElement('div'), { className: s.music ? 'row music' : 'row' });
    const word = span(s.word, 'word');
    word.style.fontSize = SCALE[s.level] + 'em';
    row.append(span(s.name, 'name'), word);
    if (s.trend) row.append(span(s.trend, 'trend'));
    return row;
  }

  function speechRow(l) {
    const row = Object.assign(document.createElement('div'), { className: 'row' });
    if (l.speaker >= 0) {
      row.style.color = SPEAKERS[l.speaker];
      row.append(span('話者' + String.fromCharCode(65 + l.speaker), 'who')); // 色だけに頼らない
    }
    row.append(span(l.text + (l.fin ? '' : '…'), 'text'));
    return row;
  }
})();
