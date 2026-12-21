"""Синтез звуков электросети. Требуются NumPy и ffmpeg с libvorbis."""
import json
import subprocess
from pathlib import Path

import numpy as np

root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/lineworks"
folder = root / "sounds/grid"
folder.mkdir(parents=True, exist_ok=True)
rate = 44100
random = np.random.default_rng(731)
events = {}


def time(seconds):
    return np.arange(round(rate * seconds)) / rate


def tone(t, hz):
    return np.sin(2 * np.pi * t * hz)


def noise(t, low, high):
    # Периодический шум без щелчка на стыке фоновых записей.
    spectrum = np.fft.rfft(random.normal(size=len(t)))
    f = np.fft.rfftfreq(len(t), 1 / rate)
    wave = np.fft.irfft(spectrum * ((f > low) & (f < high)), n=len(t))
    return wave / wave.std()


def save(name, wave, loop=False):
    event = events.setdefault(name, {"subtitle": "subtitles.lineworks." + name, "sounds": []})
    stem = f"grid/{name}_{len(event['sounds'])}"
    event["sounds"].append("lineworks:" + stem)
    if not loop:
        wave[-882:] *= np.linspace(1, 0, 882)
    pcm = (.78 * wave / np.max(np.abs(wave))).astype("<f4")
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(rate), "-ac", "1",
                    "-i", "-", "-c:a", "libvorbis", "-q:a", "5", str(root / "sounds" / (stem + ".ogg"))],
                   input=pcm.tobytes(), check=True)


def strike(t, start, hz, decay):
    u = np.maximum(0, t - start)
    body = sum(g * tone(u, hz * h) * np.exp(-u * h**.5 / decay)
               for g, h in [(1, 1), (.67, 1.62), (.44, 3.85), (.2, 7.18)])
    return body + .85 * noise(t, 800, 8700) * np.exp(-u / .011) * (u > 0)


def arc(t, start, duration):
    u = np.maximum(0, t - start)
    return (noise(t, 900, 9300) * (.24 + tone(u, 50)**8) + .32 * tone(u, 200)) * (
        (u > 0) * np.exp(-u / duration))


t = time(.68)
for _ in range(3):
    k = random.uniform(.95, 1.05)
    save("knife_close", .48 * strike(t, .002, 570*k, .045) + strike(t, .093, 129*k, .104)
         + .47 * strike(t, .117, 311*k, .12) + .36 * arc(t, .082, .032))
    save("knife_open", strike(t, .006, 240*k, .068) + .8 * arc(t, .019, .055)
         + .68 * strike(t, .146, 178*k, .09))
    save("breaker", strike(t, .001, 394*k, .03) + strike(t, .036, 164*k, .062)
         + .32 * strike(t, .065, 658*k, .04))
    save("attach", strike(t, .005, 441*k, .052) + .65 * strike(t, .075, 214*k, .094)
         + .38 * tone(t, 143*k) * np.exp(-t / .23))
    save("snip", strike(t, .002, 742*k, .032) + .44 * strike(t, .043, 282*k, .05)
         + .38 * tone(t, k*(440-320*t)) * np.exp(-t/.13))
    save("overload", arc(t, .002, .09) + .58 * arc(t, random.uniform(.05, .12), .035)
         + .6 * tone(t, 100) * np.exp(-t/.082))
    save("flashover", arc(t, .003, .12) + .8 * strike(t, .015, 74*k, .16)
         + noise(t, 55, 370) * .45 * np.exp(-t/.19))

# Частоты кратны концу цикла. Сердечник гудит на удвоенной частоте сети.
t = time(6)
save("transformer", (tone(t, 100) + .42*tone(t, 200) + .18*tone(t, 300) + .09*tone(t, 600))
     * (.9 + .07*tone(t, .5)) + .15*noise(t, 90, 800) * (1 + .25*tone(t, 17)), True)
save("corona", .32*tone(t, 100) + .27*tone(t, 150) + .15*tone(t, 350)
     + (.27*noise(t, 500, 3800) + .08*noise(t, 3200, 8400))
     * (.6 + .4*tone(t, 50)**6) * (.8 + .18*tone(t, 1/3)), True)
(root / "sounds.json").write_text(json.dumps(events, indent=2) + "\n")
