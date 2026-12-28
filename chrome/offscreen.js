// マイク → 効果音の判定 → セリフの認識 → 動画のタブへ。音はメモリ上だけで処理して捨てる。
import { loudness } from './lib/core.js';

const SENSES = [0.7, 1, 1.5];
const MAX_WAITING = 20; // 約10秒分

chrome.runtime.onConnect.addListener((port) => {
  if (port.name === 'otojimaku') port.onMessage.addListener((m) => run(port, m));
});

async function run(port, { speech, sense }) {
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
    // 会議用の音声補正は、スピーカーの音（＝動画の音）を消してしまうので切る
    stream = await navigator.mediaDevices.getUserMedia({
      audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false, channelCount: 1 },
    });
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
    audio.createMediaStreamSource(stream).connect(node).connect(audio.destination); // 出力は無音
    await audio.resume();
    node.port.onmessage = ({ data: chunk }) => {
      const db = loudness(chunk);
      silent = db < -62 ? silent + 1 : 0;
      if (silent === 20) send({ state: 'マイクに音が入っていません。スピーカーから音が出ているか確認してください' });
      if (silent === 0 && lastSilent >= 20) send({ state: '' });
      lastSilent = silent;
      if (soundReady) sound.postMessage({ chunk, db }, [chunk.buffer]);
    };
    let lastSilent = 0;
    stream.getAudioTracks()[0].addEventListener('ended', () => send({ state: 'マイクが切断されました。もう一度開始してください' }));
  } catch (e) {
    send({ state: e.name === 'NotAllowedError' ? 'マイクが許可されていません' : '聞き取りを開始できませんでした: ' + e.message });
  }
}

function threads() {
  return self.crossOriginIsolated ? Math.max(1, Math.min(4, Math.floor(navigator.hardwareConcurrency / 2))) : 1;
}
