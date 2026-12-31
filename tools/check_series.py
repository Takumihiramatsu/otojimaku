#!/usr/bin/env python3
"""試験用：続けて見た時に、それぞれの話に合う字幕が、合う時刻に出たか。
使い方: check_series.py <logcatの記録> <何秒より後を見るか> <話の番号…>"""
import re
import sys

TURN, LENGTH = {1: 0.0, 2: 24.2, 3: 40.0}, 59.0  # 試験用の動画アプリが、音を入れ替える所
WORDS = (('ヤンバル／クイナ／出会い', 7.09), ('Aは／打ち上げの／成功率', 14.1), ('はぐれた／風で舞い', 26.8), ('看板／なぎ倒', 33.4))
player, shown, bad = [], [], []
for line in open(sys.argv[1], encoding='utf-8', errors='replace'):
    m = re.search(r'OtojimakuPlayer\s*: (\d+) (\d+) ([\d.]+) .*第(\d)話', line)
    if m:
        player.append((int(m[1]), int(m[2]), float(m[3]), int(m[4])))
    m = re.search(r'OtojimakuTest\s*: (\d+) (.*)', line)
    if m:
        shown.append((int(m[1]), m[2]))
rows = []
for t, s in shown:
    before = [p for p in player if p[0] <= t]
    if before and before[-1][2]:
        rows.append((before[-1][3], (before[-1][1] + (t - before[-1][0]) * before[-1][2]) / 1000, s))
for e, at, s in rows:
    print(f'   第{e}話 {at:5.2f} {s}')
for e in map(int, sys.argv[3:]):
    for word, t in WORDS:
        want = (t - TURN[e]) % LENGTH
        if want < float(sys.argv[2]):
            continue
        got = next((at for n, at, s in rows if n == e and abs(at - want) < 5 and any(w in s for w in word.split('／'))), None)
        ok = got is not None and abs(got - want) < 0.6
        print('OK ' if ok else 'NG ', f'第{e}話「{word}」のズレ', '出ていない' if got is None else f'{got - want:+.2f}秒')
        if not ok:
            bad.append(word)
sys.exit(1 if bad else 0)
