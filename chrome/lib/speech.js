import { fbank } from './fbank.js';
import { HOP, SpeakerTracker, acceptSpeech, tidy } from './core.js';
import { splitTurns } from './captions.js';

const RATE = 16000, VAD = 512, KEEP = RATE * 20;
const BEFORE = RATE / 2, AFTER = 2400;           // 発話の前後に足す余白
const MIN_SPEECH = 4000, MIN_SILENCE = 8000, MAX_SPEECH = RATE * 12;
const LONG = RATE * 5, SHORT_PAUSE = 2400;       // 長いセリフは、短い息継ぎでも区切る
const FASTEST = RATE * 0.45;                      // 途中の文字を更新する最短の間隔
const VAD_ON = 0.35, VAD_OFF = 0.2;
const STEP = 640;                                 // 認識モデルの1コマ（0.04秒）

/** 日本語のセリフを文字にする。音は直近20秒だけメモリに置く。 */
export class Speech {
  /** @param load (名前) => Promise<Uint8Array|string> */
  static async create(ort, load, threads, whole = false) {
    const s = new Speech();
    s.whole = whole; // 先に字幕化する時は、途中経過を出さず、文字ごとの時刻と声の特徴を返す
    s.ort = ort;
    const opt = { executionProviders: ['wasm'], graphOptimizationLevel: 'all', intraOpNumThreads: threads };
    for (const m of ['vad', 'decoder', 'joiner', 'speaker', 'encoder']) {
      s[m] = await ort.InferenceSession.create(await load(m + '.onnx'), opt);
    }
    s.tokens = [];
    for (const l of (await load('tokens.txt')).split('\n')) {
      const m = l.match(/^(.*?)\s+(\d+)$/);
      if (m) s.tokens[+m[2]] = m[1];
    }
    return s;
  }

  constructor() {
    this.ring = new Float32Array(KEEP);
    this.scores = new Float32Array(Math.floor(KEEP / HOP) + 1);
    this.total = 0;
    this.vadPos = 0;
    this.lastEnd = 0;
    this.speaking = false;
    this.start = 0;
    this.quiet = 0;
    this.lastPartial = 0;
    this.partialEvery = FASTEST;
    this.nextId = 1;
    this.speakers = new SpeakerTracker();
    this.h = new Float32Array(128);
    this.c = new Float32Array(128);
  }

  /** @returns {Promise<Array<{id:number, fin:boolean, speaker:number, text:string}>>} textが空なら「消す」 */
  async accept(chunk, score, partialAllowed = true) {
    const out = [];
    this.scores[Math.floor(this.total / HOP) % this.scores.length] = score;
    for (const v of chunk) this.ring[this.total++ % KEEP] = v;
    while (this.vadPos + VAD <= this.total) {
      const p = await this.voiceProb(this.cut(this.vadPos, this.vadPos + VAD));
      this.vadPos += VAD;
      if (!this.speaking) {
        if (p >= VAD_ON) {
          this.speaking = true;
          this.start = this.vadPos - VAD;
          this.quiet = 0;
          this.lastPartial = this.vadPos;
        }
        continue;
      }
      this.quiet = p < VAD_OFF ? this.quiet + VAD : 0;
      const length = this.vadPos - this.quiet - this.start;
      if (this.quiet >= (length >= LONG ? SHORT_PAUSE : MIN_SILENCE) || length >= MAX_SPEECH) {
        if (length >= MIN_SPEECH) out.push(await this.finish(this.start, this.start + length));
        this.speaking = false;
      }
    }
    if (this.speaking && partialAllowed && this.total - this.lastPartial >= this.partialEvery
        && this.vadPos - this.quiet - this.start >= MIN_SPEECH) {
      const from = Math.max(this.lastEnd, this.start - BEFORE);
      const began = performance.now();
      const text = await this.recognize(this.cut(from, this.total));
      // 遅いパソコンでは途中表示の間隔を自動で延ばし、処理が溜まらないようにする
      this.partialEvery = Math.max(FASTEST, ((performance.now() - began) / 1000) * RATE * 2);
      this.lastPartial = this.total;
      if (acceptSpeech(text, this.score(from, this.total))) out.push({ id: this.nextId, fin: false, speaker: -1, text: tidy(text).text });
    }
    return out;
  }

  /** 音が終わった時に、話している途中のセリフを確定する。 */
  async flush() {
    if (!this.speaking || this.vadPos - this.quiet - this.start < MIN_SPEECH) return [];
    this.speaking = false;
    return [await this.finish(this.start, this.vadPos - this.quiet)];
  }

  async finish(start, end) {
    const from = Math.max(this.lastEnd, start - BEFORE), to = Math.min(this.total, end + AFTER);
    this.lastEnd = end;
    const audio = this.cut(from, to);
    if (this.whole) return this.finishWhole(from, to, start, end, audio);
    const text = await this.recognize(audio);
    const ok = acceptSpeech(text, this.score(from, to));
    const seconds = (end - start) / RATE;
    const { text: shown, many } = tidy(text);
    // 2人の声が混ざった発話は、話者の判定に使わない
    const speaker = ok && !many && seconds >= 1 ? this.speakers.assign(await this.voice(audio), seconds) : -1;
    return { id: this.nextId++, fin: true, speaker, text: ok ? shown : '' };
  }

  async finishWhole(from, to, start, end, audio) {
    const chars = [];
    const text = await this.recognize(audio, (c, step) => {
      for (const ch of c) chars.push({ c: ch, pos: Math.min(to, Math.max(start, from + step * STEP)) });
    });
    if (!acceptSpeech(text, this.score(from, to))) return { turns: [] };
    const parts = splitTurns(chars), turns = [];
    for (let i = 0; i < parts.length; i++) {
      // 話す人が替わる所で音も分け、それぞれの声の特徴を取る
      const a = i ? parts[i][0].pos - STEP * 2 : start;
      const b = i + 1 < parts.length ? parts[i + 1][0].pos - STEP * 2 : end;
      const seconds = (b - a) / RATE;
      turns.push({ chars: parts[i], end: b, seconds, voice: seconds >= 0.6 ? await this.voice(this.cut(a, b)) : null });
    }
    return { turns };
  }

  async voiceProb(x) {
    const { Tensor } = this.ort;
    const r = await this.vad.run({ x: new Tensor('float32', x, [1, VAD]),
      h: new Tensor('float32', this.h, [2, 1, 64]), c: new Tensor('float32', this.c, [2, 1, 64]) });
    this.h = r.new_h.data;
    this.c = r.new_c.data;
    return r.prob.data[0];
  }

  async recognize(audio, onToken) {
    const { Tensor } = this.ort;
    const { data, frames } = fbank(audio);
    if (frames < 20) return '';
    const enc = await this.encoder.run({ x: new Tensor('float32', data, [1, frames, 80]),
      x_lens: new Tensor('int64', BigInt64Array.of(BigInt(frames)), [1]) });
    const e = enc.encoder_out.data, dim = 512, steps = Number(enc.encoder_out_lens.data[0]);
    const hyp = [-1, 0];
    const decode = async () => (await this.decoder.run({
      y: new Tensor('int64', BigInt64Array.from(hyp.slice(-2), BigInt), [1, 2]) })).decoder_out;
    let dec = await decode();
    for (let t = 0; t < steps; t++) {
      const logit = (await this.joiner.run({
        encoder_out: new Tensor('float32', e.slice(t * dim, (t + 1) * dim), [1, dim]), decoder_out: dec })).logit.data;
      let best = 0;
      for (let i = 1; i < logit.length; i++) if (logit[i] > logit[best]) best = i;
      if (best !== 0 && this.tokens[best] !== '<unk>') {
        hyp.push(best);
        onToken?.(this.tokens[best].replace(/▁/g, ' '), t);
        dec = await decode();
      }
    }
    return hyp.slice(2).map((i) => this.tokens[i]).join('').replace(/▁/g, ' ').trim();
  }

  async voice(audio) {
    const { data, frames } = fbank(audio);
    for (let b = 0; b < 80; b++) {
      let mean = 0;
      for (let t = 0; t < frames; t++) mean += data[t * 80 + b];
      mean /= frames;
      for (let t = 0; t < frames; t++) data[t * 80 + b] -= mean;
    }
    return (await this.speaker.run({ x: new this.ort.Tensor('float32', data, [1, frames, 80]) })).embedding.data;
  }

  cut(from, to) {
    const a = Math.max(0, this.total - KEEP, from);
    const out = new Float32Array(Math.max(0, to - a));
    for (let i = 0; i < out.length; i++) out[i] = this.ring[(a + i) % KEEP];
    return out;
  }

  score(from, to) {
    let max = 0;
    const last = Math.floor((this.total - 1) / HOP);
    for (let k = Math.max(0, last - this.scores.length + 1, Math.floor(from / HOP)); k <= Math.min(last, Math.floor(to / HOP) + 1); k++) {
      max = Math.max(max, this.scores[k % this.scores.length]);
    }
    return max;
  }
}
