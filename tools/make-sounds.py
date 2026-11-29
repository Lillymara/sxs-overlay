#!/usr/bin/env python3
"""Makes the alarm sounds in app/src/main/res/raw from plain sine-wave synthesis, so the app ships no
sound files from anywhere else. Needs ffmpeg (WAV → OGG). Run from the repo root: python3 tools/make-sounds.py"""
import math, os, struct, subprocess, tempfile, wave

RATE = 22050
OUT = "app/src/main/res/raw"


def tone(freq, dur, decay, partials=((1, 1.0),), vibrato=0.0):
    """A struck tone: partials as (frequency ratio, level), each fading at `decay` per second."""
    n = int(dur * RATE)
    out = []
    for i in range(n):
        t = i / RATE
        f = freq * (1 + vibrato * math.sin(2 * math.pi * 5.5 * t))
        v = sum(level * math.sin(2 * math.pi * f * ratio * t) * math.exp(-decay * ratio ** 0.5 * t) for ratio, level in partials)
        attack = min(1.0, t / 0.004)
        out.append(v * attack)
    return out


def mix(length, *placed):
    """Lays sounds (start seconds, samples) on one track."""
    track = [0.0] * int(length * RATE)
    for start, samples in placed:
        s = int(start * RATE)
        for i, v in enumerate(samples):
            if s + i < len(track):
                track[s + i] += v
    return track


def note(name):
    names = {"C": -9, "D": -7, "E": -5, "F": -4, "G": -2, "A": 0, "B": 2}
    semis = names[name[0]] + (1 if "#" in name else 0) + 12 * (int(name[-1]) - 4)
    return 440 * 2 ** (semis / 12)


BELL = ((1, 1.0), (2.76, 0.45), (5.4, 0.2), (8.93, 0.08))
SOFT = ((1, 1.0), (2, 0.25), (3, 0.08))
WOOD = ((1, 1.0), (4, 0.35), (10, 0.06))

SOUNDS = {
    # Two bright notes, like a doorbell.
    "chime": mix(1.8, (0, tone(note("E6"), 1.2, 3.5, BELL)), (0.28, tone(note("B5"), 1.5, 3.0, BELL))),
    # One deep, long bell.
    "bell": mix(2.6, (0, tone(note("G4"), 2.6, 1.6, BELL))),
    # A quick rising arpeggio on wooden bars.
    "marimba": mix(1.3, *[(i * 0.11, tone(note(n), 0.9, 7.0, WOOD)) for i, n in enumerate(["C5", "E5", "G5", "C6"])]),
    # A short level-up fanfare.
    "fanfare": mix(1.8, (0, tone(note("G4"), 0.3, 6, SOFT)), (0.14, tone(note("C5"), 0.3, 6, SOFT)), (0.28, tone(note("E5"), 0.3, 6, SOFT)),
                   (0.42, tone(note("G5"), 1.3, 2.2, SOFT, vibrato=0.004)), (0.42, tone(note("C5"), 1.3, 2.6, SOFT))),
    # Three digital beeps, like an alarm clock.
    "beeps": mix(1.2, *[(i * 0.3, [v * (1 if k < RATE * 0.16 else 0) for k, v in enumerate(tone(1760, 0.18, 0.5, ((1, 1.0), (3, 0.15))))]) for i in range(3)]),
    # Sparkling notes falling down, like a harp.
    "sparkle": mix(1.9, *[(i * 0.07, tone(note(n), 1.2, 4.5, SOFT)) for i, n in enumerate(["E7", "C7", "A6", "E6", "C6", "A5"])]),
}

os.makedirs(OUT, exist_ok=True)
for name, samples in SOUNDS.items():
    peak = max(abs(v) for v in samples) or 1
    # Fade the last 50 ms so nothing clicks.
    fade = int(0.05 * RATE)
    for i in range(fade):
        samples[-1 - i] *= i / fade
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
        path = tmp.name
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(struct.pack("<h", int(v / peak * 0.85 * 32767)) for v in samples))
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", path, "-c:a", "libvorbis", "-q:a", "4", f"{OUT}/snd_{name}.ogg"], check=True)
    os.remove(path)
    print(name, os.path.getsize(f"{OUT}/snd_{name}.ogg"), "bytes")
