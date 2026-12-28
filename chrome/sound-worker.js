import * as ort from './vendor/ort.wasm.min.mjs';
import { HOP, speechScore } from './lib/core.js';
import { tagFeatures } from './lib/fbank.js';
import { SoundPicker, parseSounds } from './lib/sounds.js';

ort.env.wasm.wasmPaths = new URL('./vendor/', import.meta.url).href;
ort.env.wasm.numThreads = 1;

const TWO_SEC = 32000;
let yamnet, ced, picker;
const window_ = new Float32Array(TWO_SEC); // 直近2秒
const recent = [];                         // YAMNetの直近4回分（2秒）
const loud = [];                           // 同じく音量。一瞬の音の直後が無音でも、音があったと分かるようにする
let count = 0;
let chain = Promise.resolve();

self.onmessage = ({ data }) => {
  chain = chain.then(() => (data.init ? init(data) : step(data))).catch((e) => postMessage({ error: String(e.message || e) }));
};

async function init({ amount, fast }) {
  const text = async (f) => (await fetch('assets/' + f)).text();
  const model = async (f) => ort.InferenceSession.create(new Uint8Array(await (await fetch('assets/' + f)).arrayBuffer()));
  const lines = (s) => s.trimEnd().split('\n');
  picker = new SoundPicker(parseSounds(await text('sounds.tsv'), lines(await text('ced_labels.txt')), lines(await text('yamnet_labels.txt'))), amount, fast);
  yamnet = await model('yamnet.onnx');
  ced = await model('ced.onnx');
  postMessage({ ready: true });
}

async function step({ chunk, db, pos, now = performance.now() }) {
  window_.copyWithin(0, HOP);
  window_.set(chunk, TWO_SEC - HOP);
  const y = await yamnet.run({ [yamnet.inputNames[0]]: new ort.Tensor('float32', window_.slice(-HOP * 2), [HOP * 2]) });
  const scores = y[yamnet.outputNames[0]].data;
  recent.push(scores);
  loud.push(db);
  if (recent.length > 4) {
    recent.shift();
    loud.shift();
  }
  // 重い方の判定は、約1秒ごと
  const sounds = ++count % 2 ? undefined : await pick(Math.max(...loud), pos, now);
  postMessage({ sounds, chunk, pos, score: speechScore(scores) }, [chunk.buffer]);
}

async function pick(db, pos, now) {
  const { data, frames } = tagFeatures(window_);
  const r = await ced.run({ feats: new ort.Tensor('float32', data, [1, 64, frames]) });
  const max = recent[0].map((_, i) => Math.max(...recent.map((s) => s[i])));
  return picker.update(r.prob.data, max, db, pos - HOP, now);
}
