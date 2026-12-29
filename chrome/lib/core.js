// Android版（app/src/main/java/jp/otojimaku/core）と同じ、セリフの判定・表示のルール。
export const HOP = 7800;            // 0.49秒ごとに処理する
export const MAX_SPEAKERS = 8;

export function loudness(chunk) {
  let sum = 0;
  for (const v of chunk) sum += v * v;
  return 20 * Math.log10(Math.sqrt(sum / chunk.length) + 1e-9);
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
