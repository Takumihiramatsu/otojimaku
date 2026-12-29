import { fbank } from './fbank.js';
import { HOP, MAX_SPEAKERS, acceptSpeech, loudness, tidy } from './core.js';
import { Cast, GRID, hush } from './turns.js';
import { Voices } from './voices.js';

const RATE = 16000, VAD = 512, KEEP = RATE * 20;
const BEFORE = RATE / 2, AFTER = 2400;           // 発話の前後に足す余白
const MIN_SPEECH = 4000, MIN_SILENCE = 8000, MAX_SPEECH = RATE * 12;
const LONG = RATE * 5, SHORT_PAUSE = 2400;       // 長いセリフは、短い息継ぎでも区切る
const FASTEST = RATE * 0.45;                      // 途中の文字を更新する最短の間隔
const VAD_ON = 0.35, VAD_OFF = 0.2;
// 認識AIは、出だしの前に静かな間がないと、最初の言葉を落としたり聞き間違えたりする。音の前に無音を足して聞かせる
const LEAD = RATE, TAIL = 4800;
const MISSED = 5;                                 // 声が0.5秒以上続いているのに文字がない所は、そこだけ聞き直す
const BACK = 2400;                                // 聞き直す時に、少し手前から聞かせる
const SNAP = 3200;                                // 切る場所を、この範囲でいちばん静かな所に合わせる
const STEP = 640;                                 // 認識モデルの1コマ（0.04秒）

/** 声が続いているのに、文字が出ていない区間。voiced: その位置に声があるか */
function missed(chars, from, to, voiced) {
  const at = [from, ...chars.map((x) => x.pos + RATE * 0.25), to], next = [...chars.map((x) => x.pos), to];
  const out = [];
  next.forEach((b, i) => {
    const a = i ? at[i] : from;
    let n = 0;
    for (let p = a; p < b; p += RATE / 10) if (voiced(p)) n++;
    if (n >= MISSED) out.push([Math.round(a), Math.round(b)]);
  });
  return out;
}

/** 日本語のセリフを文字にする。音は直近20秒だけメモリに置く。 */
export class Speech {
  /** @param load (名前) => Promise<Uint8Array|string> */
  static async create(ort, load, threads, whole = false) {
    const s = new Speech();
    s.whole = whole; // 先に字幕化する時は、途中経過を出さず、文字ごとの時刻と声の特徴を返す
    s.ort = ort;
    const opt = { executionProviders: ['wasm'], graphOptimizationLevel: 'all', intraOpNumThreads: threads };
    for (const m of ['vad', 'decoder', 'joiner', 'encoder']) {
      s[m] = await ort.InferenceSession.create(await load(m + '.onnx'), opt);
    }
    s.voices = await Voices.create(ort, load, threads);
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
    this.cast = new Cast();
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
        if (length >= MIN_SPEECH) out.push(...await this.finish(this.start, this.start + length));
        this.speaking = false;
      }
    }
    if (this.speaking && partialAllowed && this.total - this.lastPartial >= this.partialEvery
        && this.vadPos - this.quiet - this.start >= MIN_SPEECH) {
      const from = Math.max(this.lastEnd, this.start - BEFORE);
      const began = performance.now();
      const text = await this.recognize(this.cut(from, this.total, LEAD));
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
    return this.finish(this.start, this.vadPos - this.quiet);
  }

  /** 1つの発話を話す人ごとに分け、1人分ずつ文字にする（まとめて認識すると、2人目のセリフが抜けやすい）。 */
  async finish(start, end) {
    const from = Math.max(this.lastEnd, start - BEFORE), to = Math.min(this.total, end + AFTER);
    this.lastEnd = end;
    const audio = this.cut(start, end), vs = await this.voices.scan(audio);
    const levels = vs.map((_, i) => loudness(audio.subarray(i * GRID, i + 1 < vs.length ? (i + 1) * GRID : audio.length)));
    const runs = hush(this.cast.part(vs), levels), cuts = runs.slice(1).map((r) => this.quietest(start + r.from * GRID));
    const out = [], loud = [...levels].sort((x, y) => y - x)[Math.floor(levels.length * 0.1)];
    for (let i = 0; i < Math.max(1, runs.length); i++) {
      const a = i ? cuts[i - 1] : from, b = i < cuts.length ? cuts[i] : to;
      const chars = await this.read(a, b, i ? a : start);
      const text = chars.map((x) => x.c).join('').trim();
      const who = runs[i]?.who ?? -1, stray = who < 0 && cuts.length && text.length <= 2; // 掛け合いの中の、声が分からない切れ端
      const ok = !stray && acceptSpeech(text, this.score(a, b)), last = i < cuts.length ? b : end;
      // 声は聞こえているのに文字が出ていない所は、そこだけ認識し直す（似た声の2人が続けて話すと、片方が抜けることがある）
      const pieces = [];
      let rest = ok ? chars : [];
      for (const [x, y] of ok ? missed(chars, i ? a : start, last, (p) => levels[Math.min(levels.length - 1, Math.floor((p - start) / GRID))] > loud - 12) : []) {
        const more = await this.read(Math.max(a, x - BACK), y, x), said = more.map((q) => q.c).join('').trim();
        if (said.length < 3 || !acceptSpeech(said, this.score(x, y))) continue;
        const before = rest.filter((q) => q.pos < x);
        if (before.length) pieces.push({ chars: before, end: x, who });
        pieces.push({ chars: more, end: y, who: -1 });
        rest = rest.filter((q) => q.pos >= x);
      }
      if (rest.length || !pieces.length) pieces.push({ chars: rest, end: last, who });
      for (const p of pieces) {
        if (this.whole) out.push({ chars: p.chars, end: p.end });
        else out.push({ id: this.nextId++, fin: true, speaker: p.chars.length && p.who < MAX_SPEAKERS ? p.who : -1, text: tidy(p.chars.map((x) => x.c).join('')).text });
      }
    }
    // 先に字幕化する時は、最後に作品全体で話者を決め直すため、声の特徴も渡す
    return this.whole ? [{ start, voices: vs, levels, parts: out }] : out;
  }

  /** 音の一部を文字にする。→ [{c, pos}] first: 最初の文字を置ける、いちばん早い位置 */
  async read(a, b, first) {
    const chars = [];
    await this.recognize(this.cut(a, b, LEAD, TAIL), (c, step) => {
      const pos = Math.min(b, Math.max(first, a - LEAD + step * STEP));
      for (const ch of c) chars.push({ c: ch, pos });
    });
    return chars;
  }

  /** 話す人が替わる所の近くで、いちばん静かな瞬間。 */
  quietest(pos) {
    const step = 160, x = this.cut(pos - SNAP - 2 * step, pos + SNAP + 2 * step);
    let best = Infinity, at = pos;
    for (let i = 0; i + 5 * step <= x.length; i += step) {
      let sum = 0;
      for (let k = i; k < i + 5 * step; k++) sum += x[k] * x[k];
      const far = Math.abs(i - SNAP) / SNAP; // 同じ静かさなら、元の位置に近い方
      if ((sum += 1e-6) * (1 + far) < best) { best = sum * (1 + far); at = pos - SNAP + i + step / 2; }
    }
    return Math.round(at);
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

  /** 直近の音を取り出す。before, after: 前後に足す無音の長さ */
  cut(from, to, before = 0, after = 0) {
    const a = Math.max(0, this.total - KEEP, from), n = Math.max(0, Math.min(to, this.total) - a);
    const out = new Float32Array(before + n + after);
    for (let i = 0; i < n; i++) out[before + i] = this.ring[(a + i) % KEEP];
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
