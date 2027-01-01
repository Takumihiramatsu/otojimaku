// 動画のページに字幕を重ねる。効果音は上、セリフは下。
(() => {
  // 拡張機能を更新した後は、古い表示部分が残っていても入れ直す
  if (typeof window.__otojimaku === 'function' && window.__otojimaku()) return;
  window.__otojimaku = () => !!chrome.runtime?.id;

  const SCALE = [0.9, 1, 1.15];
  const SIZE = [2.0, 2.5, 3.1, 3.9]; // 画面の幅に対する割合（%）
  const PLACE = ['flex-start', 'flex-end', 'center'].map((side) => ({ side })); // 効果音の場所：左上・右上・中央上
  const WARN = 20000; // できなかった理由を出しておく時間（ミリ秒）
  const FAST = 3; // 先に字幕化する時の早送り。3倍までは、音声認識に必要な高さの音がすべて残る
  let host, port, timer, ui, job, nudge = 0;
  let doing = null; // 今していること：prepare・watch・live・error

  // 字幕を見ながら合わせられる設定
  chrome.storage.onChanged.addListener((c) => {
    if (c.nudge) nudge = c.nudge.newValue ?? 0;
    if (host && ['bandColor', 'bandClear', 'size', 'place'].some((k) => c[k])) chrome.storage.local.get({ size: 1, place: 0, ...otoBand.DEFAULT }).then((s) => host && dress(s));
  });

  chrome.runtime.onMessage.addListener((m, _from, reply) => {
    if (m.cmd === 'start') ({ prepare, kept }[m.mode] ?? live)(m);
    if (m.cmd === 'stop') stop();
    if (m.cmd === 'finish') job?.enough();
    if (m.cmd === 'go') location.assign(m.url);
    if (m.cmd === 'tell') tell(m.text, WARN);
    if (m.cmd === 'ready' && m.text) tell(m.text);
    if (m.cmd === 'ready') {
      const v = mainVideo();
      reply({ ok: !!v && Number.isFinite(v.duration) && v.readyState >= 2 });
    }
    if (m.cmd === 'status') reply({ doing: host ? doing : null });
  });

  /** 動画を待つ間などに、短い案内だけを出す。 */
  function tell(text, ms) {
    if (!host) {
      ui = build({ size: 1, place: 0 });
      doing = 'error';
    }
    notice(text, ms);
  }

  /** 映像を早送りで流して先に字幕を作り、できあがったら映像に合わせて出す。 */
  function prepare(m) {
    stop();
    ui = build(m);
    doing = 'error';
    const video = mainVideo();
    if (!video || !Number.isFinite(video.duration)) {
      port = connect(); // 聞き取り側を片付ける
      port.disconnect();
      if (m.line) chrome.runtime.sendMessage({ cmd: 'broken' });
      notice('長さの分かる動画が見つかりません。動画を再生してから押すか、「すぐ見る」を使ってください', WARN);
      return;
    }
    const page = location.href, length = video.duration;
    const before = { time: video.currentTime, rate: video.playbackRate || 1, pitch: video.preservesPitch, muted: video.muted, volume: video.volume };
    const from = m.from === 'here' && length - before.time > 10 ? before.time : 0;
    let going = false, touched = false, hold = false, ending = false, checking = false, began = 0, reached = from, moved = 0, note = '準備しています';
    ui.panel.hidden = false;
    notice('');

    const mine = (port = connect());
    const restore = () => {
      clearInterval(timer);
      video.pause();
      Object.assign(video, { playbackRate: before.rate, preservesPitch: before.pitch, muted: before.muted, volume: before.volume });
      const back = before.time > from + 5 && before.time < length * 0.95 ? before.time : from;
      video.currentTime = back;
      job = null;
    };
    const giveUp = (text) => {
      if (touched) restore();
      job = null;
      clearInterval(timer);
      if (mine === port) port = null;
      mine.disconnect();
      ui.panel.hidden = true;
      doing = 'error';
      if (m.line) chrome.runtime.sendMessage({ cmd: 'broken' });
      notice(text, WARN);
    };
    const finish = () => {
      if (!going || ending) return;
      ending = true;
      reached = video.currentTime;
      video.pause();
      mine.postMessage({ end: true });
    };
    // 「ここまでで見る」。残りの予約は作らず、見始める
    const enough = () => {
      if (m.line) chrome.runtime.sendMessage({ cmd: 'broken' });
      m.line = null;
      finish();
    };
    job = { finish, enough, cancel: () => touched && restore() };
    doing = 'prepare';

    let last = -1;
    const report = () => {
      const now = video.currentTime;
      // 読み込み待ちの間、速さを0にするサイトもある。実際に進んでいる時だけ、時計合わせに使う
      const moving = !video.paused && !video.seeking && video.readyState >= 3 && video.playbackRate > 0 && now !== last;
      mine.postMessage({ media: video.currentTime, wall: performance.timeOrigin + performance.now(), moving });
      last = now;
    };
    // 時刻合わせ：同じ場面を等速で流す
    const check = async (at) => {
      checking = true;
      Object.assign(video, { playbackRate: 1, currentTime: at.from });
      const until = performance.now() + 20000;
      await video.play().catch(() => {});
      while (job && video.currentTime < at.from + at.seconds && performance.now() < until) await new Promise((ok) => setTimeout(ok, 50));
      if (!job) return;
      video.pause();
      checking = false;
      mine.postMessage({ checked: true });
    };

    const tick = () => {
      if (location.href !== page || !video.isConnected) return giveUp('別のページに移ったため、準備を中止しました');
      if (going && !ending) {
        report();
        if (video.playbackRate !== FAST) video.playbackRate = FAST;
        if (video.preservesPitch) video.preservesPitch = false;
        if (video.muted) video.muted = false;
        if (video.volume !== 1) video.volume = 1;
        if (video.currentTime > reached || hold || !moved) moved = performance.now();
        reached = Math.max(reached, video.currentTime);
        // 最後まで流すと次の作品へ進むサイトがあるので、少し手前で止める
        if (video.ended || video.currentTime >= length - 0.8) finish();
      }
      if (checking) {
        report();
        if (video.playbackRate !== 1) video.playbackRate = 1;
      }
      const part = (reached - from) / (length - from);
      const spent = (performance.now() - began) / 1000;
      const left = part > 0.01 && spent > 8 ? Math.ceil((spent / part - spent) / 60) : Math.ceil((length - from) / FAST / 60);
      ui.bar.style.width = `${Math.min(100, part * 100)}%`;
      ui.title.textContent = checking ? '映像と字幕の時刻を合わせています' : ending ? '字幕を整えています' : `字幕を準備しています${m.line?.all > 1 ? `（${m.line.number}/${m.line.all}件目）` : ''}　${Math.floor(part * 100)}%`;
      ui.detail.textContent = going && !ending
        ? video.paused && !hold ? '映像が止まっています。再生ボタンを押すと続けます'
          : performance.now() - moved > 30000 ? '映像の読み込みを待っています。続く時は、通信の状態を確かめてください'
          : `あと約${left}分　※画面を閉じずにお待ちください。早送りの映像は隠し、音も出しません`
        : note;
    };
    timer = setInterval(tick, 100);
    tick();

    mine.onDisconnect.addListener(() => mine === port && stop());
    mine.onMessage.addListener(async (r) => {
      if (r.failed) return giveUp(r.state);
      if (r.state) note = r.state;
      if (r.go) {
        const mineJob = job;
        touched = true;
        video.pause();
        Object.assign(video, { preservesPitch: false, playbackRate: FAST, muted: false, volume: 1 });
        if (Math.abs(video.currentTime - from) > 0.05) {
          video.currentTime = from;
          await new Promise((ok) => video.addEventListener('seeked', ok, { once: true }));
          if (job !== mineJob) return; // 待つ間に停止された
        }
        going = true;
        began = performance.now();
        video.play().catch(() => {}); // 自動再生が断られたら、画面の案内で再生を頼む
      }
      if (r.hold !== undefined && !ending) {
        hold = r.hold;
        if (hold) video.pause(); else video.play().catch(() => {});
      }
      if (r.finishing) note = 'まもなく終わります（1分ほど）';
      if (r.check) check(r.check);
      if (r.captions) {
        restore();
        port = null;
        mine.disconnect(); // 音と認識の部分はここで片付ける
        ui.panel.hidden = true;
        const range = { from, to: reached, length, shift: r.shift };
        let more = r.shift == null ? '（時刻の補正なし）' : `（時刻の補正 ${r.shift.toFixed(2)}秒）`;
        // 「残す」を選んでいなければ、字幕はこのページのメモリにだけある
        if (m.keep && r.captions.speech.length + r.captions.sounds.length) {
          const mineUi = ui;
          const k = await chrome.runtime.sendMessage({ cmd: 'keep', url: page, entry: { title: document.title, ...range, ...r.captions, ...(m.once && { once: true }) } })
            .catch((e) => ({ ok: false, error: e.message }));
          if (ui !== mineUi || !host) return; // 待つ間に停止された
          if (m.line) { // 次の作品へ。まだ残っていれば、このタブで開く
            ui.panel.hidden = false;
            ui.title.textContent = `${m.line.number}件目の字幕ができました`;
            ui.detail.textContent = '次へ進みます。画面を閉じずにお待ちください';
            chrome.runtime.sendMessage({ cmd: 'made' });
            return;
          }
          more += !k.ok ? `。字幕は残せませんでした: ${k.error}` : k.older ? '。前に残した長い字幕は、そのままです' : '。字幕をこのパソコンに残しました';
        }
        if (m.line) chrome.runtime.sendMessage({ cmd: 'made' }); // 字幕にできる音がなかった時も、次へ進む
        else watch(video, r.captions, { ...range, page, hello: '字幕の準備ができました', more });
      }
    });
    mine.postMessage({ mode: 'prepare', streamId: m.streamId, sense: m.sense, rate: FAST });
  }

  /** 前に残した字幕で、準備をせずに見る。 */
  function kept(m) {
    stop();
    ui = build(m);
    doing = 'error';
    const video = mainVideo(), e = m.entry;
    if (!e) return notice('この作品の字幕は、残っていません', WARN);
    if (!video || !Number.isFinite(video.duration)) return notice('動画が見つかりません。動画を再生してから、もう一度押してください', WARN);
    if (Math.abs(video.duration - e.length) >= 1) return notice('残した時と動画の長さが違うため、使えません。もう一度「先に字幕化して見る」を使ってください', WARN);
    watch(video, e, { ...e, page: location.href, hello: m.line ? `${m.line.all}件の字幕ができました。ほかの作品は、そのページで「残した字幕で見る」を押します` : '残しておいた字幕を読み込みました', more: '', key: e.once && m.key });
  }

  /** 準備した字幕を、映像の時刻に合わせて出す。 */
  function watch(video, { speech, sounds }, { from, to, page, length, hello: head, more, key: once }) {
    chrome.storage.local.get({ nudge: 0 }).then((s) => { nudge = s.nudge; });
    doing = 'watch';
    const part = to < length - 2 ? `（${clock(from)}〜${clock(to)}）` : '';
    let hello = `${head}${part}。再生すると、映像に合わせて出ます${more}`;
    if (!speech.length && !sounds.length) hello = '字幕にできる音が見つかりませんでした';
    let shown = '', outside = 0;
    const draw = () => {
      if (!video.isConnected) video = mainVideo() ?? video;
      const same = location.href === page && Math.abs(video.duration - length) < 1; // 別の作品には出さない
      const t = video.currentTime - nudge; // 手で合わせた分
      if (!video.paused) hello = '';
      if (once && same && !video.paused && t > from + (to - from) * 0.95) { // 予約で作った字幕は、見終わったら消す。今の画面には残る
        chrome.runtime.sendMessage({ cmd: 'forget', keys: [once] });
        once = '';
      }
      const on = (list) => (same ? list.filter((c) => c.start <= t && t < c.end) : []);
      const lines = on(speech).slice(-2), tops = forScreen(on(sounds).map((c) => c.sound), lines.length);
      // 字幕を作っていない所に入ったことは、初めの6秒だけ知らせる
      if (!same || (t <= to + 1 && t >= from - 1)) outside = 0;
      else if (!video.paused) outside ||= performance.now();
      const text = !same ? '' : hello || (!video.paused && outside && performance.now() - outside < 6000 ? 'ここは字幕の準備ができていません' : '');
      const key = text + '|' + lines.map((c) => c.start + c.text).join('|') + '|' + tops.map((s) => s.from + s.name + s.word).join('|');
      if (key === shown) return;
      shown = key;
      notice(text);
      ui.speech.replaceChildren(...lines.map((c) => speechRow({ ...c, fin: true })));
      ui.sounds.replaceChildren(...tops.map(soundRow));
    };
    timer = setInterval(draw, 40);
    draw();
  }

  /** セリフを読む邪魔をしないように、話している間は大事な音を1つだけにする。 */
  const forScreen = (list, talking) => {
    const s = [...list].sort((a, b) => b.priority - a.priority);
    return talking ? s.filter((x) => x.priority >= 5).slice(0, 1) : s.slice(0, 2);
  };

  const clock = (s) => `${Math.floor(s / 60)}分${String(Math.floor(s % 60)).padStart(2, '0')}秒`;

  let hush;
  /** @param ms 出しておく時間。なければ、次のお知らせまで */
  function notice(text, ms) {
    clearTimeout(hush);
    const mine = ui;
    if (ms) hush = setTimeout(() => ui === mine && notice(''), ms);
    ui.state.textContent = text && 'おとじまく：' + text;
    ui.state.hidden = !text;
  }

  const connect = () => {
    document.addEventListener('fullscreenchange', raise);
    return chrome.runtime.connect({ name: 'otojimaku' });
  };

  /** 聞き取りながら、その場で字幕を出す。 */
  function live(m) {
    stop();
    ui = build(m);
    doing = 'live';
    let items = [], closed = 0, state = '', stoppedAt = 0;
    const draw = () => {
      const now = performance.now();
      const video = playing();
      stoppedAt = video.stopped ? stoppedAt || now : 0;
      if (stoppedAt) ui.sounds.replaceChildren(); // 停止中は部屋の物音しか聞こえないので出さない
      const text = video.muted ? '動画が消音になっています。音を出すと字幕が出ます'
        : stoppedAt && state.includes('音が入っていません') ? '' : state;
      notice(text);
      items = items.filter((i) => i.until > now || (closed = Math.max(closed, i.line.id), false));
      ui.speech.replaceChildren(...items.map(({ line }) => speechRow(line)));
    };
    state = '開始しています';
    draw();
    const mine = (port = connect());
    mine.onDisconnect.addListener(() => mine === port && stop()); // 停止ボタンで聞き取り側が閉じた時
    port.onMessage.addListener(({ sounds, line, state: s }) => {
      if (s !== undefined) {
        state = s;
        draw();
      }
      if (sounds && !stoppedAt) ui.sounds.replaceChildren(...forScreen(sounds, items.length).map(soundRow));
      // 止める直前のセリフは、認識が終わるまで少し待って出す
      const late = stoppedAt && performance.now() - stoppedAt > 3000;
      if (line && !late && line.id > closed) {
        const old = items.find((i) => i.line.id === line.id);
        if (!line.text) {
          items = items.filter((i) => i !== old);
        } else {
          const until = performance.now() + (line.fin ? Math.min(8000, 1800 + 150 * line.text.length) : 5000);
          const born = performance.now(); // 確定した時から数える
          if (old) Object.assign(old, { line, until, born: line.fin ? born : old.born });
          else items.push({ line, until, born });
          // ふだんは2つまで。掛け合いが一度に届いた時は、読む前に消えないように4つまで出す
          while (items.length > 4 || (items.length > 2 && performance.now() - items[0].born > 1500)) closed = Math.max(closed, items.shift().line.id);
        }
        draw();
      }
    });
    timer = setInterval(draw, 300);
    port.postMessage({ mode: m.mode, streamId: m.streamId, sense: m.sense, input: m.input });
  }

  function stop() {
    clearInterval(timer);
    job?.cancel();
    job = null;
    document.removeEventListener('fullscreenchange', raise);
    port?.disconnect();
    host?.remove();
    port = host = null;
  }

  /** いちばん大きく映っている動画。 */
  function mainVideo() {
    return [...document.querySelectorAll('video')].filter((v) => v.readyState > 0 && v.offsetWidth > 200)
      .sort((a, b) => b.offsetWidth * b.offsetHeight - a.offsetWidth * a.offsetHeight)[0];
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

  /** 文字の大きさ・効果音の場所・帯。見ている間にも変えられる */
  function dress({ size, place, ...band }) {
    host.style.setProperty('--size', SIZE[size] + 'vw');
    for (const [k, v] of Object.entries(PLACE[place])) host.style.setProperty('--' + k, v);
    otoBand.paint(host, { ...otoBand.DEFAULT, ...band });
  }

  function build(look) {
    host = document.createElement('div');
    host.popover = 'manual';
    host.style.cssText = 'all:initial;position:fixed;inset:0;width:100vw;height:100vh;margin:0;padding:0;border:0;'
      + 'background:none;overflow:hidden;pointer-events:none;';
    dress(look);
    const root = host.attachShadow({ mode: 'open' });
    const style = document.createElement('style');
    style.textContent = `
      .area { position: absolute; display: flex; flex-direction: column; gap: .3em; max-width: 90vw;
        font: 700 max(16px, var(--size))/1.35 "Hiragino Sans", "Noto Sans JP", "Noto Sans CJK JP", system-ui, sans-serif; color: #fff; }
      .top { top: 4vh; left: 3vw; right: 3vw; max-width: none; align-items: var(--side); }
      .bottom { bottom: 6vh; left: 0; right: 0; margin: auto; align-items: center; }
      ${otoBand.CSS}
      .state { font-size: .6em; } [hidden] { display: none !important; }
      .panel { position: absolute; inset: 0; background: #0b0f16; color: #fff; display: flex; flex-direction: column; gap: 1em;
        align-items: center; justify-content: center; text-align: center; padding: 0 6vw;
        font: 700 max(18px, 2.4vw)/1.5 "Hiragino Sans", "Noto Sans JP", "Noto Sans CJK JP", system-ui, sans-serif; }
      .detail { font-size: .6em; font-weight: 400; color: #d5dbe6; }
      .track { width: min(60vw, 900px); height: 10px; border-radius: 5px; background: #2a3242; overflow: hidden; }
      .bar { height: 100%; width: 0; background: #ffc94a; }`;
    const area = (c) => root.appendChild(Object.assign(document.createElement('div'), { className: 'area ' + c }));
    root.append(style);
    const div = (parent, className) => parent.appendChild(Object.assign(document.createElement('div'), { className }));
    const panel = div(root, 'panel');
    panel.hidden = true;
    panel.setAttribute('role', 'status');
    const title = div(panel, 'title');
    const bar = div(div(panel, 'track'), 'bar');
    const detail = div(panel, 'detail');
    const top = area('top');
    const speech = area('bottom');
    const state = top.appendChild(Object.assign(document.createElement('div'), { className: 'row state' }));
    const sounds = top.appendChild(document.createElement('div'));
    sounds.style.cssText = 'display:flex;flex-direction:column;gap:.3em;align-items:inherit';
    document.documentElement.append(host);
    host.showPopover();
    return { sounds, speech, state, panel, title, bar, detail };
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
      row.style.color = `var(--who${l.speaker})`;
      row.append(span('話者' + String.fromCharCode(65 + l.speaker), 'who')); // 色だけに頼らない
    }
    row.append(span(l.text + (l.fin ? '' : '…'), 'text'));
    return row;
  }
})();
