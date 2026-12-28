// 効果音の種類を決める（Android版の SoundPicker.java と同じ決まり）。
// 間違った音は出ないより悪いので、確かな時だけ出す。
//  ・2種類のAI（CEDとYAMNet）が、どちらも「ある」と答えた
//  ・約1秒ごとの判定で、2回続いた（一瞬の音は、特にはっきりしていれば1回でもよい）
//  ・ほかの種類の音より、はっきり強い
const SILENCE_DB = -62;
const HOLD_MS = 1500;                                  // 読み終わるまで残す時間
const TREND = new Set(['car', 'air', 'train', 'siren']); // 近づく・遠ざかるが場面の理解に役立つ音だけ
const AMOUNTS = [{ level: 1, k: 1.1, second: 0.1 }, { level: 2, k: 1, second: 0.1 }, { level: 2, k: 0.8, second: 0.07 }];

/** @param {string[]} labels CEDのクラス名 @param {string[]} labels2 YAMNetのクラス名 */
export function parseSounds(tsv, labels, labels2) {
  const index = (list, names) => names.map((k) => {
    const i = list.indexOf(k);
    if (i < 0) throw new Error('未知のクラス名 ' + k);
    return i;
  });
  const out = [];
  for (const l of tsv.split('\n')) {
    if (!l.trim() || l.startsWith('#')) continue;
    const c = l.split('\t'), names = c[9].split(';');
    const e = { id: c[0], name: c[5], words: [c[6], c[7], c[8]], classes: index(labels, names) };
    if (c[0].includes('>')) out.find((x) => x.id === c[0].split('>')[0]).kinds.push(e);
    else out.push({ ...e, level: +c[1], priority: +c[2], loop: c[3] === 'loop', threshold: +c[4], classes2: index(labels2, names), kinds: [] });
  }
  return out;
}

const peak = (scores, classes) => classes.reduce((m, i) => Math.max(m, scores[i]), 0);

export class SoundPicker {
  /** @param amount 0=主な音だけ 1=標準 2=多め @param fast 早送りで取り込んだ音か（点数が少し低めに出る分を補う） */
  constructor(list, amount = 1, fast = false) {
    this.ease = fast ? 0.9 : 1;
    this.list = list;
    this.amount = AMOUNTS[amount] ?? AMOUNTS[1];
    this.states = list.map(() => ({ run: 0, max: 0, wait: 0, from: null, until: 0, shown: null, found: null }));
    this.before = [];
    this.refDb = -30;
    this.history = [];
  }

  /**
   * 約1秒ごとに呼ぶ。
   * @param a CEDの点数（直近2秒） @param b YAMNetの点数（直近2秒で最大のもの）
   * @param at 今回新しく届いた音の始まり @param now 時刻（ミリ秒）
   */
  update(a, b, db, at, now) {
    this.refDb = db > this.refDb ? db : Math.max(-45, this.refDb - 0.02);
    const loud = db > this.refDb - 7 ? 2 : db > this.refDb - 18 ? 1 : 0;
    const trend = this.trend(db, now);
    const s = this.list.map((e) => peak(a, e.classes));
    const others = s.map((v, i) => (this.list[i].id === 'music' ? 0 : v)); // 音楽はほかの音と同時に鳴るので、比べない
    const top = Math.max(...others), before = this.before;
    this.before = others;
    const out = [];
    this.list.forEach((e, i) => {
      if (e.level > this.amount.level) return;
      const st = this.states[i], music = e.id === 'music', need = e.threshold * (music ? 1 : this.amount.k * this.ease);
      // 一瞬の音は2回しか調べられないので、片方は弱くてもよい。直前に別の強い音があれば、その余韻とみなす
      const rival = music ? 0 : e.loop ? top : Math.max(top, ...before.filter((_, j) => j !== i));
      const heard = db > SILENCE_DB && s[i] >= (e.loop ? need : 0.6 * need) && s[i] >= 0.8 * rival;
      const second = peak(b, e.classes2);
      // 確かになる前の弱い手がかりが続いていれば、そこを始まりとみなす（最大3秒前まで）
      const hint = heard || (db > SILENCE_DB && s[i] >= 0.5 * need && s[i] >= 0.6 * top);
      if (hint) st.from = Math.max(st.from ?? at, at - 48000);
      st.run = heard ? st.run + 1 : 0;
      st.max = heard ? Math.max(st.max, s[i]) : 0;
      if (heard && st.max >= need && (st.run >= 2 || (!e.loop && s[i] >= 1.5 * need && second >= 0.3))) {
        const use = this.kind(e, a, need);
        st.wait = 2; // もう1つのAIは反応が遅れることがあるので、次の回まで同意を待つ
        st.found = { id: e.id, name: use.name, word: use.words[loud], level: loud, loop: e.loop, music, priority: e.priority, score: s[i],
          from: st.from, trend: !TREND.has(e.id) || !trend ? '' : trend > 0 ? 'だんだん大きく' : 'だんだん小さく' };
      }
      let fresh = false;
      if (st.wait > 0) {
        st.wait--;
        // 銃声・爆発・悲鳴は、間違えると物語を誤解させるので、もう1つのAIにも倍の確かさを求める
        if (second >= (music ? 0.3 : this.amount.second * (e.priority >= 10 ? 2 : 1))) {
          fresh = true;
          st.wait = 0;
          st.shown = st.found;
          st.until = now + HOLD_MS;
        }
      }
      if (!hint) st.from = null;
      if (st.shown && now < st.until) out.push(fresh ? st.shown : { ...st.shown, held: true });
    });
    return out.sort((x, y) => y.priority - x.priority || y.score - x.score);
  }

  /** 細かい名前は、ほかの候補よりはっきり強い時だけ使う。分からない時は大きな名前のまま。 */
  kind(e, a, need) {
    const [best, next] = e.kinds.map((k) => ({ k, p: peak(a, k.classes) })).sort((x, y) => y.p - x.p);
    if (!best || best.p < need) return e;
    const rest = Math.max(next?.p ?? 0, 0.6 * peak(a, e.classes.filter((c) => !best.k.classes.includes(c))));
    return best.p >= 1.5 * rest ? best.k : e;
  }

  trend(db, now) {
    const h = this.history;
    h.push([now, db]);
    while (now - h[0][0] > 5000) h.shift();
    if (h.length < 4) return 0;
    const half = h.length >> 1, avg = (x) => x.reduce((q, y) => q + y[1], 0) / x.length;
    const d = avg(h.slice(-half)) - avg(h.slice(0, half));
    return d > 7 ? 1 : d < -7 ? -1 : 0;
  }
}
