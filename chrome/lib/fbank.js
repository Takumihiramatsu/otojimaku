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
