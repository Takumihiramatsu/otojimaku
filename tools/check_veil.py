#!/usr/bin/env python3
"""試験用：画面の録画に、試験用の動画の色（赤紫）が映っていないかを、1コマずつ調べる。使い方: check_veil.py [--most 許す割合（%）] <録画.mp4か写真.png…>"""
import subprocess
import sys

W, H = 180, 400
bad, args, most = False, sys.argv[1:], 0.05
if args[0] == '--most':
    most, args = float(args[1]), args[2:]
for name in args:
    raw = subprocess.run(['ffmpeg', '-loglevel', 'error', '-i', name, '-vf', f'scale={W}:{H}:flags=area', '-fps_mode', 'passthrough', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-'],
                         capture_output=True, check=True).stdout
    size = W * H * 3
    seen = []
    for f in range(len(raw) // size):
        x = raw[f * size:(f + 1) * size]
        n = sum(1 for i in range(0, size, 3) if x[i] > 110 and x[i + 1] < 60 and 60 < x[i + 2] < 170 and x[i] - x[i + 1] > 90)
        seen.append(n / (W * H) * 100)
    worst = max(seen, default=0)
    ok = bool(seen) and worst < most
    bad |= not ok
    print('OK ' if ok else 'NG ', name, f'{len(seen)}コマ中、映像が見えたのは{sum(s >= most for s in seen)}コマ（最大で画面の{worst:.2f}%）')
sys.exit(1 if bad else 0)
