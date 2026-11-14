#!/usr/bin/env python3
"""Genera los dos sonidos de la app (solo librería estándar de Python):
  assets/sonidos/vm_sirena.wav           sirena de emergencia (se repite sin cortes)
  assets/sonidos/vm_alarma_medicina.wav  alarma de despertador para las medicinas (se repite sin cortes)
Se copian a android/app/src/main/res/raw/ con scripts/patch-android.mjs.
Los nombres van en minúsculas y con guion bajo, como pide Android para los recursos."""
import math, struct, wave, os

SR = 22050
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'assets', 'sonidos')


def guardar(nombre, muestras):
    os.makedirs(OUT, exist_ok=True)
    with wave.open(os.path.join(OUT, nombre), 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(b''.join(struct.pack('<h', max(-32767, min(32767, int(round(s * 32767))))) for s in muestras))


def sirena():
    """Lamento de ambulancia: el tono sube y baja entre ~700 y ~1600 Hz, 4 ciclos de 1.6 s."""
    ciclos, periodo = 4, 1.6
    total = int(SR * ciclos * periodo)
    f_min, f_max = 700.0, 1600.0

    def frec(t):  # triángulo suave (seno) entre f_min y f_max
        return f_min + (f_max - f_min) * (0.5 - 0.5 * math.cos(2 * math.pi * t / periodo))

    # fase acumulada; se ajusta la escala para que la fase final sea múltiplo exacto de 2π (sin "clic" al repetir)
    fase, fases = 0.0, []
    for n in range(total):
        fases.append(fase)
        fase += 2 * math.pi * frec(n / SR) / SR
    k = round(fase / (2 * math.pi))
    escala = (k * 2 * math.pi) / fase
    out = []
    for n in range(total):
        p = fases[n] * escala
        # fundamental + armónicos impares (suena más "fuerte") y recorte suave
        x = math.sin(p) + 0.45 * math.sin(3 * p) + 0.22 * math.sin(5 * p)
        out.append(math.tanh(1.6 * x) * 0.92)
    return out


def alarma():
    """Despertador digital: 4 pitidos rápidos y una pausa; 2.4 s que se repiten."""
    total = int(SR * 2.4)
    out = [0.0] * total
    pitido, hueco = 0.14, 0.09
    notas = [1760.0, 2093.0, 1760.0, 2093.0]
    t0 = 0.0
    for f in notas:
        ini, fin = int(t0 * SR), int((t0 + pitido) * SR)
        for n in range(ini, fin):
            t = (n - ini) / SR
            env = min(1.0, t / 0.006, (pitido - t) / 0.010)       # entrada y salida suaves (sin clics)
            x = math.sin(2 * math.pi * f * t) + 0.5 * math.sin(2 * math.pi * 2 * f * t)
            out[n] = math.tanh(1.4 * x) * env * 0.9
        t0 += pitido + hueco
    return out


if __name__ == '__main__':
    guardar('vm_sirena.wav', sirena())
    guardar('vm_alarma_medicina.wav', alarma())
    for f in sorted(os.listdir(OUT)):
        print(f, os.path.getsize(os.path.join(OUT, f)) // 1024, 'KB')
