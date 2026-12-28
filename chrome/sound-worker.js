import * as ort from './vendor/ort.wasm.min.mjs';
import { HOP, SoundTracker, parseDictionary, speechScore } from './lib/core.js';

ort.env.wasm.wasmPaths = new URL('./vendor/', import.meta.url).href;
ort.env.wasm.numThreads = 1;

let model, tracker;
const window_ = new Float32Array(HOP * 2); // 直近0.98秒
let chain = Promise.resolve();

self.onmessage = ({ data }) => {
  chain = chain.then(() => (data.init ? init(data) : step(data))).catch((e) => postMessage({ error: String(e.message || e) }));
};

async function init({ sensitivity }) {
  const text = async (f) => (await fetch('assets/' + f)).text();
  tracker = new SoundTracker(parseDictionary(await text('onomatopoeia.tsv'), await text('yamnet_labels.txt')), sensitivity);
  model = await ort.InferenceSession.create(new Uint8Array(await (await fetch('assets/yamnet.onnx')).arrayBuffer()));
  postMessage({ ready: true });
}

async function step({ chunk, db, pos, now = performance.now() }) {
  window_.copyWithin(0, HOP);
  window_.set(chunk, HOP);
  const out = await model.run({ [model.inputNames[0]]: new ort.Tensor('float32', window_.slice(), [HOP * 2]) });
  const scores = out[model.outputNames[0]].data;
  postMessage({ sounds: tracker.update(scores, db, now), chunk, pos, score: speechScore(scores) }, [chunk.buffer]);
}
