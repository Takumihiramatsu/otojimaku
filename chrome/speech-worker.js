import * as ort from './vendor/ort.wasm.min.mjs';
import { Speech } from './lib/speech.js';

ort.env.wasm.wasmPaths = new URL('./vendor/', import.meta.url).href;

let speech;
let chain = Promise.resolve();

self.onmessage = ({ data }) => {
  chain = chain.then(() => (data.init ? init(data) : data.flush ? flush() : step(data))).catch((e) => postMessage({ error: String(e.message || e) }));
};

async function init({ whole }) {
  ort.env.wasm.numThreads = 1; // 複数スレッドに必要な設定（COOPとCOEP）は、タブの音の受け取りと両立しない
  speech = await Speech.create(ort, async (name) => {
    const r = await fetch('assets/speech/' + name);
    return name.endsWith('.txt') ? r.text() : new Uint8Array(await r.arrayBuffer());
  }, 1, whole);
  postMessage({ ready: true });
}

async function step({ chunk, score, behind }) {
  postMessage({ lines: await speech.accept(chunk, score, !behind) });
}

async function flush() {
  postMessage({ lines: await speech.flush(), flushed: true });
}
