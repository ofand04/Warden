#!/usr/bin/env python3
"""Writes app/src/main/res/raw/warden_siren.wav (two wails and six yelps, hard-clipped, 44.1 kHz mono)."""
import math
import os
import struct
import wave

SR = 44100
SEGMENTS = [(0.9, 700.0, 1750.0), (0.9, 1750.0, 700.0)] * 2 + [(0.14, 1100.0, 3000.0)] * 6

out_dir = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "raw")
os.makedirs(out_dir, exist_ok=True)

phase = 0.0
frames = bytearray()
for seconds, f0, f1 in SEGMENTS:
    n = int(seconds * SR)
    for i in range(n):
        f = f0 + (f1 - f0) * i / n
        phase += 2 * math.pi * f / SR
        if phase > 2 * math.pi:
            phase -= 2 * math.pi
        frames += struct.pack("<h", int(math.tanh(3.2 * math.sin(phase)) * 32000))

with wave.open(os.path.join(out_dir, "warden_siren.wav"), "wb") as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(SR)
    w.writeframes(bytes(frames))
print("wrote warden_siren.wav")
