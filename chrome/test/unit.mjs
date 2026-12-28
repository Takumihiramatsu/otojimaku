// 字幕を整える部分の試験。使い方: node --test chrome/test/unit.mjs
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { Clock, agree, gather, lag, soundCaptions, speechCaptions, splitTurns } from '../lib/captions.js';

const R = 16000;
/** 'か@1 んだのは@8' のように、語と始まりの秒から文字の列を作る（1文字0.12秒）。 */
const chars = (s) => s.split(' ').flatMap((w) => {
  const [text, at] = w.split('@');
  return [...text].map((c, i) => ({ c, pos: Math.round((+at + i * 0.12) * R) }));
});
const captions = (s) => {
  const c = chars(s);
  return speechCaptions([{ chars: c, end: c.at(-1).pos + R * 0.2, seconds: 2, voice: null }], new Clock([])).map((x) => [x.text, +x.start.toFixed(1)]);
};

test('早く出た最初の1文字を、本当の話し始めに付ける', () => {
  const [[text, start], ...rest] = captions('か@1 んだのはただの弾じゃねえぞ@8');
  assert.deepEqual([text, rest.length], ['かんだのはただの弾じゃねえぞ', 0]);
  assert.ok(Math.abs(start - 7.9) < 0.11);
});
test('遅れた最後の1文字は、前の文に付ける', () => {
  const [c, ...rest] = captions('傘が風で舞@2 い@5');
  assert.deepEqual([c[0], rest.length], ['傘が風で舞い', 0]);
});
test('返事や掛け声は、離れていれば別の字幕にする', () => {
  assert.deepEqual(captions('おい@1 どこへ行くんだ@4').map((x) => x[0]), ['おい', 'どこへ行くんだ']);
});
test('長いセリフは文の終わりで区切る', () => {
  assert.deepEqual(captions('人口三千五百世界で一番小さな国連加盟国だよそれがどうかしたのか@1').map((x) => x[0]),
    ['人口三千五百世界で一番小さな国連加盟国だよ', 'それがどうかしたのか']);
});
test('雑音から出た切れ端は捨て、漢字の短い言葉は残す', () => {
  assert.deepEqual([captions('で@3'), captions('った@3')], [[], []]);
  assert.equal(captions('敵だ@3')[0][0], '敵だ');
});
test('文字を失わない', () => {
  const c = chars('そ@1 れで@4 は行こうか@5 ね@9');
  assert.equal(gather(c).map((x) => x.c).join(''), 'それでは行こうかね');
});
test('話す人が替わる「・」で分け、人名の「・」は残す', () => {
  assert.deepEqual(splitTurns(chars('行くぞ・ああ@1')).map((t) => t.map((x) => x.c).join('')), ['行くぞ', 'ああ']);
  assert.equal(splitTurns(chars('レオナルド・ダ・ヴィンチ@1')).length, 1);
});
test('映像を待たせた後も時刻が合う', () => {
  const a = [];
  for (let i = 0; i < 50; i++) a.push({ pos: i * 4800, media: i * 0.3 });
  for (let i = 50; i < 100; i++) a.push({ pos: i * 4800, media: i * 0.3 - 0.2, fresh: i === 50 });
  const c = new Clock(a);
  assert.ok(Math.abs(c.at(20 * 4800) - 6) < 0.05 && Math.abs(c.at(80 * 4800) - 23.8) < 0.05);
});
test('短い変化で効果音の文字がちらつかない', () => {
  const s = (word) => [{ id: 'rain', name: '雨', word, trend: '', loop: true, level: 1 }];
  const f = [...'aaaaabaaaaa'].map((x, i) => ({ pos: i * 7800, sounds: s(x) }));
  assert.equal(soundCaptions(f, new Clock([])).length, 1);
});
test('等速と早送りの音量の動きから、ズレを求める', () => {
  const a = Array.from({ length: 900 }, (_, i) => Math.sin(i / 7) + Math.sin(i / 31) * 2 + ((i * 7919) % 13) / 13);
  assert.equal(lag(a, a.slice(200 - 35, 700 - 35), 200), 35);
  assert.equal(lag(a, Array.from({ length: 500 }, (_, i) => ((i * 104729) % 101) / 101), 200), null);
});
test('測定が食い違う時は、時刻を補正しない', () => {
  assert.equal(agree([0.1, 0.12, 0.11, 0.9]), 0.12);
  assert.equal(agree([0.1, 0.5, -0.4]), null);
  assert.equal(agree([]), null);
});
