#!/usr/bin/env python3
"""
Reproducible Brand Asset Generator for Smart Notes (Android + Web PWA).

Single Source of Truth:
  - branding/logo_master.svg
  - branding/logo_monochrome.svg

Generates:
  1. branding/logo_1024.png
  2. Android fallback mipmap PNGs (mdpi, hdpi, xhdpi, xxhdpi, xxxhdpi):
     ic_launcher.png + circular ic_launcher_round.png
  3. Web & PWA assets in apps/companion-web/public/:
     icon.svg, favicon.ico (16/32/48), apple-touch-icon.png (180x180),
     icon-192.png, icon-512.png, icon-512-maskable.png
"""

from __future__ import annotations

import io
import shutil
import subprocess
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
MASTER_SVG = ROOT / "branding" / "logo_master.svg"
LOGO_1024 = ROOT / "branding" / "logo_1024.png"
ANDROID_RES = ROOT / "apps" / "android-tablet" / "app" / "src" / "main" / "res"
WEB_PUBLIC = ROOT / "apps" / "companion-web" / "public"

ANDROID_MIPMAPS = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def render_svg_to_png_bytes(svg_path: Path, size: int) -> bytes:
    """Render SVG to PNG bytes using cairosvg (preferred) or inkscape fallback."""
    try:
        import cairosvg  # type: ignore

        return cairosvg.svg2png(url=str(svg_path), output_width=size, output_height=size)
    except Exception:
        tmp_out = svg_path.parent / f".tmp_{size}.png"
        subprocess.run(
            ["inkscape", str(svg_path), "--export-type=png", f"--export-width={size}", f"--export-height={size}", f"--export-filename={tmp_out}"],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        data = tmp_out.read_bytes()
        tmp_out.unlink(missing_ok=True)
        return data


def apply_circle_mask(img: Image.Image) -> Image.Image:
    size = img.size[0]
    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    draw.ellipse((0, 0, size - 1, size - 1), fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def make_maskable_icon(base_img: Image.Image, target_size: int = 512) -> Image.Image:
    """Place icon inside 80% safe zone on #0D0E12 dark background for PWA maskable icons."""
    canvas = Image.new("RGBA", (target_size, target_size), (13, 14, 18, 255))
    inner_size = int(target_size * 0.80)
    resized = base_img.resize((inner_size, inner_size), Image.Resampling.LANCZOS)
    offset = (target_size - inner_size) // 2
    canvas.paste(resized, (offset, offset), resized)
    return canvas


def main() -> None:
    if not MASTER_SVG.exists():
        raise FileNotFoundError(f"Master SVG not found: {MASTER_SVG}")

    print(f"[BrandGen] Rendering {MASTER_SVG} -> 1024x1024 master PNG...")
    png_1024_bytes = render_svg_to_png_bytes(MASTER_SVG, 1024)
    LOGO_1024.write_bytes(png_1024_bytes)
    master_img = Image.open(io.BytesIO(png_1024_bytes)).convert("RGBA")
    print(f"  ✓ {LOGO_1024.relative_to(ROOT)} ({LOGO_1024.stat().st_size} bytes)")

    # 1. Android mipmap fallback icons
    for folder, px in ANDROID_MIPMAPS.items():
        out_dir = ANDROID_RES / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        resized = master_img.resize((px, px), Image.Resampling.LANCZOS)
        square_path = out_dir / "ic_launcher.png"
        round_path = out_dir / "ic_launcher_round.png"
        resized.save(square_path, format="PNG", optimize=True)
        apply_circle_mask(resized).save(round_path, format="PNG", optimize=True)
        print(f"  ✓ Android {folder} ({px}x{px})")

    # 2. Web & PWA assets
    WEB_PUBLIC.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(MASTER_SVG, WEB_PUBLIC / "icon.svg")

    for name, px in [
        ("apple-touch-icon.png", 180),
        ("icon-192.png", 192),
        ("icon-512.png", 512),
    ]:
        out_path = WEB_PUBLIC / name
        master_img.resize((px, px), Image.Resampling.LANCZOS).save(out_path, format="PNG", optimize=True)
        print(f"  ✓ Web {out_path.relative_to(ROOT)} ({px}x{px})")

    maskable_path = WEB_PUBLIC / "icon-512-maskable.png"
    make_maskable_icon(master_img, 512).save(maskable_path, format="PNG", optimize=True)
    print(f"  ✓ Web {maskable_path.relative_to(ROOT)} (512x512 maskable)")

    favicon_path = WEB_PUBLIC / "favicon.ico"
    master_img.save(
        favicon_path,
        format="ICO",
        sizes=[(16, 16), (32, 32), (48, 48)],
    )
    print(f"  ✓ Web {favicon_path.relative_to(ROOT)} (16/32/48 multi-size ICO)")
    print("[BrandGen] All brand assets generated cleanly!")


if __name__ == "__main__":
    main()
