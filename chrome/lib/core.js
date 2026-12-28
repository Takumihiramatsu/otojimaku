// Android版（app/src/main/java/jp/otojimaku/core）と同じ判定・表示のルール。
export const HOP = 7800;            // 0.49秒ごとに処理する
export const MAX_SOUND_LINES = 3;
export const MAX_SPEAKERS = 8;
const HIT_HOLD_MS = 2200, LOOP_HOLD_MS = 1500, TREND_SPAN_MS = 4000, SILENCE_DB = -62;

export function parseDictionary(tsv, labels) {
  const index = new Map(labels.trimEnd().split('\n').map((l, i) => [l, i]));
  return tsv.split('\n').filter((l) => l.trim() && !l.startsWith('#')).map((l) => {
    const c = l.split('\t');
    const classes = c[8].split(';').map((k) => {
      if (!index.has(k)) throw new Error('未知のクラス名 ' + k);
      return index.get(k);
    });
    return { id: c[0], priority: +c[1], threshold: +c[2], loop: c[3] === 'loop', name: c[4],
      words: [c[5], c[6], c[7]], classes, music: c[4].startsWith('♪') };
  });
}

export function loudness(chunk) {
  let sum = 0;
  for (const v of chunk) sum += v * v;
  return 20 * Math.log10(Math.sqrt(sum / chunk.length) + 1e-9);
}

/** 約0.5秒ごとの認識スコアを、ちらつかない字幕に変換する。 */
export class SoundTracker {
  constructor(dict, sensitivity = 1) {
    this.dict = dict;
    this.sensitivity = sensitivity;
    this.states = dict.map(() => ({ smooth: 0, active: false, lastHeard: 0, level: 0, levelSince: 0 }));
    this.refDb = -30;
    this.history = [];
  }

  update(scores, db, now) {
    this.refDb = db > this.refDb ? db : Math.max(-45, this.refDb - 0.01);
    const level = db > this.refDb - 7 ? 2 : db > this.refDb - 18 ? 1 : 0;
    const trend = this.trend(db, now);
    const shown = [];
    this.dict.forEach((e, i) => {
      const s = this.states[i];
      const raw = db < SILENCE_DB ? 0 : Math.max(...e.classes.map((c) => scores[c]));
      s.smooth = e.loop ? s.smooth * 0.5 + raw * 0.5 : raw;
      const on = e.threshold / this.sensitivity;
      if (s.smooth >= (s.active && e.loop ? on * 0.6 : on)) {
        if (!s.active) {
          s.level = level;
          s.levelSince = now;
        } else if (e.loop ? now - s.levelSince >= 1500 : level > s.level) {
          if (level !== s.level) s.levelSince = now;
          s.level = level;
        }
        s.active = true;
        s.lastHeard = now;
      } else if (s.active && now - s.lastHeard >= (e.loop ? LOOP_HOLD_MS : HIT_HOLD_MS)) {
        s.active = false;
      }
      if (s.active) shown.push(i);
    });
    shown.sort((a, b) => this.dict[b].priority - this.dict[a].priority || this.states[b].smooth - this.states[a].smooth);
    const out = [];
    let music = false;
    for (const i of shown) {
      const e = this.dict[i];
      if (e.music) {
        if (music) continue; // 音楽は1行だけ
        music = true;
      }
      const t = e.loop ? trend : 0;
      out.push({ id: e.id, name: e.name, music: e.music, loop: e.loop, level: this.states[i].level, word: e.words[this.states[i].level],
        trend: t > 0 ? 'だんだん大きく' : t < 0 ? 'だんだん小さく' : '' });
      if (out.length === MAX_SOUND_LINES) break;
    }
    return out;
  }

  trend(db, now) {
    const h = this.history;
    h.push([now, db]);
    while (now - h[0][0] > TREND_SPAN_MS) h.shift();
    if (h.length < 6) return 0;
    const half = h.length >> 1;
    const avg = (a) => a.reduce((s, x) => s + x[1], 0) / half;
    const d = avg(h.slice(-half)) - avg(h.slice(0, half));
    return d > 7 ? 1 : d < -7 ? -1 : 0;
  }
}

/** YAMNetの先頭6種類が人の話し声。 */
export const speechScore = (scores) => Math.max(...scores.slice(0, 6));

/** 雑音を「うん」「ハハ」などと聞き間違えた字幕を防ぐ。 */
export function acceptSpeech(text, score) {
  const n = text.trim().length;
  return n > 0 && score >= (n <= 4 ? 0.5 : 0.15);
}

/**
 * 認識モデルは、話す人が替わる所に「・」を入れる。そこで改行し、字幕の慣習に合わせて「－」を付ける。
 * 「レオナルド・ダ・ヴィンチ」のような、カタカナに挟まれた「・」はそのまま残す。
 */
export function tidy(text) {
  const parts = text.split(/(?<![ァ-ヶー])・|・(?![ァ-ヶー])/).map((t) => t.trim()).filter(Boolean);
  return { text: parts.length > 1 ? parts.map((t) => '－' + t).join('\n') : parts[0] ?? '', many: parts.length > 1 };
}

/** 声の特徴が近い発話を同じ話者にまとめる。 */
export class SpeakerTracker {
  constructor() { this.sums = []; }

  assign(voice, seconds) {
    if (seconds < 1) return -1;
    const dot = (a, b) => a.reduce((s, x, i) => s + x * b[i], 0);
    const norm = Math.sqrt(dot(voice, voice));
    if (!norm) return -1;
    const v = Float32Array.from(voice, (x) => x / norm);
    let best = -1, bestScore = -1;
    this.sums.forEach((s, k) => {
      const score = dot(s, v) / Math.sqrt(dot(s, s));
      if (score > bestScore) { bestScore = score; best = k; }
    });
    if (best >= 0 && bestScore >= 0.4) {
      const s = this.sums[best];
      for (let i = 0; i < v.length; i++) s[i] += v[i];
      return best;
    }
    if (seconds < 1.5 || this.sums.length >= MAX_SPEAKERS) return -1;
    return this.sums.push(v) - 1;
  }
}
