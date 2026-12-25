"""ملامح NeMo نفسها: 80 نطاقًا كل 10 أجزاء من الألف، مطبّعة على الجملة."""
import numpy as np
RATE, HOP, WIN, FFT, MELS = 16000, 160, 400, 512, 80


def bank():
    f = np.linspace(0, RATE / 2, FFT // 2 + 1)
    def mel(h): return np.where(h < 1000, h / (200 / 3), 15 + np.log(np.maximum(h, 1e-9) / 1000) / (np.log(6.4) / 27))
    def hz(m): return np.where(m < 15, m * 200 / 3, 1000 * np.exp((np.log(6.4) / 27) * (m - 15)))
    p = hz(np.linspace(mel(np.float64(0)), mel(np.float64(RATE / 2)), MELS + 2))
    up = (f[None] - p[:-2, None]) / (p[1:-1] - p[:-2])[:, None]; down = (p[2:, None] - f[None]) / (p[2:] - p[1:-1])[:, None]
    return (np.maximum(0, np.minimum(up, down)) * (2 / (p[2:] - p[:-2]))[:, None]).astype(np.float32)


BANK = bank()
WINDOW = np.pad(np.hanning(WIN), (FFT - WIN) // 2).astype(np.float32)


def raw(x):
    """[frames, 80] قبل التطبيع."""
    x = np.concatenate([x[:1], x[1:] - .97 * x[:-1]]).astype(np.float32)
    x = np.pad(x, FFT // 2)
    n = (len(x) - FFT) // HOP + 1
    fr = np.lib.stride_tricks.sliding_window_view(x, FFT)[::HOP][:n] * WINDOW
    return np.log((np.abs(np.fft.rfft(fr, axis=1)) ** 2).astype(np.float32) @ BANK.T + 2.0 ** -24)


def features(x):
    y = raw(x)[: len(x) // HOP]
    return (y - y.mean(0)) / (y.std(0, ddof=1) + 1e-5)
