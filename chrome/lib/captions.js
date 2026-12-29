// 先に字幕化した結果を、映像の時刻に合った読みやすい字幕に整える。計算はすべてメモリ上で行う。
import { HOP } from './core.js';
import { GRID, castWhole, hush } from './turns.js';

const RATE = 16000;
const JUMP = 0.3;                 // これ以上ずれたら、読み込み待ちなどで時刻が飛んだとみなす
const LEAD = 0.05;                // 話し始めの少し前に出す
const READ = 7;                   // 1秒に読める文字数
const LONG = 24;                  // 1つの字幕の文字数の目安

/** 取り込んだ音の位置（サンプル）を、映像の時刻（秒）に直す。anchors: [{pos, media, fresh}]、freshは止まった後の最初 */
export class Clock {
  /** @param shift すべての時刻に足す秒数 */
  constructor(anchors, shift = 0) {
    this.shift = shift;
    this.runs = [];
    let run, last;
    for (const { pos, media, fresh } of anchors) {
      const off = media - pos / RATE;
      // 止まった所や時刻の飛びで区切る
      if (!run || fresh || Math.abs(off - last) > JUMP) this.runs.push((run = { from: pos, pos: [], off: [] }));
      run.pos.push(pos);
      run.off.push(off);
      last = off;
    }
    // 1つ前の時刻に紛れた、短すぎる区間は捨てる
    const solid = this.runs.filter((r) => r.pos.length >= 3);
    if (solid.length) this.runs = solid;
  }

  at(pos) {
    let run = this.runs[0];
    if (!run) return pos / RATE;
    for (const r of this.runs) if (r.from <= pos + HOP / 2) run = r;
    let lo = 0, hi = run.pos.length - 1;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (run.pos[mid] < pos) lo = mid + 1; else hi = mid;
    }
    const near = run.off.slice(Math.max(0, lo - 10), lo + 11).sort((a, b) => a - b);
    return Math.max(0, pos / RATE + near[near.length >> 1] + this.shift);
  }
}

/** 認識した1発話を、話す人が替わる所（「・」）で分ける。chars: [{c, pos}] */
export function splitTurns(chars) {
  const text = chars.map((x) => x.c).join('');
  const turns = [];
  let from = 0;
  for (const m of text.matchAll(/(?<![ァ-ヶー])・|・(?![ァ-ヶー])/g)) {
    turns.push(chars.slice(from, m.index));
    from = m.index + 1;
  }
  turns.push(chars.slice(from));
  return turns.map((t) => {
    while (t.length && !t[0].c.trim()) t = t.slice(1);
    while (t.length && !t.at(-1).c.trim()) t = t.slice(0, -1);
    return t;
  }).filter((t) => t.length);
}

/** 音量の動きを、映像の0.01秒ごとに記録する。step: 1こまのサンプル数 */
export class Envelope {
  constructor(step) {
    this.step = step;
    this.values = [];
    this.sum = 0;
    this.n = 0;
  }

  add(chunk) {
    for (const v of chunk) {
      this.sum += v * v;
      if (++this.n === this.step) {
        this.values.push(Math.log(this.sum / this.n + 1e-8));
        this.sum = this.n = 0;
      }
    }
  }
}

/** 時刻合わせに向く、音の変化が大きい場面を選ぶ。breaks: 映像が止まった所（こま）。その前後は使わない */
export function pickScenes(values, seconds, count, breaks = []) {
  const n = seconds * 100, all = [];
  for (let i = 300; i + n + 300 < values.length; i += n / 2) {
    if (breaks.some((b) => b > i - 300 && b < i + n + 300)) continue;
    const w = values.slice(i, i + n), mean = w.reduce((a, b) => a + b, 0) / n;
    all.push({ i, spread: w.reduce((a, b) => a + (b - mean) ** 2, 0) });
  }
  all.sort((a, b) => b.spread - a.spread);
  const out = [];
  for (const s of all) if (out.length < count && out.every((o) => Math.abs(o - s.i) >= n)) out.push(s.i);
  return out;
}

/** 測ったズレの中央の値。ばらつきが大きく、信用できない時はnull */
export function agree(found) {
  if (!found.length) return null;
  const s = [...found].sort((a, b) => a - b), mid = s[s.length >> 1];
  return s.length === 1 || s.filter((x) => Math.abs(x - mid) <= 0.06).length > s.length / 2 ? mid : null;
}

/**
 * 同じ場面の音量の動きを比べ、bがaより何こま遅れているかを返す。似ていなければnull。
 * a, b: 0.01秒ごとの音量。reach: 調べる範囲（こま）。aは前後にreachずつ長い
 */
export function lag(a, b, reach) {
  const n = b.length;
  const mb = b.reduce((x, y) => x + y, 0) / n;
  const vb = Math.sqrt(b.reduce((x, y) => x + (y - mb) ** 2, 0));
  let best = 0, at = null;
  for (let k = 0; k <= 2 * reach; k++) {
    let ma = 0;
    for (let i = 0; i < n; i++) ma += a[k + i];
    ma /= n;
    let c = 0, va = 0;
    for (let i = 0; i < n; i++) {
      const d = a[k + i] - ma;
      c += d * (b[i] - mb);
      va += d * d;
    }
    const score = c / (Math.sqrt(va) * vb + 1e-9);
    if (score > best) { best = score; at = reach - k; }
  }
  return best >= 0.75 ? at : null;
}

// 1〜2文字でも、それだけで言葉になる返事や掛け声
const WORDS = new Set(('あ え お ん あっ ああ あれ いや いえ うん うわ えっ ええ おい おっ おお おや くそ こら さあ そう だめ どう なあ なに ねえ はい はっ はあ '
  + 'ふう ふん へえ ほう ほら まあ やあ よし わあ わっ ハハ フフ ヘヘ 何 誰 嫌 今 早く 誰だ 何だ 行け 来た 来い 待て 逃げ 嘘 うそ').split(' '));
const text_ = (chars) => chars.map((x) => x.c).join('').trim();
/** 言葉にならない切れ端か。 */
export const isScrap = (chars) => {
  const t = text_(chars);
  return t.length <= 2 && !WORDS.has(t);
};
const SENTENCE_END = /(だよ|だね|だな|だぞ|だろう|でしょう|です|ます|でした|ました|ません|ですか|ますか|よね|のか|のよ|のさ|んだ|った|ない|くれ)$/;

/**
 * 音楽や騒音の後では、認識モデルが最初の1〜2文字だけを早く出してしまう。本当の話し始めまで時刻を寄せる。
 * 最後の1〜2文字だけが遅れた時も、直前の文に付ける。
 */
export function gather(chars) {
  const out = chars.map((x) => ({ ...x }));
  const far = (i) => out[i].pos - out[i - 1].pos > RATE * 0.9;
  for (const n of [2, 1]) {
    if (out.length < n + 2) continue;
    if (far(n) && isScrap(out.slice(0, n))) for (let i = n - 1; i >= 0; i--) out[i].pos = out[i + 1].pos - RATE * 0.1;
    const k = out.length - n;
    if (far(k) && isScrap(out.slice(k))) for (let i = k; i < out.length; i++) out[i].pos = out[i - 1].pos + RATE * 0.1;
  }
  return out;
}

/** 長いセリフを、間の空いた所や文の終わりで区切る。 */
export function splitLong(chars) {
  const gap = (i) => (chars[i].pos - chars[i - 1].pos) / RATE;
  let cut = -1, best = 0;
  for (let i = 1; i < chars.length; i++) {
    const g = gap(i);
    // 長い間は必ず区切る。文字数が多い時は、中央に近い一番大きな間で区切る
    const edge = Math.min(i, chars.length - i);
    const whole = !isScrap(chars.slice(0, i)) && !isScrap(chars.slice(i));
    const ended = chars.length > LONG && SENTENCE_END.test(text_(chars.slice(Math.max(0, i - 5), i)));
    const w = g > 0.9 && whole ? 10 + g : chars.length > LONG && edge >= 4 ? g + 0.1 * (edge / chars.length) + (ended ? 0.3 : 0) : 0;
    if (w > best) { best = w; cut = i; }
  }
  if (cut < 0) return [chars];
  return [...splitLong(chars.slice(0, cut)), ...splitLong(chars.slice(cut))];
}

/** 声が替わった時刻に合わせて、文字を分ける。間が空いた所や、文の終わりを優先する。at: 替わった位置 */
function splitAt(chars, at) {
  let best = 0.45, cut = -1;
  for (let i = 1; i < chars.length; i++) {
    if (isScrap(chars.slice(0, i)) || isScrap(chars.slice(i))) continue;
    const gap = (chars[i].pos - chars[i - 1].pos) / RATE;
    const ended = SENTENCE_END.test(text_(chars.slice(Math.max(0, i - 5), i)));
    const cost = Math.abs(chars[i].pos - at) / RATE - Math.min(gap, 0.6) * 0.5 - (ended ? 0.15 : 0);
    if (cost < best) { best = cost; cut = i; }
  }
  return cut < 0 ? [chars] : [chars.slice(0, cut), chars.slice(cut)];
}

/** 1つの発話を、話す人ごとのセリフにする。runs: 作品全体で決めた、誰がいつ話したか */
function lines({ start, parts }, runs) {
  const when = (r) => [start + r.from * GRID, start + r.to * GRID];
  const out = [];
  for (const { chars, end } of parts) {
    for (const [i, turn] of splitTurns(chars).entries()) {
      let rest = turn;
      const pieces = [];
      for (const [k, r] of runs.entries()) {
        if (!k || r.who < 0 || runs[k - 1].who < 0) continue; // 名前の分からない声の境目では、文字を分けない
        const [a, b] = rest.length > 3 ? splitAt(rest, when(r)[0]) : [rest];
        if (b) { pieces.push(a); rest = b; }
      }
      pieces.push(rest);
      for (const p of pieces) {
        const last = p === rest && turn.at(-1) === chars.at(-1);
        const from = p[0].pos, to = Math.max(from + RATE * 0.2, last ? end : p.at(-1).pos + RATE * 0.2);
        // その間にいちばん長く聞こえた声の人とする
        const amount = new Map();
        for (const r of runs) {
          const [a, b] = when(r), n = Math.min(b, to, p.at(-1).pos + RATE * 0.4) - Math.max(a, from);
          if (n > 0) amount.set(r.who, (amount.get(r.who) ?? 0) + n);
        }
        const speaker = [...amount].sort((a, b) => b[1] - a[1])[0]?.[0] ?? -1;
        if (speaker < 0 && parts.length > 1 && p.length <= 2) continue; // 掛け合いの中の、声が分からない切れ端
        const before = out.at(-1);
        // 同じ人の短いセリフが分かれてしまった時は、つなぎ直す
        if (!i && before && speaker >= 0 && before.speaker === speaker && from - before.end < RATE * 0.4
            && before.chars.length + p.length <= LONG) {
          before.chars = [...before.chars, ...p];
          before.end = to;
        } else out.push({ chars: p, end: to, speaker });
      }
    }
  }
  return out;
}

/**
 * scenes: 発話ごとの [{start, voices, levels, parts: [{chars, end}]}]（位置はサンプル。voicesとlevelsは0.25秒ごとの声と音量）
 * → [{start, end, text, speaker}]（映像の秒）
 */
export function speechCaptions(scenes, clock) {
  const cast = castWhole(scenes.map((s) => s.voices)).map((runs, k) => hush(runs, scenes[k].levels));
  const out = [];
  for (const { chars, end, speaker } of scenes.flatMap((s, k) => lines(s, cast[k]))) {
    if (isScrap(chars) && (chars.length === 1 || /^[ぁ-んー]+$/.test(text_(chars)))) continue; // 雑音から出た切れ端
    const pieces = splitLong(gather(chars));
    pieces.forEach((p, i) => {
      const heard = clock.at(i + 1 < pieces.length ? p.at(-1).pos + RATE * 0.25 : end);
      out.push({ start: Math.max(0, clock.at(p[0].pos) - LEAD), heard, text: p.map((x) => x.c).join('').trim(), speaker });
    });
  }
  out.sort((a, b) => a.start - b.start);
  out.forEach((c, i) => {
    const need = 0.6 + c.text.length / READ;
    let end = Math.max(c.heard + 0.25, c.start + Math.max(1.1, need));
    const [next, after] = [out[i + 1], out[i + 2]];
    // 同じ人が続けて話す時は、読む時間が取れていれば次の字幕に替える
    if (next && next.speaker === c.speaker && end > next.start && next.start - c.start >= need * 0.75) end = next.start;
    if (after) end = Math.min(end, Math.max(after.start, c.start + 0.5)); // 同時に出すのは2つまで
    c.end = end;
  });
  return out.map(({ start, end, text, speaker }) => ({ start, end, text, speaker }));
}

/** 判定した範囲の中で、音量がいちばん急に上がった所を、音の始まりとみなす。 */
function onset(values, pos, back) {
  const at = Math.round(pos / (RATE / 100)), mean = (a, b) => {
    let s = 0;
    for (let i = a; i < b; i++) s += values[i];
    return s / (b - a);
  };
  let best = 0.7, found = at; // 3デシベル以上の変化だけを使う
  for (let i = Math.max(20, at - back); i < Math.min(values.length - 10, at + 100); i++) {
    const rise = mean(i, i + 10) - mean(i - 20, i);
    if (rise > best) { best = rise; found = i; }
  }
  return found * (RATE / 100);
}

/**
 * 約1秒ごとの判定を、映像に合った効果音の字幕にまとめる。
 * frames: [{pos, sounds}] values: 0.01秒ごとの音量 speech: セリフの字幕 → [{start, end, sound}]
 */
export function soundCaptions(frames, clock, values = [], speech = []) {
  const open = new Map(), events = [];
  frames.forEach(({ pos, sounds }, i) => {
    for (const s of sounds) {
      if (s.held) continue;
      let g = open.get(s.id);
      if (!g || i - g.last > 2) open.set(s.id, (g = { list: [] })), events.push(g);
      g.last = i;
      g.pos = pos;
      g.list.push(s);
    }
  });
  const out = [], before = new Map();
  for (const { list, pos } of events) {
    const sure = list.reduce((a, b) => (b.score > a.score ? b : a));          // 名前は、いちばん確かな時のもの
    const loud = list.slice(0, 3).reduce((a, b) => (b.level > a.level ? b : a)); // 強さは、鳴り始めの大きさ
    const same = list.filter((s) => s.name === sure.name);
    const word = (same.find((s) => s.level === loud.level) ?? sure).word;
    const trends = list.map((s) => s.trend).filter(Boolean);
    const sound = { ...sure, level: loud.level, word, trend: trends.length > list.length / 2 ? trends.at(-1) : '' };
    const start = clock.at(values.length ? onset(values, list[0].from, sure.music ? 120 : sure.loop ? 300 : 200) : list[0].from);
    let end = sure.loop ? Math.min(Math.max(clock.at(pos + HOP) - 0.8, start + 1.5), start + 5) : start + 2;
    // 同じ続く音を、何度も知らせない
    const last = before.get(sure.id);
    const quiet = sure.music ? 30 : 8;
    if (sure.loop && last && start - last.end < quiet && !(sound.level === 2 && last.level < 2 && !sure.music)) {
      last.end = Math.max(last.end, clock.at(pos + HOP));
      continue;
    }
    before.set(sure.id, { end: Math.max(end, clock.at(pos + HOP)), level: sound.level });
    // 大事でない音は、セリフの合間にだけ出す
    if (sure.priority < 5) {
      if (speech.some((c) => c.start <= start && start < c.end)) continue;
      const next = speech.find((c) => c.start > start);
      if (next && next.start - start < 1.2) continue;
      if (next) end = Math.min(end, next.start);
    }
    out.push({ start, end, sound });
  }
  return out.sort((a, b) => a.start - b.start);
}
