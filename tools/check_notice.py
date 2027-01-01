#!/usr/bin/env python3
"""試験用：画面の上に出したお知らせが、出た後に消えたかを調べる。使い方: check_notice.py <出ている写真> <消えた後の写真…>"""
import subprocess
import sys


def white(name):
    """画面の上2割の、文字の白い点の数"""
    raw = subprocess.run(['ffmpeg', '-loglevel', 'error', '-i', name, '-vf', 'crop=iw:ih*0.2:0:0', '-f', 'rawvideo', '-pix_fmt', 'gray', '-'],
                         capture_output=True, check=True).stdout
    return sum(1 for v in raw if v > 205)


bad = False
for i, f in enumerate(sys.argv[1:]):
    n = white(f)
    ok = n > 1500 if i == 0 else n < 50
    bad |= not ok
    print('OK ' if ok else 'NG ', f, 'お知らせが出ている' if i == 0 else 'お知らせが消えている', f'白い点{n}')
sys.exit(1 if bad else 0)
