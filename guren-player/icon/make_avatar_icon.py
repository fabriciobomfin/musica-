#!/usr/bin/env python3
"""Adapta o sol do avatar do Sol (Muse) para ícone do Sol Player 1.9.0.

Remove o fundo branco por flood-fill a partir das bordas (só o branco
conectado à borda some; brilhos claros dentro da esfera ficam), com
feather e descontaminação da franja branca. Gera:
- icon/sol-player-icon-avatar.png  1024px, fundo escuro elegante
- res/drawable-nodpi/ic_launcher_foreground.png 432px transparente
  (sol a ~63% do canvas: raios dentro da zona segura adaptativa)
- res/drawable-nodpi/ic_sol_mark.png  transparente (cabeçalho/widget)
- mipmaps legados (fundo escuro + sol) e round (círculo escuro + sol)
"""
import os
from collections import deque

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.expanduser(
    "~/workspace/avatars/avatar-1796829617918529852-0.webp")
RES = os.path.join(ROOT, "app/src/main/res")


def cutout():
    im = Image.open(SRC).convert("RGB")
    a = np.asarray(im).astype(np.int16)
    h, w, _ = a.shape
    # Branco/quase branco e pouco saturado = candidato a fundo.
    mx = a.max(axis=2)
    mn = a.min(axis=2)
    cand = (mn > 225) & ((mx - mn) < 28)
    bg = np.zeros((h, w), dtype=bool)
    dq = deque()
    for x in range(w):
        for y in (0, h - 1):
            if cand[y, x] and not bg[y, x]:
                bg[y, x] = True
                dq.append((y, x))
    for y in range(h):
        for x in (0, w - 1):
            if cand[y, x] and not bg[y, x]:
                bg[y, x] = True
                dq.append((y, x))
    while dq:
        y, x = dq.popleft()
        for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            ny, nx = y + dy, x + dx
            if 0 <= ny < h and 0 <= nx < w and cand[ny, nx] and not bg[ny, nx]:
                bg[ny, nx] = True
                dq.append((ny, nx))
    alpha = np.where(bg, 0, 255).astype(np.uint8)
    alpha_im = Image.fromarray(alpha, "L").filter(ImageFilter.GaussianBlur(1.2))
    alpha = np.asarray(alpha_im).astype(np.float32) / 255.0
    # Descontamina a franja: desfaz a mistura com branco nas bordas.
    rgb = np.asarray(im).astype(np.float32)
    safe = np.maximum(alpha, 0.001)[..., None]
    rgb = np.clip((rgb - (1 - safe) * 255.0) / safe, 0, 255)
    out = np.dstack([rgb, alpha * 255]).astype(np.uint8)
    sun = Image.fromarray(out, "RGBA")
    bbox = sun.getchannel("A").getbbox()
    sun = sun.crop(bbox)
    # Quadrado centrado com respiro mínimo.
    side = max(sun.size)
    sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    sq.paste(sun, ((side - sun.width) // 2, (side - sun.height) // 2), sun)
    return sq


def dark_bg(size, round_mask=False):
    """Fundo escuro quente com brilho radial dourado atrás do sol."""
    yy, xx = np.mgrid[0:size, 0:size].astype(np.float32)
    cx = cy = size / 2
    d = np.sqrt((xx - cx) ** 2 + (yy - cy) ** 2) / (size * 0.72)
    glow = np.clip(1 - d, 0, 1) ** 2
    base = np.array([10, 9, 14], dtype=np.float32)      # quase preto
    warm = np.array([64, 38, 10], dtype=np.float32)     # brilho âmbar
    img = base[None, None, :] + (warm - base)[None, None, :] * glow[..., None]
    out = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8), "RGB").convert("RGBA")
    if round_mask:
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size, size], fill=255)
        out.putalpha(mask)
    return out


def compose(sun, size, sun_frac, bg=True, round_mask=False):
    canvas = dark_bg(size, round_mask) if bg else Image.new(
        "RGBA", (size, size), (0, 0, 0, 0))
    target = int(size * sun_frac)
    s = sun.resize((target, target), Image.LANCZOS)
    pos = (size - target) // 2
    canvas.alpha_composite(s, (pos, pos))
    return canvas


def main():
    sun = cutout()
    sun.save(os.path.join(ROOT, "icon/sol-avatar-cutout.png"))
    # Ícone final 1024 (para mostrar): fundo escuro + sol grande.
    compose(sun, 1024, 0.86).save(
        os.path.join(ROOT, "icon/sol-player-icon-avatar.png"))
    # Foreground adaptativo: transparente, sol na zona segura (~63%).
    compose(sun, 432, 0.80, bg=False).save(
        os.path.join(RES, "drawable-nodpi/ic_launcher_foreground.png"))
    # Marca do cabeçalho/widget: sol transparente bem presente.
    compose(sun, 384, 0.98, bg=False).save(
        os.path.join(RES, "drawable-nodpi/ic_sol_mark.png"))
    # Mipmaps legados.
    for folder, size in [("mipmap-mdpi", 48), ("mipmap-hdpi", 72),
                         ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144),
                         ("mipmap-xxxhdpi", 192)]:
        compose(sun, size, 0.84).save(os.path.join(RES, folder, "ic_launcher.png"))
        compose(sun, size, 0.80, round_mask=True).save(
            os.path.join(RES, folder, "ic_launcher_round.png"))
    print("ícone gerado a partir de", SRC)


if __name__ == "__main__":
    main()
