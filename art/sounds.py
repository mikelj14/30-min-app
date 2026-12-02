"""Synthesizes the app's three sounds (own work, no samples): bell chimes and a frost crackle.

Run: python3 art/sounds.py  (writes WAVs to /tmp, then ffmpeg encodes them to
app/src/main/res/raw/*.ogg). Stdlib only.
"""

import math
import random
import os
import struct
import subprocess
import tempfile
import wave

RATE = 44_100
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "raw")


def bell(freq, start, length, gain, decay):
    """One bell note: fundamental + soft inharmonic partials, fast attack, exp decay."""
    partials = [(1.0, 1.0), (2.0, 0.35), (3.01, 0.12), (4.2, 0.05)]
    n0, n = int(start * RATE), int(length * RATE)
    out = {}
    for i in range(n):
        t = i / RATE
        env = min(1.0, t / 0.006) * math.exp(-t * decay)
        s = sum(a * math.sin(2 * math.pi * freq * m * t) for m, a in partials)
        out[n0 + i] = gain * env * s
    return out


def frost(total):
    """Ice forming: high-passed noise swell + random high clicks + soft high sines. No bell partials."""
    rnd = random.Random(7)  # fixed seed: same file every run
    n = int(total * RATE)
    buf = [0.0] * n
    lp = 0.0
    for i in range(n):
        t = i / RATE
        swell = min(1.0, t / 0.35) * math.exp(-max(0.0, t - 0.35) * 3.2)
        x = rnd.uniform(-1, 1)
        lp += 0.12 * (x - lp)  # one-pole low-pass; x - lp = high-pass: hiss, no rumble
        buf[i] += 0.22 * swell * (x - lp)
        flicker = 0.6 + 0.4 * math.sin(2 * math.pi * 7 * t)
        for f in (3520.0, 4700.0, 6150.0):
            buf[i] += 0.035 * swell * flicker * math.sin(2 * math.pi * f * t)
    for _ in range(45):  # crackles, denser early as the ice forms
        start = int((rnd.random() ** 1.6) * 0.95 * RATE)
        freq, amp = rnd.uniform(4000, 9000), rnd.uniform(0.15, 0.5)
        for j in range(int(0.012 * RATE)):
            if start + j < n:
                t = j / RATE
                buf[start + j] += amp * math.exp(-t * 450) * math.sin(2 * math.pi * freq * t)
    return mix([dict(enumerate(buf))], total)


def mix(notes, total):
    buf = [0.0] * int(total * RATE)
    for note in notes:
        for i, v in note.items():
            if i < len(buf):
                buf[i] += v
    peak = max(abs(v) for v in buf) or 1.0
    fade = int(0.05 * RATE)  # no click at the end
    return [
        v / peak * 0.7 * (min(1.0, (len(buf) - i) / fade)) for i, v in enumerate(buf)
    ]


def note(name):
    names = {"C": -9, "D": -7, "E": -5, "F": -4, "G": -2, "A": 0, "B": 2}
    semis = names[name[0]] + (1 if "#" in name else 0) + 12 * (int(name[-1]) - 4)
    return 440.0 * 2 ** (semis / 12)


SOUNDS = {
    # Morning kept: warm rising major arpeggio, like the sun coming up.
    "success": mix(
        [
            bell(note("C5"), 0.00, 1.6, 0.8, 3.0),
            bell(note("E5"), 0.12, 1.5, 0.7, 3.0),
            bell(note("G5"), 0.24, 1.4, 0.7, 3.0),
            bell(note("C6"), 0.38, 1.4, 0.6, 2.6),
        ],
        1.9,
    ),
    # Streak frozen: frost, not a bell. Icy hiss swelling up, tiny crystal crackles, faint glassy shimmer.
    "freeze": frost(1.4),
    # Night block soon: two low, slow notes going down. Sleepy, not urgent.
    "night_chime": mix(
        [
            bell(note("G4"), 0.00, 1.8, 0.8, 2.2),
            bell(note("D4"), 0.45, 1.8, 0.8, 2.0),
        ],
        2.3,
    ),
}

if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    tmp = tempfile.mkdtemp()
    for name, samples in SOUNDS.items():
        wav = os.path.join(tmp, name + ".wav")
        with wave.open(wav, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(b"".join(struct.pack("<h", int(v * 32767)) for v in samples))
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-y", "-i", wav, "-c:a", "libvorbis", "-q:a", "4",
             os.path.join(OUT, name + ".ogg")],
            check=True,
        )
        print(name, "ok")
