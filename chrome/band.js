// 字幕の帯（文字の後ろの色）。色と透過の割合を選べる。Android版の core/Band.java と同じ値にする。
globalThis.otoBand = (() => {
  const COLORS = [['黒', '0,0,0'], ['灰', '58,63,71'], ['紺', '11,35,80'], ['緑', '11,61,42'], ['赤茶', '74,18,24'], ['白', '255,255,255']];
  const DARK = { text: '#fff', name: '#ffc94a', music: '#8cd2ff', trend: '#ccc', edge: '#000',
    who: ['#ffe066', '#7dd3fc', '#ffa0b4', '#96e696', '#ffb464', '#cdb4ff', '#78e6d7', '#e6e6e6'] };
  const LIGHT = { text: '#111', name: '#8a4b00', music: '#005a8c', trend: '#444', edge: '#fff',
    who: ['#7a5a00', '#005f9e', '#b0143c', '#1b6e2a', '#a34a00', '#6a35b5', '#00695f', '#444'] };
  return {
    COLORS,
    DEFAULT: { bandColor: 0, bandClear: 50 }, // 透過（%）。0は透けない、100は帯なし
    /** 帯・文字・話者の色を、表示の部品に渡す。縁取りは、帯を薄くしても読めるようにするため */
    paint(el, { bandColor, bandClear }) {
      const [name, rgb] = COLORS[bandColor] ?? COLORS[0], t = name === '白' ? LIGHT : DARK;
      const set = (k, v) => el.style.setProperty('--' + k, v);
      set('band', `rgba(${rgb},${(100 - bandClear) / 100})`);
      for (const k of ['text', 'name', 'music', 'trend', 'edge']) set(k, t[k]);
      t.who.forEach((c, i) => set('who' + i, c));
    },
    CSS: `.row { background: var(--band); color: var(--text); border-radius: .3em; padding: .12em .5em .18em;
        overflow-wrap: anywhere; white-space: pre-line; -webkit-text-stroke: .13em var(--edge); paint-order: stroke fill; }
      .name { font-size: .72em; margin-right: .6em; color: var(--name); } .music .name { color: var(--music); }
      .trend { font-size: .6em; margin-left: .7em; color: var(--trend); }
      .who { font-size: .62em; margin-right: .7em; }
      .name, .who, .trend { -webkit-text-stroke-width: .13em; }`,
  };
})();
