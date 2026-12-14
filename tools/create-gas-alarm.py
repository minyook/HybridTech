"""Reproduce the original two-sweep alarm asset; no external sound recording."""
from pathlib import Path
import math
import struct
import wave

rate = 22050
duration = 1.6
phase = 0.0
frames = bytearray()
for i in range(round(rate * duration)):
    t = i / rate
    sweep = (t % 0.4) / 0.4
    frequency = 750 + 550 * (1 - abs(2 * sweep - 1))
    phase += 2 * math.pi * frequency / rate
    envelope = min(1, t / 0.03, (duration - t) / 0.03)
    frames += struct.pack('<h', round(15000 * envelope * math.sin(phase)))

output = Path(__file__).resolve().parents[1] / 'app/src/main/res/raw/gas_alarm_siren.wav'
output.parent.mkdir(parents=True, exist_ok=True)
with wave.open(str(output), 'wb') as sound:
    sound.setnchannels(1)
    sound.setsampwidth(2)
    sound.setframerate(rate)
    sound.writeframes(frames)
print(f'{output.name}: {len(frames)} PCM bytes, {duration}s')
