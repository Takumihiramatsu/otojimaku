// 音声認識モデルが必要とする特徴量（80次元の対数メルフィルタバンク、Kaldi互換）を計算する。
const RATE = 16000, WIN = 400, SHIFT = 160, FFT = 512, BINS = 80;
const EPS = 1.1920928955078125e-7;

const window_ = Float64Array.from({ length: WIN }, (_, i) =>
  Math.pow(0.5 - 0.5 * Math.cos((2 * Math.PI * i) / (WIN - 1)), 0.85));

const mel = (f) => 1127 * Math.log(1 + f / 700);

function melBanks(low, high) {
  const lo = mel(low), hi = mel(high), step = (hi - lo) / (BINS + 1), banks = [];
  for (let b = 0; b < BINS; b++) {
    const left = lo + b * step, center = left + step, right = center + step;
    let first = -1;
    const w = [];
    for (let i = 0; i < FFT / 2; i++) {
      const m = mel((RATE / FFT) * i);
      if (m > left && m < right) {
        if (first < 0) first = i;
        w.push(m <= center ? (m - left) / (center - left) : (right - m) / (right - center));
      }
    }
    banks.push({ first, w });
  }
  return banks;
}
const banks = melBanks(20, RATE / 2 - 400);

const bitrev = new Uint16Array(FFT);
for (let i = 0; i < FFT; i++) {
  let r = 0;
  for (let b = 0; b < 9; b++) if (i & (1 << b)) r |= 1 << (8 - b);
  bitrev[i] = r;
}
const cosT = Float64Array.from({ length: FFT / 2 }, (_, i) => Math.cos((2 * Math.PI * i) / FFT));
const sinT = Float64Array.from({ length: FFT / 2 }, (_, i) => Math.sin((2 * Math.PI * i) / FFT));

function fft(re, im) {
  for (let size = 2; size <= FFT; size *= 2) {
    const half = size / 2, step = FFT / size;
    for (let i = 0; i < FFT; i += size) {
      for (let j = 0, k = 0; j < half; j++, k += step) {
        const a = i + j, b = a + half;
        const tr = re[b] * cosT[k] + im[b] * sinT[k], ti = im[b] * cosT[k] - re[b] * sinT[k];
        re[b] = re[a] - tr; im[b] = im[a] - ti;
        re[a] += tr; im[a] += ti;
      }
    }
  }
}

const HANN = Float64Array.from({ length: FFT }, (_, i) => 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / FFT));
const wide = (() => { // 0〜8kHzを64に分けるメル（HTK式）
  const hz = (m) => 700 * (10 ** (m / 2595) - 1), top = 2595 * Math.log10(1 + RATE / 2 / 700);
  const p = Array.from({ length: 66 }, (_, i) => hz((top * i) / 65));
  return Array.from({ length: 64 }, (_, b) => Float64Array.from({ length: FFT / 2 + 1 }, (_, i) => {
    const f = (RATE / FFT) * i;
    return Math.max(0, Math.min((f - p[b]) / (p[b + 1] - p[b]), (p[b + 2] - f) / (p[b + 2] - p[b + 1])));
  }));
})();

/** 音の種類を判定するモデル（CED）の特徴量。64×コマ数のデシベル値を返す。 */
export function tagFeatures(x) {
  const n = x.length, frames = 1 + Math.floor(n / SHIFT);
  const data = new Float32Array(64 * frames), re = new Float64Array(FFT), im = new Float64Array(FFT);
  let max = -Infinity;
  for (let t = 0; t < frames; t++) {
    im.fill(0);
    for (let i = 0; i < FFT; i++) {
      let p = t * SHIFT - FFT / 2 + bitrev[i];
      if (p < 0) p = -p;
      if (p >= n) p = 2 * n - 2 - p;
      re[i] = x[p] * HANN[bitrev[i]];
    }
    fft(re, im);
    for (let b = 0; b < 64; b++) {
      let e = 0;
      for (let i = 0; i <= FFT / 2; i++) if (wide[b][i]) e += wide[b][i] * (re[i] * re[i] + im[i] * im[i]);
      const db = 10 * Math.log10(Math.max(e, 1e-10));
      data[b * frames + t] = db;
      if (db > max) max = db;
    }
  }
  for (let i = 0; i < data.length; i++) data[i] = Math.max(data[i], max - 120);
  return { data, frames };
}

/** @param {Float32Array} x 16kHz・-1〜1の音  @returns {{data: Float32Array, frames: number}} */
export function fbank(x) {
  const n = x.length, frames = Math.floor((n + SHIFT / 2) / SHIFT);
  const data = new Float32Array(frames * BINS);
  const f = new Float64Array(WIN), re = new Float64Array(FFT), im = new Float64Array(FFT);
  for (let t = 0; t < frames; t++) {
    const start = t * SHIFT + SHIFT / 2 - WIN / 2;
    let mean = 0;
    for (let i = 0; i < WIN; i++) {
      let p = start + i;
      while (p < 0 || p >= n) p = p < 0 ? -p - 1 : 2 * n - 1 - p; // 端は折り返す
      f[i] = x[p];
      mean += f[i];
    }
    mean /= WIN;
    for (let i = 0; i < WIN; i++) f[i] -= mean;
    for (let i = WIN - 1; i > 0; i--) f[i] -= 0.97 * f[i - 1];
    f[0] -= 0.97 * f[0];
    re.fill(0); im.fill(0);
    for (let i = 0; i < FFT; i++) {
      const s = bitrev[i];
      if (s < WIN) re[i] = f[s] * window_[s];
    }
    fft(re, im);
    for (let b = 0; b < BINS; b++) {
      const { first, w } = banks[b];
      let e = 0;
      for (let k = 0; k < w.length; k++) {
        const i = first + k;
        e += w[k] * (re[i] * re[i] + im[i] * im[i]);
      }
      data[t * BINS + b] = Math.log(Math.max(e, EPS));
    }
  }
  return { data, frames };
}
