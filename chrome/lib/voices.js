import { fbank } from './fbank.js';
import { GRID, WIDE, unit } from './turns.js';

const FRAME = 160, WINDOW = 400, BINS = 80, BATCH = 8;

/** 声の特徴（その人らしさを表す192個の数字）を取り出す。文字の認識とは別のAIを使う。 */
export class Voices {
  /** @param load (名前) => Promise<Uint8Array> */
  static async create(ort, load, threads) {
    const s = new Voices();
    s.ort = ort;
    s.model = await ort.InferenceSession.create(await load('speaker.onnx'),
      { executionProviders: ['wasm'], graphOptimizationLevel: 'all', intraOpNumThreads: threads });
    return s;
  }

  /** 1つの発話を0.9秒ずつ、0.25秒ずらしながら調べる。→ 声の特徴の配列 */
  async scan(audio) {
    const { data, frames } = fbank(audio);
    if (frames < 20) return [];
    const wide = Math.min(frames, Math.floor((WIDE - WINDOW) / FRAME) + 1);
    const spots = [];
    for (let at = GRID / 2; at < Math.max(GRID, audio.length); at += GRID) {
      spots.push(Math.max(0, Math.min(frames - wide, Math.round((at - WIDE / 2) / FRAME))));
    }
    const out = [];
    for (let i = 0; i < spots.length; i += BATCH) {
      const part = spots.slice(i, i + BATCH), x = new Float32Array(part.length * wide * BINS);
      part.forEach((from, k) => {
        const w = x.subarray(k * wide * BINS, (k + 1) * wide * BINS);
        w.set(data.subarray(from * BINS, (from + wide) * BINS));
        for (let b = 0; b < BINS; b++) {
          let mean = 0;
          for (let t = 0; t < wide; t++) mean += w[t * BINS + b];
          mean /= wide;
          for (let t = 0; t < wide; t++) w[t * BINS + b] -= mean;
        }
      });
      const { embedding } = await this.model.run({ x: new this.ort.Tensor('float32', x, [part.length, wide, BINS]) });
      const dim = embedding.data.length / part.length;
      for (let k = 0; k < part.length; k++) out.push(unit(embedding.data.subarray(k * dim, (k + 1) * dim)));
    }
    return out;
  }
}
