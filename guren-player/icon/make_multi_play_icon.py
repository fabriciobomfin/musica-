#!/usr/bin/env python3
"""Gera os ícones do Multi Play a partir da arte escolhida pelo Fabricio
em 20/12/2026 (opção 2: chama/caveira vermelha sobre degradê radial
vermelho escuro para preto, efeito brasa). Substitui o fundo marrom
antigo, que ele achava feio.

Saídas:
- res/mipmap-*/ic_launcher.png        arte cheia, cantos arredondados
- res/mipmap-*/ic_launcher_round.png  arte cheia, recorte circular
- res/drawable-nodpi/ic_launcher_foreground.png
    arte inteira reduzida (64% do canvas de 108dp) com bordas
    suavizadas, para o símbolo caber na zona segura adaptativa
    (66dp) sem corte e fundir no fundo degradê
    (res/drawable/ic_launcher_background.xml).
- res/drawable-nodpi/ic_launcher_monochrome.png
    silhueta do símbolo (visor e nariz vazados) na mesma posição.
- res/drawable-nodpi/ic_app_icon.png  ícone dentro do app (topo,
    barra lateral e widget): arte cheia com cantos arredondados.
"""
from PIL import Image, ImageDraw, ImageFilter
import numpy as np
import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                   "multi-play-icon-opcao2.png")
art = Image.open(SRC).convert("RGB")

# Escala da arte no canvas adaptativo: símbolo ocupa ~95% da altura
# da arte; 0.64 * 0.95 = 61% do canvas = zona segura de 66/108dp.
ADAPTIVE_SCALE = 0.64


def rounded(img, radius_frac=0.20):
    s = img.size[0]
    m = Image.new("L", (s, s), 0)
    ImageDraw.Draw(m).rounded_rectangle(
        (0, 0, s - 1, s - 1), radius=int(s * radius_frac), fill=255)
    out = img.convert("RGBA")
    out.putalpha(m)
    return out


def circle(img):
    s = img.size[0]
    m = Image.new("L", (s, s), 0)
    ImageDraw.Draw(m).ellipse((0, 0, s - 1, s - 1), fill=255)
    out = img.convert("RGBA")
    out.putalpha(m)
    return out


def foreground(size=432, scale=ADAPTIVE_SCALE, feather_frac=0.10):
    inner = int(size * scale)
    img = art.resize((inner, inner), Image.LANCZOS).convert("RGBA")
    f = max(1, int(inner * feather_frac))
    ramp = np.ones(inner, np.float32)
    ramp[:f] = np.linspace(0, 1, f)
    ramp[-f:] = np.linspace(1, 0, f)
    img.putalpha(Image.fromarray((np.outer(ramp, ramp) * 255)
                                  .astype(np.uint8)))
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.alpha_composite(img, ((size - inner) // 2,
                                 (size - inner) // 2))
    return canvas


def monochrome(size=432, scale=ADAPTIVE_SCALE):
    a = np.asarray(art).astype(np.int16)
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    mx = np.maximum(g, b)
    mn = np.minimum(np.minimum(r, g), b)
    # Símbolo vermelho; nariz branco e visor preto ficam vazados.
    core = (r > 180) & (r > 3.0 * mx) & (mn <= 140)
    from scipy import ndimage
    lab, n = ndimage.label(core)
    sizes = ndimage.sum(core, lab, range(1, n + 1))
    keep = np.zeros(n + 1, bool)
    keep[1:] = sizes > 2000  # fora brasas/fagulhas soltas
    mask = Image.fromarray((keep[lab] * 255).astype(np.uint8))
    inner = int(size * scale)
    mask = mask.resize((inner, inner), Image.LANCZOS)
    mask = mask.filter(ImageFilter.GaussianBlur(0.6))
    canvas = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    alpha = Image.new("L", (size, size), 0)
    alpha.paste(mask, ((size - inner) // 2, (size - inner) // 2))
    canvas.putalpha(alpha)
    return canvas


def save(img, *parts):
    path = os.path.join(ROOT, *parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, optimize=True)
    print(path, img.size)


def main():
    for density, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                          ("xxhdpi", 144), ("xxxhdpi", 192)]:
        full = art.resize((size, size), Image.LANCZOS)
        save(rounded(full), "app/src/main/res",
             f"mipmap-{density}", "ic_launcher.png")
        save(circle(full), "app/src/main/res",
             f"mipmap-{density}", "ic_launcher_round.png")
    save(foreground(), "app/src/main/res/drawable-nodpi",
         "ic_launcher_foreground.png")
    save(monochrome(), "app/src/main/res/drawable-nodpi",
         "ic_launcher_monochrome.png")
    tile = rounded(art.resize((432, 432), Image.LANCZOS))
    save(tile, "app/src/main/res/drawable-nodpi", "ic_app_icon.png")


if __name__ == "__main__":
    main()
