// マイク → 効果音の判定 → セリフの認識 → 動画のタブへ。音はメモリ上だけで処理して捨てる。
import { loudness } from './lib/core.js';

const SENSES = [0.7, 1, 1.5];
const MAX_WAITING = 20; // 約10秒分

chrome.runtime.onConnect.addListener((port) => {
  if (port.name === 'otojimaku') port.onMessage.addListener((m) => run(port, m));
});

async function run(port, { speech, sense, mic }) {
  // 動画のタブが閉じたら、マイクも止める
  let open = true;
  let stream;
  port.onDisconnect.addListener(() => {
    open = false;
    stream?.getTracks().forEach((t) => t.stop());
    window.close();
  });
  const send = (m) => open && port.postMessage(m);
  try {
    stream = await openMic(mic);
    send({ state: speech ? 'セリフの認識を準備しています（十数秒かかることがあります）' : '準備しています' });

    const sound = new Worker('sound-worker.js', { type: 'module' });
    const words = speech ? new Worker('speech-worker.js', { type: 'module' }) : null;
    let waiting = 0, wordsReady = false, soundReady = false, silent = 0;

    const ready = () => {
      if (soundReady && (!words || wordsReady)) send({ state: '' });
    };
    const fail = (e) => send({ state: '認識を開始できませんでした: ' + (e.message || e.error || e) });
    sound.onerror = fail;
    sound.onmessage = ({ data }) => {
      if (data.error) return fail(data.error);
      if (data.ready) {
        soundReady = true;
        return ready();
      }
      send({ sounds: data.sounds });
      if (words && wordsReady) {
        if (waiting >= MAX_WAITING) {
          send({ state: 'パソコンの処理が追いつかず、セリフが一部抜けています' });
          return;
        }
        waiting++;
        words.postMessage({ chunk: data.chunk, score: data.score, behind: waiting > 2 }, [data.chunk.buffer]);
      }
    };
    if (words) {
      words.onerror = fail;
      words.onmessage = ({ data }) => {
        if (data.error) return fail(data.error);
        if (data.ready) {
          wordsReady = true;
          return ready();
        }
        waiting--;
        for (const line of data.lines) send({ line });
      };
      words.postMessage({ init: true, threads: threads() });
    }
    sound.postMessage({ init: true, sensitivity: SENSES[sense] });

    const audio = new AudioContext({ sampleRate: 16000 });
    await audio.audioWorklet.addModule('capture-worklet.js');
    const node = new AudioWorkletNode(audio, 'capture');
    node.connect(audio.destination); // 出力は無音
    let source;
    const attach = () => {
      source?.disconnect();
      source = audio.createMediaStreamSource(stream);
      source.connect(node);
      stream.getAudioTracks()[0].addEventListener('ended', reconnect, { once: true });
    };
    // 機器の切り替えなどでマイクが切れたら、自動でつなぎ直す
    const reconnect = async () => {
      send({ state: 'マイクが切れたため、つなぎ直しています' });
      for (let i = 0; open && i < 20; i++) {
        const { state } = await navigator.permissions.query({ name: 'microphone' });
        if (state !== 'granted') {
          send({ state: 'マイクの許可が切れました。もう一度「おとじまく」を押し、「今回のみ」ではなく「サイトへのアクセス時に許可」を選んでください' });
          return;
        }
        try {
          stream = await openMic(mic);
          if (!open) stream.getTracks().forEach((t) => t.stop());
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
    await audio.resume();
    let lastSilent = 0;
    node.port.onmessage = ({ data: chunk }) => {
      const db = loudness(chunk);
      silent = db < -62 ? silent + 1 : 0;
      if (silent === 20) {
        const name = stream.getAudioTracks()[0]?.label || 'マイク';
        send({ state: `「${name}」に音が入っていません。スピーカーから音が出ているか確認してください` });
      }
      if (silent === 0 && lastSilent >= 20) send({ state: '' });
      lastSilent = silent;
      if (soundReady) sound.postMessage({ chunk, db }, [chunk.buffer]);
    };
  } catch (e) {
    send({ state: e.name === 'NotAllowedError' ? 'マイクが許可されていません' : '聞き取りを開始できませんでした: ' + e.message });
  }
}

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

function threads() {
  return self.crossOriginIsolated ? Math.max(1, Math.min(4, Math.floor(navigator.hardwareConcurrency / 2))) : 1;
}
