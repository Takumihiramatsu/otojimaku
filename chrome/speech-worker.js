import * as ort from './vendor/ort.wasm.min.mjs';
import { Speech } from './lib/speech.js';

ort.env.wasm.wasmPaths = new URL('./vendor/', import.meta.url).href;

let speech;
let chain = Promise.resolve();

self.onmessage = ({ data }) => {
  chain = chain.then(() => (data.init ? init(data) : step(data))).catch((e) => postMessage({ error: String(e.message || e) }));
};

async function init({ threads }) {
  ort.env.wasm.numThreads = threads;
  speech = await Speech.create(ort, async (name) => {
    const r = await fetch('assets/speech/' + name);
    return name.endsWith('.txt') ? r.text() : new Uint8Array(await r.arrayBuffer());
  }, threads);
  postMessage({ ready: true });
}

async function step({ chunk, score, behind }) {
  postMessage({ lines: await speech.accept(chunk, score, !behind) });
}
