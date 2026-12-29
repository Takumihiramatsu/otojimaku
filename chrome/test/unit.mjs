// 字幕を整える部分の試験。使い方: node --test chrome/test/unit.mjs
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { test } from 'node:test';
import { Clock, agree, gather, lag, soundCaptions, speechCaptions, splitTurns } from '../lib/captions.js';
import { Cast, castWhole, hush, unit } from '../lib/turns.js';
import { SoundPicker, parseSounds } from '../lib/sounds.js';

const R = 16000;
/** 'か@1 んだのは@8' のように、語と始まりの秒から文字の列を作る（1文字0.12秒）。 */
const chars = (s) => s.split(' ').flatMap((w) => {
  const [text, at] = w.split('@');
  return [...text].map((c, i) => ({ c, pos: Math.round((+at + i * 0.12) * R) }));
});
const captions = (s) => {
  const c = chars(s);
  return speechCaptions([scene(c)], new Clock([])).map((x) => [x.text, +x.start.toFixed(1)]);
};
const scene = (c, voices = [], start = c[0].pos) => ({ start, voices, levels: voices.map(() => -20), parts: [{ chars: c, end: c.at(-1).pos + R * 0.2 }] });
// 声の代わりの数字。'AAAABBBB'の1文字が0.25秒。同じ人でも少しずつ違う
const voice = (s) => [...s].map((c, i) => unit(Array.from({ length: 32 }, (_, k) => (k === c.charCodeAt(0) - 65 ? 1 : 0) + 0.12 * Math.sin(i * 7.3 + k * 3.1))));
const told = (scenes) => speechCaptions(scenes, new Clock([])).map((x) => 'ABCDEFGH'[x.speaker] + x.text);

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
test('間を置かない掛け合いを、話す人ごとに分ける', () => {
  assert.deepEqual(told([scene(chars('どうするルパン@1 決まってんだろうが@2.5'), voice('AAAAAABBBBBBBB')), scene(chars('やれやれだぜ@6'), voice('AAAAAA'))]),
    ['Aどうするルパン', 'B決まってんだろうが', 'Aやれやれだぜ']);
});
test('同じ人が話し続けている時は分けない', () => {
  assert.deepEqual(told([scene(chars('どうするんだいこれから@1'), voice('AAAAAAAA'))]), ['Aどうするんだいこれから']);
});
test('同じ人の声は、離れた場面でも同じ話者になる', () => {
  const who = castWhole(['AAAAAABBBBBB', 'CCCCCCCC', 'BBBBBBAAAAAA'].map(voice)).map((r) => r.map((x) => x.who).join(''));
  assert.deepEqual(who, ['01', '2', '10']);
});
test('聞きながらでも、初めての声どうしを分ける', () => {
  const cast = new Cast();
  assert.deepEqual(['AAAAAABBBBBB', 'BBBBBBAAAAAA'].map((s) => cast.part(voice(s)).map((x) => `${x.from}-${x.to}:${x.who}`).join(' ')), ['0-6:0 6-12:1', '0-6:1 6-12:0']);
});
test('語尾の余韻や息は、別の人のセリフにしない', () => {
  const runs = [{ from: 0, to: 6, who: 0 }, { from: 6, to: 8, who: -1 }, { from: 8, to: 12, who: 1 }];
  const show = (...levels) => hush(runs.map((r) => ({ ...r })), levels).map((r) => `${r.from}-${r.to}:${r.who}`).join(' ');
  assert.equal(show(-20, -20, -20, -20, -20, -20, -40, -38, -22, -20, -20, -20), '0-8:0 8-12:1');
  assert.equal(show(-20, -20, -20, -20, -20, -20, -24, -22, -22, -20, -20, -20), '0-6:0 6-8:-1 8-12:1');
});
test('映像を待たせた後も時刻が合う', () => {
  const a = [];
  for (let i = 0; i < 50; i++) a.push({ pos: i * 4800, media: i * 0.3 });
  for (let i = 50; i < 100; i++) a.push({ pos: i * 4800, media: i * 0.3 - 0.2, fresh: i === 50 });
  const c = new Clock(a);
  assert.ok(Math.abs(c.at(20 * 4800) - 6) < 0.05 && Math.abs(c.at(80 * 4800) - 23.8) < 0.05);
});
const sound = (id, over = {}) => ({ id, name: id, word: 'ざあざあ', level: 1, loop: true, priority: 6, score: 0.5, trend: '', ...over });
const every = (list) => list.map((s, i) => ({ pos: (i * 2 + 1) * 7800, sounds: s ? [{ ...s, from: i * 15600 }] : [] }));
test('続く音は1回だけ、最長5秒で知らせる', () => {
  const out = soundCaptions(every(Array(20).fill(sound('car'))), new Clock([]));
  assert.equal(out.length, 1);
  assert.ok(out[0].end - out[0].start <= 5);
});
test('大事でない音は、セリフの間は出さない', () => {
  const speech = [{ start: 0, end: 30 }];
  assert.equal(soundCaptions(every([sound('bird', { priority: 3 })]), new Clock([]), [], speech).length, 0);
  assert.equal(soundCaptions(every([sound('siren', { priority: 9 })]), new Clock([]), [], speech).length, 1);
});
const A = new URL('../../app/src/main/assets/', import.meta.url);
const lines = (f) => fs.readFileSync(new URL(f, A), 'utf8').trimEnd().split('\n');
const [ced, yam] = [lines('ced_labels.txt'), lines('yamnet_labels.txt')];
const picker = (amount) => new SoundPicker(parseSounds(fs.readFileSync(new URL('sounds.tsv', A), 'utf8'), ced, yam), amount);
const scores = (labels, o) => labels.map((l) => o[l] ?? 0);
const names = (p, a, b = a, n = 2) => {
  let out;
  for (let i = 0; i < n; i++) out = p.update(scores(ced, a), scores(yam, b), -20, 0, i * 1000);
  return out.map((s) => s.name).join(' ');
};
test('2つのAIが同意し、2回続いた時だけ出す', () => {
  assert.equal(names(picker(1), { Rain: 0.8 }), '雨');
  assert.equal(names(picker(1), { Rain: 0.8 }, undefined, 1), '');
  assert.equal(names(picker(1), { Car: 0.9 }, { Speech: 0.9 }), '');
});
test('もう1つのAIの反応が1回遅れても出す。直後の別の音とは取り違えない', () => {
  const p = picker(1), go = (a, b, i) => p.update(scores(ced, a), scores(yam, b), -20, 0, i * 1000).filter((s) => !s.held).map((s) => s.name).join(' ');
  const got = [go({ Breaking: 0.54 }, {}, 1), go({ Breaking: 0.75, Glass: 0.6 }, {}, 2),
    go({ 'Machine gun': 0.4 }, { Breaking: 0.33, 'Gunshot, gunfire': 0.15 }, 3)];
  assert.deepEqual(got, ['', '', '割れる・ぶつかる音']);
});
test('はっきりしない時は大きな名前、間違えやすい音は出さない', () => {
  assert.equal(names(picker(1), { Explosion: 0.5, 'Gunshot, gunfire': 0.45 }), '爆発・銃声');
  assert.equal(names(picker(1), { Explosion: 0.8, 'Gunshot, gunfire': 0.2 }), '爆発');
  assert.equal(names(picker(1), { Typing: 0.9, Wind: 0.9, 'Vacuum cleaner': 0.9 }), '');
  assert.equal(names(picker(1), { 'Vacuum cleaner': 0.9, Aircraft: 0.4 }), '');
  assert.equal(names(picker(0), { Dog: 0.9 }), '');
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

test('字幕の帯の色は、Android版と同じ', async () => {
  await import('../band.js');
  const java = fs.readFileSync(new URL('../../app/src/main/java/jp/otojimaku/core/Band.java', import.meta.url), 'utf8');
  const names = [...java.match(/NAMES = \{(.*?)\}/)[1].matchAll(/"(.+?)"/g)].map((m) => m[1]);
  const colors = [...java.match(/ COLORS = \{(.*?)\}/)[1].matchAll(/0x(\w{6})/g)].map((m) => [0, 2, 4].map((i) => parseInt(m[1].slice(i, i + 2), 16)).join(','));
  assert.deepEqual(otoBand.COLORS, names.map((n, i) => [n, colors[i]]));
  assert.equal(otoBand.DEFAULT.bandClear, +java.match(/USUAL = (\d+)/)[1]);
});
