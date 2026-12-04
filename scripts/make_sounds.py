"""Synthesizes the app's interface sounds from scratch: oscillators, filtered noise, envelopes.

Usage: python make_sounds.py <output_dir>

Writes one WAV per preset and sound, named sfx_<preset>_<sound>.wav (48 kHz, mono, 16-bit): eight
presets of the same eight sounds. Nothing is sampled; every sound is built from the recipes below,
and the same recipes always give the same files.

The app finds these by name (UiSounds), so a preset or sound added here also needs adding there.
"""
import math
import os
import random
import struct
import sys
import wave

RATE = 48000
NYQUIST = RATE / 2
FRAME = RATE // 100  # 10 ms, for loudness matching


# ---- Building blocks ---------------------------------------------------------------------------

def samples(ms):
    return int(RATE * ms / 1000)


def harmonics_square(top=15):
    """A square wave's odd harmonics at 1/k, for additive synthesis (band-limited by tone())."""
    return tuple((k, 1.0 / k) for k in range(1, top + 1, 2))


SQUARE = harmonics_square()
SINE = ((1, 1.0),)


def tone(f0, f1=None, ms=100.0, attack_ms=3.0, tau_ms=20.0, partials=SINE, glide_ms=None):
    """One note: an exponential glide from f0 to f1 over glide_ms (default: the whole note), a
    linear attack, and an exponential decay (time constant tau_ms) running from the start, so a
    slow attack also softens the peak. Partials at or above Nyquist are dropped."""
    f1 = f1 or f0
    glide = (glide_ms or ms) / 1000
    out = []
    phase = 0.0
    for i in range(samples(ms)):
        t = i / RATE
        f = f0 * (f1 / f0) ** min(1.0, t / glide)
        phase += 2 * math.pi * f / RATE
        tm = t * 1000
        env = (min(1.0, tm / attack_ms) if attack_ms > 0 else 1.0) * math.exp(-tm / tau_ms)
        out.append(env * sum(a * math.sin(k * phase) for k, a in partials if f * k < NYQUIST * 0.95))
    return out


def bell(f, ms, tau_ms, attack_ms=0.5, bright=1.0):
    """A struck glass/metal bell: inharmonic partials, the higher ones dying faster."""
    ratios = ((1.0, 1.0, 1.0), (2.76, 0.45 * bright, 0.5), (5.40, 0.22 * bright, 0.3), (8.93, 0.1 * bright, 0.2))
    out = [0.0] * samples(ms)
    for r, a, tf in ratios:
        if f * r >= NYQUIST * 0.95:
            continue
        x = tone(f * r, ms=ms, attack_ms=attack_ms, tau_ms=tau_ms * tf)
        for i, v in enumerate(x):
            out[i] += a * v
    return out


def wood(f, ms, tau_ms):
    """A marimba-like bar: fundamental, a fourth-harmonic overtone that dies fast, a soft strike."""
    body = tone(f, ms=ms, attack_ms=0.6, tau_ms=tau_ms)
    over = tone(f * 3.9, ms=ms, attack_ms=0.4, tau_ms=tau_ms / 4)
    strike = noise(min(ms, 8), tau_ms=0.8, smooth=0.5)
    return mix(ms, (0, 1.0, body), (0, 0.3, over), (0, 0.15, strike))


def drop(f0, f1, sweep_ms, ms, tau_ms):
    """A water-drop blip: a sine whose pitch sweeps fast (usually upward) as it fades."""
    return tone(f0, f1, ms=ms, attack_ms=1.0, tau_ms=tau_ms, glide_ms=sweep_ms, partials=((1, 1.0), (2, 0.08)))


def fm(fc, ratio, index, ms, attack_ms=1.0, tau_ms=20.0, index_tau_ms=None, f_end=None, glide_ms=None):
    """Two-operator FM: a carrier at fc modulated at fc*ratio. The modulation depth decays with
    index_tau_ms, so the tone starts metallic and settles."""
    f_end = f_end or fc
    glide = (glide_ms or ms) / 1000
    index_tau_ms = index_tau_ms or tau_ms
    out = []
    pc = pm = 0.0
    for i in range(samples(ms)):
        t = i / RATE
        f = fc * (f_end / fc) ** min(1.0, t / glide)
        pc += 2 * math.pi * f / RATE
        pm += 2 * math.pi * f * ratio / RATE
        tm = t * 1000
        env = min(1.0, tm / attack_ms) * math.exp(-tm / tau_ms)
        idx = index * math.exp(-tm / index_tau_ms)
        out.append(env * math.sin(pc + idx * math.sin(pm)))
    return out


_rng = random.Random(7)  # deterministic noise


def noise(ms, tau_ms, smooth=0.0, highpass=False):
    """A decaying noise burst. smooth (0..1) low-passes it; highpass keeps only the edge."""
    out, lp, prev = [], 0.0, 0.0
    for i in range(samples(ms)):
        n = _rng.uniform(-1, 1)
        if highpass:
            n, prev = n - prev, n
        lp += (1 - smooth) * (n - lp)
        out.append(lp * math.exp(-(i / RATE) * 1000 / tau_ms))
    return out


def bandnoise(center, q, ms, tau_ms, attack_ms=0.2):
    """Noise through a resonant band-pass (RBJ biquad): the click of a key or a latch."""
    w0 = 2 * math.pi * center / RATE
    alpha = math.sin(w0) / (2 * q)
    b0, b1, b2 = alpha, 0.0, -alpha
    a0, a1, a2 = 1 + alpha, -2 * math.cos(w0), 1 - alpha
    b0, b1, b2, a1, a2 = b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0
    out = []
    x1 = x2 = y1 = y2 = 0.0
    for i in range(samples(ms)):
        tm = i / RATE * 1000
        x = _rng.uniform(-1, 1) * min(1.0, tm / attack_ms) * math.exp(-tm / tau_ms)
        y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2, x1, y2, y1 = x1, x, y1, y
        out.append(y)
    return out


def seq(notes, partials=SQUARE, tau_ms=200.0, gap_ms=2.0):
    """Chip-tune notes back to back: (freq, ms) pairs, each with a tiny gap so steps are heard."""
    out = []
    for f, ms in notes:
        out += tone(f, ms=ms - gap_ms, attack_ms=1.0, tau_ms=tau_ms, partials=partials)
        out += [0.0] * samples(gap_ms)
    return out


def mix(length_ms, *layers):
    """layers: (start_ms, gain, samples)."""
    out = [0.0] * samples(length_ms)
    for start, gain, x in layers:
        s = samples(start)
        for i, v in enumerate(x):
            if s + i < len(out):
                out[s + i] += gain * v
    return out


def echo(x, delay_ms, gain):
    d = samples(delay_ms)
    out = list(x)
    for i in range(len(x) - d):
        out[i + d] += gain * x[i]
    return out


def finish(x, loudest_db):
    """Scales so the loudest 10 ms is at loudest_db (RMS, dBFS), keeps peaks below clipping, and
    fades the last 8 ms to silence."""
    def rms(seg):
        return math.sqrt(sum(v * v for v in seg) / len(seg))
    loudest = max(rms(x[i:i + FRAME]) for i in range(0, max(1, len(x) - FRAME + 1), FRAME // 2)) or 1.0
    gain = 10 ** (loudest_db / 20) / loudest
    peak = max(abs(v) for v in x) * gain
    if peak > 0.95:
        gain *= 0.95 / peak
    x = [v * gain for v in x]
    fade = min(len(x) // 4, samples(8))
    for i in range(1, fade + 1):
        x[-i] *= (i - 1) / fade
    return x


# How loud each sound sits, the same in every preset, so switching presets keeps the balance.
LEVEL = {
    "click": -15.8, "tick": -19.6, "tab": -19.7, "page_open": -14.5,
    "success": -15.5, "error": -16.0, "switch_on": -12.6, "switch_off": -13.6,
}


# ---- Classic: the default. Mid-range tones with a soft edge. -----------------------------------

def classic():
    bellish = ((1, 1.0), (2, 0.3), (3, 0.1), (4, 0.04))
    dull = ((1, 1.0), (2, 0.5), (3, 0.25))
    return {
        "click": mix(32,
            (0, 1.0, tone(860, 820, ms=32, attack_ms=0.4, tau_ms=4, partials=((1, 1.0), (2, 0.35), (3, 0.1)))),
            (0, 0.2, noise(12, tau_ms=1.2, smooth=0.6, highpass=True))),
        "tick": tone(1800, 1750, ms=22, attack_ms=0.3, tau_ms=3, partials=((1, 1.0), (2, 0.2))),
        "tab": mix(180,
            (8, 0.5, tone(400, 430, ms=60, attack_ms=6, tau_ms=15, partials=((1, 1.0), (2, 0.2)))),
            (8, 0.35, noise(70, tau_ms=18, smooth=0.94)),
            (88, 1.0, tone(640, 700, ms=95, attack_ms=4, tau_ms=11, glide_ms=30,
                           partials=((1, 1.0), (2, 0.3), (3, 0.08))))),
        "page_open": mix(267,
            (6, 0.45, tone(240, 270, ms=60, attack_ms=4, tau_ms=12, partials=((1, 1.0), (2, 0.3)))),
            (58, 0.4, tone(1050, 980, ms=20, attack_ms=0.5, tau_ms=4, partials=((1, 1.0), (2, 0.2)))),
            (85, 1.0, tone(600, 610, ms=180, attack_ms=4, tau_ms=17, partials=((1, 1.0), (2, 0.25), (3, 0.06))))),
        "success": echo(mix(390,
            (0, 0.85, tone(415.3, ms=180, attack_ms=3, tau_ms=29, partials=bellish)),
            (100, 1.0, tone(523.3, ms=290, attack_ms=3, tau_ms=30, partials=bellish))), 70, 0.25),
        "error": mix(270,
            (0, 1.0, tone(200, 190, ms=100, attack_ms=2, tau_ms=11, partials=dull)),
            (110, 1.0, tone(150, 140, ms=160, attack_ms=3, tau_ms=20, partials=dull))),
        "switch_on": tone(550, 820, ms=92, attack_ms=7, tau_ms=10, glide_ms=45,
                          partials=((1, 1.0), (2, 0.25), (3, 0.06))),
        "switch_off": tone(470, 390, ms=131, attack_ms=9, tau_ms=14, glide_ms=60,
                           partials=((1, 1.0), (2, 0.15))),
    }


# ---- Soft: pure, rounded sine tones, lower and gentler. ----------------------------------------

def soft():
    return {
        "click": tone(520, 500, ms=45, attack_ms=2, tau_ms=8),
        "tick": tone(1100, ms=26, attack_ms=1, tau_ms=4),
        "tab": tone(380, 480, ms=150, attack_ms=10, tau_ms=30, glide_ms=60),
        "page_open": mix(260,
            (0, 0.8, tone(392, ms=160, attack_ms=6, tau_ms=40)),
            (45, 1.0, tone(523.3, ms=215, attack_ms=6, tau_ms=45))),
        "success": mix(460,
            (0, 0.8, tone(523.3, ms=200, attack_ms=5, tau_ms=60)),
            (90, 0.9, tone(659.3, ms=200, attack_ms=5, tau_ms=60)),
            (180, 1.0, tone(784, ms=280, attack_ms=5, tau_ms=75))),
        "error": mix(290,
            (0, 1.0, tone(330, ms=140, attack_ms=5, tau_ms=40)),
            (120, 1.0, tone(262, ms=170, attack_ms=5, tau_ms=45))),
        "switch_on": tone(440, 660, ms=110, attack_ms=6, tau_ms=18, glide_ms=50),
        "switch_off": tone(520, 350, ms=120, attack_ms=6, tau_ms=18, glide_ms=55),
    }


# ---- Glass: bright, bell-like chimes. ----------------------------------------------------------

def glass():
    return {
        "click": bell(2400, 60, 9),
        "tick": bell(3600, 30, 4, bright=0.6),
        "tab": mix(200, (0, 0.8, bell(1568, 150, 35)), (30, 1.0, bell(2093, 170, 40))),
        "page_open": mix(300, (0, 0.8, bell(1318.5, 200, 60)), (50, 1.0, bell(1760, 250, 70))),
        "success": mix(560,
            (0, 0.75, bell(1568, 300, 110)),
            (70, 0.85, bell(1975.5, 300, 110)),
            (140, 1.0, bell(2349.3, 420, 140))),
        "error": mix(320,
            (0, 1.0, mix(140, (0, 1.0, bell(1100, 140, 50)), (0, 0.8, bell(1113, 140, 50)))),
            (120, 1.0, mix(200, (0, 1.0, bell(880, 200, 70)), (0, 0.8, bell(893, 200, 70))))),
        "switch_on": mix(140, (0, 0.8, bell(1760, 100, 25)), (25, 1.0, bell(2637, 115, 30))),
        "switch_off": mix(140, (0, 1.0, bell(2637, 100, 25)), (30, 0.85, bell(1760, 110, 30))),
    }


# ---- Wood: warm marimba bars. ------------------------------------------------------------------

def wood_preset():
    return {
        "click": wood(700, 50, 10),
        "tick": wood(1400, 30, 5),
        "tab": mix(180, (0, 0.8, wood(523.3, 120, 30)), (45, 1.0, wood(659.3, 135, 30))),
        "page_open": mix(280,
            (0, 0.7, wood(392, 160, 40)), (40, 0.85, wood(523.3, 160, 40)), (80, 1.0, wood(659.3, 200, 45))),
        "success": mix(520,
            (0, 0.7, wood(523.3, 220, 60)), (60, 0.8, wood(659.3, 220, 60)),
            (120, 0.9, wood(784, 240, 60)), (180, 1.0, wood(1046.5, 340, 80))),
        "error": mix(300, (0, 1.0, wood(311.1, 160, 40)), (100, 1.0, wood(233.1, 200, 50))),
        "switch_on": mix(120, (0, 0.8, wood(587.3, 80, 20)), (35, 1.0, wood(880, 85, 22))),
        "switch_off": mix(120, (0, 1.0, wood(880, 80, 20)), (35, 0.85, wood(587.3, 85, 22))),
    }


# ---- Bubble: water drops whose pitch sweeps as they fade. --------------------------------------

def bubble():
    return {
        "click": drop(500, 1400, 18, 45, 12),
        "tick": drop(1200, 2600, 8, 25, 5),
        "tab": mix(170, (0, 1.0, drop(350, 900, 40, 120, 30)), (60, 0.6, drop(600, 1300, 25, 110, 22))),
        "page_open": mix(250, (0, 0.85, drop(400, 1000, 30, 150, 35)), (70, 1.0, drop(600, 1500, 30, 180, 40))),
        "success": mix(400,
            (0, 0.8, drop(500, 1200, 30, 160, 40)), (70, 0.9, drop(700, 1600, 30, 170, 45)),
            (140, 1.0, drop(900, 2100, 30, 260, 55))),
        "error": mix(300, (0, 1.0, drop(900, 350, 40, 150, 35)), (110, 1.0, drop(700, 250, 50, 190, 45))),
        "switch_on": drop(450, 1300, 30, 100, 22),
        "switch_off": drop(1100, 380, 35, 110, 22),
    }


# ---- Retro: chip-tune square waves in quick steps. ---------------------------------------------

def retro():
    return {
        "click": tone(880, ms=30, attack_ms=0.5, tau_ms=8, partials=SQUARE),
        "tick": tone(1760, ms=18, attack_ms=0.3, tau_ms=5, partials=SQUARE),
        "tab": seq([(659.3, 40), (880, 50)], tau_ms=60),
        "page_open": seq([(523.3, 40), (659.3, 40), (784, 70)], tau_ms=80),
        "success": seq([(523.3, 60), (659.3, 60), (784, 60), (1046.5, 200)], tau_ms=160),
        "error": seq([(196, 110), (146.8, 160)], tau_ms=140),
        "switch_on": seq([(440, 35), (880, 50)], tau_ms=60),
        "switch_off": seq([(880, 35), (440, 50)], tau_ms=60),
    }


# ---- Sci-fi: FM pings and sweeps. --------------------------------------------------------------

def scifi():
    def sweep(f0, f1, ms):
        x = fm(f0, 0.5, 1.5, ms, attack_ms=ms * 0.3, tau_ms=ms, f_end=f1)
        return [v * math.sin(math.pi * i / len(x)) for i, v in enumerate(x)]
    return {
        "click": fm(1200, 1.5, 3, 40, tau_ms=6, index_tau_ms=4),
        "tick": fm(2400, 2.01, 2, 22, attack_ms=0.5, tau_ms=3, index_tau_ms=2),
        "tab": sweep(300, 1600, 150),
        "page_open": mix(240, (0, 1.0, sweep(400, 2000, 180)), (170, 0.7, fm(2000, 3.5, 2, 70, tau_ms=18))),
        "success": mix(460,
            (0, 0.6, sweep(500, 1500, 120)),
            (90, 0.9, fm(880, 3.5, 2.5, 200, tau_ms=60, index_tau_ms=30)),
            (170, 1.0, fm(1320, 3.5, 2.5, 290, tau_ms=80, index_tau_ms=40))),
        "error": mix(300,
            (0, 1.0, fm(150, 1.41, 5, 120, attack_ms=3, tau_ms=40, index_tau_ms=80)),
            (130, 1.0, fm(120, 1.41, 5, 170, attack_ms=3, tau_ms=50, index_tau_ms=90))),
        "switch_on": sweep(600, 1800, 100),
        "switch_off": sweep(1800, 500, 110),
    }


# ---- Mechanical: key clicks, latches and thocks. -----------------------------------------------

def mechanical():
    def thock(f, ms, tau):
        return tone(f, f * 0.85, ms=ms, attack_ms=0.5, tau_ms=tau)
    return {
        "click": mix(40, (0, 1.0, bandnoise(3000, 3, 20, 3)), (0, 0.6, thock(180, 40, 6))),
        "tick": bandnoise(5000, 5, 15, 1.5),
        "tab": mix(120,
            (0, 1.0, bandnoise(2500, 4, 25, 3)),
            (5, 0.25, noise(35, tau_ms=20, smooth=0.9)),
            (40, 0.8, bandnoise(1800, 4, 25, 3))),
        "page_open": mix(180,
            (0, 0.7, thock(150, 60, 12)), (0, 1.0, bandnoise(2200, 4, 25, 3)),
            (90, 0.8, bandnoise(2800, 5, 25, 3))),
        "success": mix(400,
            (0, 0.7, bandnoise(2000, 5, 25, 3)), (50, 0.8, bandnoise(2600, 5, 25, 3)),
            (100, 0.9, bandnoise(3200, 5, 25, 3)), (150, 1.0, bell(2093, 250, 80, bright=0.5))),
        "error": mix(280, (0, 1.0, bandnoise(300, 4, 120, 25)), (110, 1.0, bandnoise(240, 4, 160, 30))),
        "switch_on": mix(90,
            (0, 0.8, bandnoise(3200, 4, 20, 2.5)), (0, 0.5, thock(220, 40, 7)),
            (25, 1.0, bandnoise(4000, 5, 20, 2.5))),
        "switch_off": mix(100,
            (0, 1.0, bandnoise(2600, 4, 20, 2.5)), (0, 0.5, thock(160, 50, 8)),
            (30, 0.8, bandnoise(2000, 5, 25, 3))),
    }


# Presets whose notes sustain (square waves, FM sweeps) carry far more energy than a plucked note
# with the same loudest moment, and sound louder for it. Brought down to sit with the others.
TRIM_DB = {"retro": -4.0, "scifi": -3.0}

PRESETS = {
    "classic": classic,
    "soft": soft,
    "glass": glass,
    "wood": wood_preset,
    "bubble": bubble,
    "retro": retro,
    "scifi": scifi,
    "mechanical": mechanical,
}


def write(path, x):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(struct.pack("<h", int(max(-1.0, min(1.0, v)) * 32767)) for v in x))


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    for preset, make in PRESETS.items():
        sounds = make()
        assert set(sounds) == set(LEVEL), f"{preset}: needs exactly {sorted(LEVEL)}"
        lengths = []
        for sound, x in sounds.items():
            level = LEVEL[sound] + TRIM_DB.get(preset, 0.0)
            write(os.path.join(out, f"sfx_{preset}_{sound}.wav"), finish(x, level))
            lengths.append(f"{sound} {len(x) / RATE * 1000:.0f}")
        print(f"{preset:11s} " + ", ".join(lengths))


if __name__ == "__main__":
    main()
