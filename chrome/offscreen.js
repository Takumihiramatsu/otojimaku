// 動画の音 → 効果音の判定 → セリフの認識 → 動画のタブへ。音も文字もメモリ上だけで処理し、保存しない。
import { HOP, loudness } from './lib/core.js';
import { Clock, Envelope, agree, lag, pickScenes, soundCaptions, speechCaptions } from './lib/captions.js';

const RATE = 16000;
const MAX_WAITING = 20;            // すぐ見る時：約10秒分
const HOLD = 120, GO = 30;         // 先に字幕化する時：約1分たまったら映像を待たせる
const CHECK = 5, REACH = 200;      // 時刻合わせに使う長さ（秒）と、調べるズレの範囲（0.01秒単位）
const QUIET = -45;                 // 静かとみなす音量（dB）

chrome.runtime.onConnect.addListener((port) => {
  if (port.name !== 'otojimaku') return;
  let open = true, stream;
  // 動画のタブが閉じたら、聞き取りも止める
  port.onDisconnect.addListener(() => {
    open = false;
    stream?.getTracks().forEach((t) => t.stop());
    window.close();
  });
  const link = {
    send: (m) => open && port.postMessage(m),
    keep: (s) => { if (open) stream = s; else s.getTracks().forEach((t) => t.stop()); return s; },
    listen: (f) => port.onMessage.addListener(f),
  };
  let started = false;
  port.onMessage.addListener((m) => {
    if (started || !m.mode) return;
    started = true;
    (m.mode === 'prepare' ? prepare : live)(link, m).catch((e) => link.send({ failed: true, state:
      e.name === 'NotAllowedError' && !m.streamId ? 'マイクが許可されていません' : '聞き取りを開始できませんでした: ' + e.message }));
  });
});

function workers(speech, sense, whole, onFail) {
  const sound = new Worker('sound-worker.js', { type: 'module' });
  const words = speech ? new Worker('speech-worker.js', { type: 'module' }) : null;
  const handlers = {};
  const ready = [sound, words].filter(Boolean).map((w) => new Promise((resolve) => {
    w.onerror = onFail;
    w.onmessage = ({ data }) => {
      if (data.error) onFail(data.error);
      else if (data.ready) resolve();
      else (w === sound ? handlers.sound : handlers.words)?.(data);
    };
  }));
  words?.postMessage({ init: true, whole });
  sound.postMessage({ init: true, amount: sense, fast: whole });
  return { sound, words, handlers, ready: Promise.all(ready) };
}

/** 音を7800サンプルずつ受け取る。rateは取り込みの速さ。 */
async function capture(rate, onChunk) {
  const audio = new AudioContext({ sampleRate: rate });
  await audio.audioWorklet.addModule('capture-worklet.js');
  const node = new AudioWorkletNode(audio, 'capture', { channelCount: 1, channelCountMode: 'explicit' }); // 左右を混ぜて1つにする
  node.connect(audio.destination); // 出力は無音
  node.port.onmessage = ({ data }) => onChunk(data);
  await audio.resume();
  let source;
  return (stream) => {
    source?.disconnect();
    source = audio.createMediaStreamSource(stream);
    source.connect(node);
  };
}

/** 映像を早送りで流して作品全体を字幕にし、整えてから渡す。 */
async function prepare({ send, keep, listen }, { streamId, sense, rate }) {
  send({ state: '準備しています（十数秒かかることがあります）' });
  const tab = keep(await openTab(streamId)); // 取り込んでいる間、早送りの音はスピーカーから出ない
  const fail = (e) => send({ failed: true, state: '認識できませんでした: ' + (e.message || e.error || e) });
  const { sound, words, handlers, ready } = workers(true, sense, true, fail);
  await ready;

  const anchors = [], scenes = [], frames = [], arrivals = [];
  let raw = 0, taken = 0, waiting = 0, holding = false, moving = false, ending = false, heard = false, blank = 0;

  const loud = new Envelope(RATE / 100);
  let checking = null; // 時刻合わせの間は、等速で流した音の音量の動きだけを記録する

  // 音の位置と時計の対応。届く時刻のばらつきは、直近でいちばん早く届いた時を基準にしてならす
  const posAt = (wall) => {
    if (!arrivals.length) return null;
    const base = Math.min(...arrivals.map((a) => a.wall - (a.raw / (RATE * rate)) * 1000));
    return ((wall - base) / 1000) * RATE * rate;
  };
  // 映像が止まっている間の無音は捨てる。その分だけ、後で位置をずらす
  const skips = [];
  let still = true;
  listen((m) => {
    if (m.media !== undefined) {
      moving = m.moving;
      const at = posAt(m.wall);
      if (checking) {
        if (m.moving && at !== null) checking.points.push({ raw: at, media: m.media });
        return;
      }
      if (m.moving && at !== null) anchors.push({ raw: at, media: m.media, fresh: still });
      still = !m.moving;
    }
    if (m.end && !ending) finish().catch(fail);
    if (m.checked) checking?.done();
  });

  handlers.sound = (d) => {
    if (d.sounds) frames.push({ pos: d.pos, sounds: d.sounds });
    words.postMessage({ chunk: d.chunk, score: d.score, behind: true }, [d.chunk.buffer]);
  };
  let flushed;
  const done = new Promise((r) => { flushed = r; });
  handlers.words = (d) => {
    scenes.push(...d.lines.filter((s) => s.parts.some((p) => p.chars.length)));
    if (d.flushed) return flushed();
    waiting--;
    if (holding && waiting <= GO) send({ hold: (holding = false) });
  };

  const attach = await capture(RATE * rate, (chunk) => {
    raw += HOP;
    arrivals.push({ raw, wall: performance.timeOrigin + performance.now() });
    if (arrivals.length > 60) arrivals.shift();
    if (checking) {
      checking.start ??= raw - HOP;
      checking.loud.add(chunk);
    }
    if (ending) return;
    const empty = chunk.every((v) => v === 0);
    if (!heard && moving) {
      heard = !empty;
      blank = empty ? blank + 1 : 0;
      if ((blank * HOP) / RATE > 90) { // 映像の時間で90秒間、完全な無音
        ending = true;
        send({ failed: true, state: 'この動画の音は、ブラウザから受け取れませんでした。「すぐ見る」で音の入力をマイクにすると使えます' });
      }
    }
    if (empty && !moving) {
      skips.push(raw);
      return;
    }
    const pos = taken;
    taken += HOP;
    loud.add(chunk);
    waiting++;
    const db = loudness(chunk);
    sound.postMessage({ chunk, db, pos, now: (pos / RATE) * 1000 }, [chunk.buffer]);
    // 待たせるのは、できるだけセリフの切れ目にする
    if (!holding && (waiting >= HOLD * 1.5 || (waiting >= HOLD && db < QUIET))) send({ hold: (holding = true) });
  });
  attach(tab);
  send({ go: true });

  async function finish() {
    ending = true;
    send({ finishing: true });
    while (waiting > 0) await new Promise((r) => setTimeout(r, 100));
    words.postMessage({ flush: true });
    await done;
    let k = 0;
    const points = [];
    for (const a of anchors) {
      while (k < skips.length && skips[k] <= a.raw) k++;
      if (k < skips.length && a.raw >= skips[k] - HOP) continue; // 捨てた無音の中
      points.push({ pos: a.raw - k * HOP, media: a.media, fresh: a.fresh });
    }
    const stops = points.filter((p) => p.fresh).slice(1).map((p) => p.pos / (RATE / 100));
    const shift = await measure(new Clock(points), stops);
    tab.getTracks().forEach((t) => t.stop());
    const clock = new Clock(points, shift ?? 0);
    const speech = speechCaptions(scenes, clock);
    send({ captions: { speech, sounds: soundCaptions(frames, clock, loud.values, speech) }, shift });
  }

  /**
   * 音の出力の遅れは機器によって違い、早送りの分だけ広がる。同じ場面を等速でも流し、
   * 早送りの時とのズレを比べて、足すべき秒数を求める。
   */
  async function measure(clock, stops) {
    const found = [];
    for (const i of pickScenes(loud.values, CHECK, 5, stops)) {
      const from = clock.at(i * (RATE / 100));
      checking = { points: [], loud: new Envelope((RATE * rate) / 100) };
      const played = new Promise((r) => { checking.done = r; });
      send({ check: { from: Math.max(0, from - 0.5), seconds: CHECK + 1.5 } });
      await Promise.race([played, new Promise((r) => setTimeout(r, 25000))]);
      const c = checking;
      checking = null;
      if (c.points.length < 20) continue;
      // 等速の時の、音の位置と映像の時刻の差（中央の値）
      const offs = c.points.slice(5).map((p) => p.media - (p.raw - c.start) / (RATE * rate)).sort((x, y) => x - y);
      const base = offs[offs.length >> 1];
      const first = Math.round((from - base) * 100), n = CHECK * 100;
      const slow = c.loud.values.slice(first, first + n), quick = loud.values.slice(i - REACH, i + n + REACH);
      if (first < 0 || slow.length < n || quick.length < n + 2 * REACH) continue;
      const s = lag(quick, slow, REACH);
      if (s !== null) found.push(s / 100);
    }
    const gap = agree(found);
    // 等速でも1倍分のズレが残るので、差（rate - 1倍分）からrate倍分を求める
    return gap === null ? null : (gap * rate) / (rate - 1);
  }
}

/** 聞き取りながら、その場で字幕を出す。 */
async function live({ send, keep }, { mode, streamId, sense, input }) {
  const speech = mode === 'speech';
  let stream = keep(await (streamId ? openTab(streamId) : openMic(input)));
  if (streamId) {
    // 取り込むとタブの音が止まるので、いつもの出力（スピーカーや補聴器）へそのまま流す
    const out = new AudioContext({ latencyHint: 'interactive' });
    out.createMediaStreamSource(stream).connect(out.destination);
  }
  send({ state: speech ? 'セリフの認識を準備しています（十数秒かかることがあります）' : '準備しています' });
  const fail = (e) => send({ state: '認識を開始できませんでした: ' + (e.message || e.error || e) });
  const { sound, words, handlers, ready } = workers(speech, sense, false, fail);
  let waiting = 0, running = false, silent = 0, lastSilent = 0;
  handlers.sound = (data) => {
    if (data.sounds) send({ sounds: data.sounds });
    if (!words) return;
    if (waiting >= MAX_WAITING) {
      send({ state: 'パソコンの処理が追いつかず、セリフが一部抜けています' });
      return;
    }
    waiting++;
    words.postMessage({ chunk: data.chunk, score: data.score, behind: waiting > 2 }, [data.chunk.buffer]);
  };
  handlers.words = (data) => {
    waiting--;
    for (const line of data.lines) send({ line });
  };
  ready.then(() => {
    running = true;
    send({ state: '' });
  });

  const connect = await capture(RATE, (chunk) => {
    const db = loudness(chunk);
    silent = db < -62 ? silent + 1 : 0;
    if (silent === 20 && !streamId) {
      const name = stream.getAudioTracks()[0]?.label || 'マイク';
      send({ state: `「${name}」に音が入っていません。スピーカーから音が出ているか確認してください` });
    }
    if (silent === 0 && lastSilent >= 20 && !streamId) send({ state: '' });
    lastSilent = silent;
    if (running) sound.postMessage({ chunk, db }, [chunk.buffer]);
  });
  const attach = () => {
    connect(stream);
    if (!streamId) stream.getAudioTracks()[0].addEventListener('ended', reconnect, { once: true });
  };
  // 機器の切り替えなどでマイクが切れたら、自動でつなぎ直す
  const reconnect = async () => {
    send({ state: 'マイクが切れたため、つなぎ直しています' });
    for (let i = 0; i < 20; i++) {
      const { state } = await navigator.permissions.query({ name: 'microphone' });
      if (state !== 'granted') {
        send({ state: 'マイクの許可が切れました。もう一度「おとじまく」を押し、「今回のみ」ではなく「サイトへのアクセス時に許可」を選んでください' });
        return;
      }
      try {
        stream = keep(await openMic(input));
        attach();
        send({ state: '' });
        return;
      } catch {
        await new Promise((r) => setTimeout(r, 1500));
      }
    }
    send({ state: 'マイクにつなげません。接続を確認して、もう一度開始してください' });
  };
  attach();
}

/** 動画のタブで鳴っている音を受け取る。 */
const openTab = (id) => navigator.mediaDevices.getUserMedia({
  audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: id } } });

/** 選んだマイクを開く。「自動」は、補聴器などのBluetooth機器ではなくパソコンの内蔵マイクを優先する。 */
async function openMic(id) {
  // 会議用の音声補正は、スピーカーの音（＝動画の音）を消してしまうので切る
  const audio = { echoCancellation: false, noiseSuppression: false, autoGainControl: false, channelCount: 1 };
  const inputs = (await navigator.mediaDevices.enumerateDevices()).filter((d) => d.kind === 'audioinput');
  const chosen = inputs.find((d) => d.deviceId === id)
    ?? inputs.find((d) => d.deviceId !== 'default' && /macbook|imac|内蔵|built-?in|internal/i.test(d.label));
  if (chosen) audio.deviceId = { exact: chosen.deviceId };
  return navigator.mediaDevices.getUserMedia({ audio });
}
