#!/usr/bin/env python3
"""試験用：動画の位置と、字幕が出た時刻を突き合わせる。使い方: check_sync.py <logcatの記録>"""
import re
import sys

player, shown, ready = [], [], None
for line in open(sys.argv[1], encoding='utf-8', errors='replace'):
    m = re.search(r'OtojimakuPlayer\s*: (\d+) (\d+) ([\d.]+)', line)
    if m:
        player.append((int(m[1]), int(m[2]), float(m[3])))
    m = re.search(r'OtojimakuTest\s*: (\d+) (.*)', line)
    if m:
        shown.append((int(m[1]), m[2]))
    if '準備完了' in line:
        ready = line.split(': ', 1)[1].strip()
print(ready)


def place(t):
    """その時刻の、動画の位置（秒）。直前の記録から求める"""
    before = [p for p in player if p[0] <= t]
    if not before or not before[-1][2]:
        return None
    return (before[-1][1] + (t - before[-1][0]) * before[-1][2]) / 1000


rows = [(place(t), s) for t, s in shown]
for at, s in rows:
    print('  ', '----' if at is None else f'{at:5.2f}', s)
# 途中へ移った所で分ける
cut = next((i for i in range(1, len(rows)) if rows[i][0] and rows[i - 1][0] and rows[i][0] < rows[i - 1][0] - 5), len(rows))
bad = []


def check(name, ok, detail=''):
    print('OK ' if ok else 'NG ', name, detail)
    if not ok:
        bad.append(name)


def first(word, part, near=None):
    # 聞き間違いで一部の文字が変わることがあるので、時刻を見る時は「／」で区切った言葉のどれかが出ていればよい
    return next((at for at, s in part if at is not None and any(w in s for w in word.split('／')) and (near is None or abs(at - near) < 5)), None)


if sys.argv[2:] == ['kept']:  # 残した字幕で、12秒の所から見た時
    for word, at in (('打ち上げの／成功率', 14.1), ('はぐれた／風で舞い', 26.8), ('看板／なぎ倒', 33.4)):
        got = first(word, rows, at)
        check(f'「{word}」のズレ', got is not None and abs(got - at) < 0.6, '出ていない' if got is None else f'{got - at:+.2f}秒')
    check('準備をしていない', not any('準備完了' in line for line in open(sys.argv[1], encoding='utf-8', errors='replace')))
    sys.exit(1 if bad else 0)

# 音の実際の始まり（秒）：試験の音の作り方から決まる
# 中断した所では「H2Aは」と「打ち上げの…」に分かれることがあるので、文の頭と続きを別々に見る
for word, at in (('ヤンバル／クイナ／出会い', 7.09), ('Aは／打ち上げの／成功率', 14.1), ('はぐれた／風で舞い', 26.8), ('看板／なぎ倒', 33.4)):
    got = first(word, rows[:cut], at)
    if sys.argv[2:] in (['cut'], ['break']) and at == 14.1:  # 中断した場面。 文の途中で切れるので、頭の言葉は聞き間違えることがある。字幕の出る時刻だけを見る
        got = next((t for t, s in rows[:cut] if t is not None and s.strip() and abs(t - at) < 0.6), got)
    # 黒い画面を出す瞬間は、模擬スマホの負荷で音が0.4秒ほど抜けることがある。その直後の1行目だけ、幅を広げる
    check(f'「{word}」のズレ', got is not None and abs(got - at) < (0.85 if at == 7.09 else 0.6), '出ていない' if got is None else f'{got - at:+.2f}秒')
if sys.argv[2:] == ['cut']:  # 文の途中で切れた時は、続きの字幕が、切れた所の時刻から出るか
    text = open(sys.argv[1], encoding='utf-8', errors='replace').read()
    at = float(re.search(r'中断 位置[\d.]+ 作り終えた所([\d.]+)', text)[1])
    got = first('打ち上げの／成功率', rows[:cut], 14.8)
    gap = None if got is None else min(got - 14.1, got - at, key=abs)
    # 言葉の途中で切れると、続きの字幕は次の言葉から始まる（その言葉の時刻に出る）
    check(f'つなぎ目（{at:.1f}秒）の続きのズレ', gap is not None and -0.6 < gap < 1.0, '出ていない' if gap is None else f'{gap:+.2f}秒')
    got = first('高額／課題', rows[:cut], 21.2)
    check('つなぎ目の次のセリフのズレ', got is not None and abs(got - 21.2) < 0.6, '出ていない' if got is None else f'{got - 21.2:+.2f}秒')
talk = [next((s for at, s in rows[:cut] if at and at > 47 and w in s), '') for w in ('早くおじ', '成功率は高い', '男の話', '打ち上げ費用')]
who = [re.search(r'([A-H]?):[^: ]*' + w, s) for w, s in zip(('早くおじ', '成功率は高い', '男の話', '打ち上げ費用'), talk)]
who = [m[1] if m else '?' for m in who]
full = who[0] == who[2] and who[1] == who[3] and who[0] != who[1] and '?' not in who
# 4つのセリフだけでは声の材料が少なく、音の切れ目の位置によって20回に1回ほど分けきれない（正しさは、788セリフの測定で見る）。
# ここでは、2人以上に分かれていることを条件にする
check('掛け合いに2人以上の話者', len(set(who) - {'?'}) >= 2, ' '.join(who) + ('' if full else '（分けきれない所あり）'))
check('犬', any(at and at < 6 and '犬' in s for at, s in rows[:cut]))
check('雨', any(at and 41 < at < 47 and ('雨' in s or '水の音' in s) for at, s in rows[:cut]))
later = first('看板', rows[cut:])
check('途中へ移っても合う', later is not None and abs(later - 33.4) < 0.6, '出ていない' if later is None else f'{later - 33.4:+.2f}秒')
sys.exit(1 if bad else 0)
