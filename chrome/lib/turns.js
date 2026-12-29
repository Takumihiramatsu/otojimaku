// 誰が話しているかを、声の特徴で見分ける。声は0.25秒ごとに調べ、間を置かない掛け合いも分ける。
import { MAX_SPEAKERS } from './core.js';

export const GRID = 4000, WIDE = 14400;   // 声を調べる間隔（0.25秒）と、1回に聞く長さ（0.9秒）
const SIDE = 2;                           // 前後を比べる時に離す数（0.5秒）
const FAR = 0.25;                         // 前後の声がこれより遠ければ、別の人とみなす
const NEW = 0.4;                         // 声をまだ覚えていない作品の冒頭では、細かく分けておく（分けすぎた分は最後につなぎ直す）
const SAME = 0.48;                        // 同じ話者とみなす声の近さ
const SWITCH = 0.4;                       // 話者を切り替えるのに必要な確かさ。大きいほど切り替わりにくい
const HUSH = 9, SHORT = 6;                // まわりより9dB以上小さい、1.5秒未満の区間は、語尾の余韻や息とみなす
const UNKNOWN = 0.3;                      // どの話者にも近くない声には、名前を付けない

const dot = (a, b) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; };
export const unit = (v) => {
  const n = Math.sqrt(dot(v, v)) || 1;
  return Float32Array.from(v, (x) => x / n);
};
const total = (vs) => {
  const sum = new Float32Array(vs[0].length);
  for (const v of vs) for (let k = 0; k < sum.length; k++) sum[k] += v[k];
  return sum;
};

/** 1つの発話を、声が大きく変わる所で仮に分ける。vs: 0.25秒ごとの声 → [[始まり, 終わり], …] */
export function rough(vs, far = FAR) {
  const n = vs.length, near = [];
  for (let i = 1; i < n; i++) near[i] = dot(vs[Math.max(0, i - SIDE)], vs[Math.min(n - 1, i - 1 + SIDE)]);
  // 声の替わり目では近さの低い所が続くので、その真ん中を選ぶ
  const wide = (i) => near[i] + ((near[i - 1] ?? near[i]) + (near[i + 1] ?? near[i])) / 2;
  const cuts = [0, n];
  for (;;) {
    let at = -1;
    for (let i = 1; i < n; i++) if (near[i] < far && (at < 0 || wide(i) < wide(at))) at = i;
    if (at < 0) break;
    cuts.push(at);
    for (let i = Math.max(1, at - 2); i <= Math.min(n - 1, at + 2); i++) near[i] = 9;
  }
  cuts.sort((a, b) => a - b);
  return cuts.slice(1).map((to, i) => [cuts[i], to]);
}

/** 覚えた話者の声をもとに、発話の中で誰がいつ話したかを決め直す。→ [{from, to, who}]（whoは-1なら不明） */
export function retrace(vs, centers) {
  const states = centers.length + 1;
  const fit = (i, k) => (k < centers.length ? dot(vs[i], centers[k]) : UNKNOWN);
  let score = Array.from({ length: states }, (_, k) => fit(0, k));
  const back = [];
  for (let i = 1; i < vs.length; i++) {
    const top = score.indexOf(Math.max(...score));
    const from = score.map((s, k) => (score[top] - SWITCH > s ? top : k));
    back.push(from);
    score = score.map((s, k) => Math.max(s, score[top] - SWITCH) + fit(i, k));
  }
  let k = score.indexOf(Math.max(...score));
  const path = [k];
  for (let i = back.length - 1; i >= 0; i--) path.unshift((k = back[i][k]));
  const runs = [];
  path.forEach((p, i) => {
    const who = p < centers.length ? p : -1;
    if (runs.length && runs.at(-1).who === who) runs.at(-1).to = i + 1;
    else runs.push({ from: i, to: i + 1, who });
  });
  return runs;
}

/** 語尾の余韻や息を、別の人の声と間違えた区間を、隣に戻す。levels: 0.25秒ごとの音量（dB） */
export function hush(runs, levels) {
  const loud = [...levels].sort((a, b) => b - a)[Math.floor(levels.length * 0.1)];
  const out = [];
  for (const r of runs) {
    if (r.to - r.from < SHORT && Math.max(...levels.slice(r.from, r.to)) < loud - HUSH) {
      if (out.length) out.at(-1).to = r.to; // 最初の区間なら、次の区間に付ける
      continue;
    }
    if (out.length && out.at(-1).who === r.who) out.at(-1).to = r.to;
    else out.push({ ...r, from: out.length ? r.from : 0 });
  }
  return out.length ? out : runs.slice(0, 1).map((r) => ({ ...r, to: levels.length }));
}

/** 声の集まりを、近いものどうしまとめる（群平均法）。parts: [{v, seconds}] → 話者ごとの中心の声 */
export function gatherVoices(parts, same = SAME) {
  const sure = parts.filter((p) => p.seconds >= 1.2);
  const n = sure.length;
  const size = new Float64Array(n).fill(1);
  const sim = sure.map((a) => Float32Array.from(sure, (b) => dot(a.v, b.v)));
  const members = sure.map((p) => [p]);
  const alive = new Uint8Array(n).fill(1);
  const near = new Int32Array(n).fill(-1);
  const find = (i) => {
    let k = -1;
    for (let j = 0; j < n; j++) if (j !== i && alive[j] && (k < 0 || sim[i][j] > sim[i][k])) k = j;
    near[i] = k;
  };
  for (let i = 0; i < n; i++) find(i);
  for (;;) {
    let a = -1;
    for (let i = 0; i < n; i++) if (alive[i] && near[i] >= 0 && (a < 0 || sim[i][near[i]] > sim[a][near[a]])) a = i;
    if (a < 0 || sim[a][near[a]] < same) break;
    const b = near[a];
    for (let j = 0; j < n; j++) {
      if (!alive[j] || j === a || j === b) continue;
      sim[a][j] = sim[j][a] = (sim[a][j] * size[a] + sim[b][j] * size[b]) / (size[a] + size[b]);
    }
    size[a] += size[b];
    members[a].push(...members[b]);
    alive[b] = 0;
    find(a);
    for (let j = 0; j < n; j++) {
      if (!alive[j] || j === a) continue;
      if (near[j] === a || near[j] === b) find(j);
      else if (sim[j][a] > sim[j][near[j]]) near[j] = a;
    }
  }
  return members.filter((m, i) => alive[i] && (m.length > 1 || m[0].seconds >= 2)).map((m) => unit(total(m.map((p) => p.v))));
}

/** 作品全体の声から話者を覚え、発話ごとに誰がいつ話したかを返す。scenes: [声の配列] → [[{from, to, who}]] */
export function castWhole(scenes) {
  const parts = scenes.flatMap((vs) => rough(vs).filter(([a, b]) => b - a > 1)
    .map(([a, b]) => ({ v: unit(total(vs.slice(a, b))), seconds: ((b - a) * GRID) / 16000 })));
  const centers = gatherVoices(parts);
  const cast = scenes.map((vs) => (vs.length ? retrace(vs, centers) : []));
  // 多く話す人から順に選び、登場した順に A, B… と付ける。色が足りない端役には名前を付けない
  const amount = centers.map(() => 0);
  for (const r of cast.flat()) if (r.who >= 0) amount[r.who] += r.to - r.from;
  const main = new Set(amount.map((n, k) => [n, k]).filter(([n]) => n).sort((a, b) => b[0] - a[0]).slice(0, MAX_SPEAKERS).map(([, k]) => k));
  const names = new Map();
  for (const r of cast.flat()) {
    if (main.has(r.who) && !names.has(r.who)) names.set(r.who, names.size);
    r.name = names.get(r.who) ?? -1;
  }
  return cast.map((runs) => runs.map(({ from, to, who, name }) => ({ from, to, who: name, voice: who })));
}

/** 聞きながら話者を覚え、1つの発話を話す人ごとに区切る。 */
export class Cast {
  constructor() { this.known = []; } // [{sum, seconds}]

  /** vs: 0.25秒ごとの声 → [{from, to, who}]。whoは覚えた話者の番号（まだ覚えていなければ-1） */
  part(vs) {
    if (!vs.length) return [];
    const centers = this.known.map((k) => unit(k.sum)), old = centers.length;
    for (const [a, b] of rough(vs, old < 3 ? NEW : FAR)) { // 初めて聞く声も、候補に加える
      const v = unit(total(vs.slice(a, b)));
      if (b - a > 1 && !centers.some((c) => dot(c, v) >= SAME)) centers.push(v);
    }
    const runs = retrace(vs, centers);
    const names = new Map(), long = (r) => ((r.to - r.from) * GRID) / 16000 >= 1.2;
    const learn = new Set(runs.filter((r) => r.who >= 0 && long(r)).map((r) => r.who)); // 登場した順に番号を付ける
    for (const r of runs) {
      const seconds = ((r.to - r.from) * GRID) / 16000;
      if (r.who < 0 || (!long(r) && !(learn.has(r.who) && r.who >= old && !names.has(r.who)))) continue;
      const sum = total(vs.slice(r.from, r.to));
      if (r.who < old) {
        const k = this.known[r.who];
        k.sum = total([k.sum, sum]);
        k.seconds += seconds;
      } else if (names.has(r.who)) {
        const k = this.known[names.get(r.who)];
        k.sum = total([k.sum, sum]);
      } else names.set(r.who, this.known.push({ sum, seconds }) - 1);
    }
    return runs.map((r) => ({ ...r, who: r.who < old ? r.who : names.get(r.who) ?? -1 }));
  }
}
