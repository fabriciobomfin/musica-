#!/usr/bin/env python3
"""Gera o ícone do Sol Player: sol âmbar limpo em PNG transparente.

Render analítico (SDF em float, supersampling 2x: 2048 -> 1024):
- 12 raios perfeitamente simétricos (longo/curto alternados, pontas
  arredondadas, pares opostos idênticos);
- disco com gradiente radial âmbar e brilho especular discreto;
- SEM glow: transparência limpa (cantos/bordas com alpha 0, nenhum halo;
  glow translúcido vira círculo visível em visualizadores de PNG);
- sombra suave mínima para contraste sobre papel de parede claro;
- dither de +-0,5 LSB no alpha para não dar banding no glow.
"""
import math
import os

import numpy as np
from PIL import Image, ImageFilter

WORK = 2048          # resolução de trabalho (supersampling 2x)
OUT = 1024


def smoothstep(edge0, edge1, x):
    t = np.clip((x - edge0) / (edge1 - edge0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def lerp_color(stops, t):
    """stops: [(pos, (r,g,b)), ...]; t: array float 0..1 -> array (...,3) float."""
    t = np.clip(t, 0.0, 1.0)
    out = np.empty(t.shape + (3,), dtype=np.float32)
    for c in range(3):
        xs = [s[0] for s in stops]
        ys = [s[1][c] for s in stops]
        out[..., c] = np.interp(t, xs, ys)
    return out


def to_rgba(rgb, alpha):
    """rgb float (H,W,3) 0..255, alpha float (H,W) 0..1 -> PIL RGBA."""
    a = np.clip(alpha, 0.0, 1.0) * 255.0
    # dither só onde já há alpha (não suja a área transparente)
    rng = np.random.default_rng(42)
    a = a + np.where(a > 0.5, rng.random(a.shape, dtype=np.float32) - 0.5, 0.0)
    img = np.dstack([np.clip(rgb, 0, 255), np.clip(a, 0, 255)]).astype(np.uint8)
    # moldura externa sempre alpha 0
    img[:2, :, 3] = 0
    img[-2:, :, 3] = 0
    img[:, :2, 3] = 0
    img[:, -2:, 3] = 0
    return Image.fromarray(img, "RGBA")


def render(sun_diameter_ratio):
    """sun_diameter_ratio: fração do canvas ocupada pelo sol (ponta a ponta)."""
    S = WORK
    c = S / 2.0
    total_r = S * sun_diameter_ratio / 2.0
    disc_r = total_r * 0.50

    yy, xx = np.mgrid[0:S, 0:S].astype(np.float32)
    x = xx - c + 0.5
    y = yy - c + 0.5
    r = np.hypot(x, y)

    aa = 1.4  # largura da transição anti-aliasing (px na resolução de trabalho)

    # canvas totalmente transparente (sem glow/halo)
    canvas = Image.new("RGBA", (S, S), (0, 0, 0, 0))

    # --- raios: SDF de cápsula afunilada, 12x simétricos ---
    ray_sdf = np.full((S, S), 1e9, dtype=np.float32)
    r_start = disc_r * 0.55
    for i in range(12):
        long_ray = i % 2 == 0
        length = total_r * (1.0 if long_ray else 0.82)
        base_hw = total_r * (0.088 if long_ray else 0.078)
        tip_hw = total_r * (0.064 if long_ray else 0.056)
        r_end = length - tip_hw  # centro da ponta arredondada
        ang = math.radians(-90 + i * 30)
        ca, sa = math.cos(ang), math.sin(ang)
        u = x * ca + y * sa          # ao longo do raio
        v = -x * sa + y * ca         # perpendicular
        t = np.clip((u - r_start) / (r_end - r_start), 0.0, 1.0)
        u_c = r_start + t * (r_end - r_start)
        dist = np.hypot(u - u_c, v)
        radius = base_hw + (tip_hw - base_hw) * t
        ray_sdf = np.minimum(ray_sdf, dist - radius)

    ray_alpha = 1.0 - smoothstep(-aa, aa, ray_sdf)
    ray_rgb = lerp_color(
        [(0.0, (255, 214, 92)), (0.55, (255, 192, 60)), (1.0, (245, 158, 11))],
        r / total_r,
    )
    # contorno quente discreto na borda (definição sobre fundo claro)
    edge = smoothstep(-aa * 2.2, 0.0, ray_sdf) * (1.0 - smoothstep(0.0, aa, ray_sdf))
    ray_rgb = ray_rgb * (1.0 - 0.30 * edge[..., None]) + \
        np.array([194, 106, 0], dtype=np.float32) * (0.30 * edge[..., None])

    # --- disco ---
    disc_sdf = r - disc_r
    disc_alpha = 1.0 - smoothstep(-aa, aa, disc_sdf)
    hx, hy = -0.32 * disc_r, -0.38 * disc_r
    disc_t = np.hypot(x - hx, y - hy) / (1.52 * disc_r)
    disc_rgb = lerp_color(
        [(0.0, (255, 240, 188)), (0.42, (255, 214, 108)),
         (0.76, (255, 180, 48)), (1.0, (238, 138, 10))],
        disc_t,
    )
    # brilho especular discreto (gaussiana elíptica, recortada pelo disco)
    spec = np.exp(-(((x - hx) / (0.46 * disc_r)) ** 2 +
                    ((y - hy) / (0.34 * disc_r)) ** 2))
    disc_rgb = disc_rgb + (255.0 - disc_rgb) * (0.28 * spec[..., None])
    d_edge = smoothstep(-aa * 2.2, 0.0, disc_sdf) * (1.0 - smoothstep(0.0, aa, disc_sdf))
    disc_rgb = disc_rgb * (1.0 - 0.28 * d_edge[..., None]) + \
        np.array([194, 106, 0], dtype=np.float32) * (0.28 * d_edge[..., None])

    # --- sombra suave do sol inteiro (ajuda em papel de parede claro) ---
    sun_alpha = np.maximum(ray_alpha, disc_alpha)
    shadow_mask = Image.fromarray((sun_alpha * 255).astype(np.uint8), "L")
    shadow_mask = shadow_mask.filter(ImageFilter.GaussianBlur(S * 0.009))
    shadow_a = np.asarray(shadow_mask).astype(np.float32) / 255.0 * 0.16
    shadow_a[shadow_a < 2.0 / 255.0] = 0.0       # corta a cauda do blur
    shadow_rgb = np.empty((S, S, 3), dtype=np.float32)
    shadow_rgb[:] = (60, 32, 0)
    shadow = to_rgba(shadow_rgb, shadow_a)
    dy = int(S * 0.012)
    shifted = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    shifted.alpha_composite(shadow, (0, dy))
    canvas.alpha_composite(shifted)

    canvas.alpha_composite(to_rgba(ray_rgb, ray_alpha))
    canvas.alpha_composite(to_rgba(disc_rgb, disc_alpha))

    out = np.asarray(canvas.resize((OUT, OUT), Image.LANCZOS)).copy()
    out[out[:, :, 3] >= 252, 3] = 255   # interior do sol totalmente opaco
    return Image.fromarray(out, "RGBA")


def check(img, name):
    a = np.asarray(img)[:, :, 3]
    border = np.concatenate([a[0], a[-1], a[:, 0], a[:, -1]])
    ys, xs = np.nonzero(a > 8)
    print(f"{name}: size={img.size} alpha_max={a.max()} "
          f"border_alpha_max={border.max()} "
          f"bbox_alpha>8=({xs.min()},{ys.min()})-({xs.max()},{ys.max()}) "
          f"ocupacao={(xs.max()-xs.min()+1)/img.width:.2%}")


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    res = os.path.join(root, "app/src/main/res")

    full = render(0.80)       # sol ~80% do canvas, margem transparente real
    adaptive = render(0.66)   # margem segura p/ máscara do adaptive icon
    check(full, "sol-icon.png")
    check(adaptive, "sol-icon-adaptive.png")
    full.save(os.path.join(here, "sol-icon.png"))
    adaptive.save(os.path.join(here, "sol-icon-adaptive.png"))

    os.makedirs(os.path.join(res, "drawable-nodpi"), exist_ok=True)
    adaptive.resize((432, 432), Image.LANCZOS).save(
        os.path.join(res, "drawable-nodpi/ic_launcher_foreground.png"))
    full.resize((192, 192), Image.LANCZOS).save(
        os.path.join(res, "drawable-nodpi/ic_sol_mark.png"))

    for folder, size in [("mipmap-mdpi", 48), ("mipmap-hdpi", 72),
                         ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144),
                         ("mipmap-xxxhdpi", 192)]:
        os.makedirs(os.path.join(res, folder), exist_ok=True)
        img = full.resize((size, size), Image.LANCZOS)
        img.save(os.path.join(res, folder, "ic_launcher.png"))
        img.save(os.path.join(res, folder, "ic_launcher_round.png"))
        print(folder, size)
    print("OK")


if __name__ == "__main__":
    main()
