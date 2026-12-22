#!/usr/bin/env python3
"""Generate small synthetic "hard" scanned PDFs used to test SolutPDF locally and in CI.

Every fixture is an image-only PDF (no text layer) made to be awkward on purpose:
skew, low resolution, JPEG artifacts, noise, two-column layout, accents, Arabic.

Usage: python3 tools/make_fixtures.py [outdir]
"""
from __future__ import annotations

import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "fixtures"

FONT_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FONT_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
AR_CANDIDATES = [
    "/usr/share/fonts/truetype/noto/NotoNaskhArabic-Regular.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
]
W, H = 1240, 1754  # A4 @ 150 dpi


def font(path: str, size: int, raqm: bool = False):
    if raqm:
        try:
            return ImageFont.truetype(path, size, layout_engine=ImageFont.Layout.RAQM)
        except Exception:
            pass
    return ImageFont.truetype(path, size)


def wrap(draw: ImageDraw.ImageDraw, text: str, fnt, max_w: int) -> list[str]:
    out: list[str] = []
    for para in text.split("\n"):
        words = para.split(" ")
        line = ""
        for w in words:
            cand = (line + " " + w).strip()
            if draw.textlength(cand, font=fnt) <= max_w:
                line = cand
            else:
                if line:
                    out.append(line)
                line = w
        out.append(line)
    return out


def write_block(draw, x: int, y: int, text: str, fnt, max_w: int, line_h: int) -> int:
    for line in wrap(draw, text, fnt, max_w):
        draw.text((x, y), line, font=fnt, fill=18)
        y += line_h
    return y


def degrade(img: Image.Image, angle: float, noise: float, jpeg_q: int, blur: float) -> Image.Image:
    if angle:
        img = img.rotate(angle, resample=Image.BICUBIC, expand=False, fillcolor=245)
    if blur:
        img = img.filter(ImageFilter.GaussianBlur(blur))
    img = img.convert("L")
    if noise:
        px = img.load()
        rnd = random.Random(42)
        for _ in range(int(img.width * img.height * noise)):
            x = rnd.randrange(img.width)
            y = rnd.randrange(img.height)
            v = px[x, y] + rnd.randint(-70, 70)
            px[x, y] = max(0, min(255, v))
    import io

    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=jpeg_q)
    buf.seek(0)
    return Image.open(buf).convert("RGB")


def page_en_1() -> Image.Image:
    img = Image.new("RGB", (W, H), 250)
    d = ImageDraw.Draw(img)
    fb = font(FONT_BOLD, 44)
    fr = font(FONT_REG, 28)
    y = 150
    y = write_block(d, 110, y, "SolutPDF test document", fb, W - 220, 62)
    y += 30
    body = (
        "Local OCR should read this scanned page without any network connection. "
        "The quick brown fox jumps over the lazy dog. Invoices, contracts and lecture "
        "notes can all be turned into searchable text.\n"
        "A second paragraph checks that several rows are grouped into lines correctly, "
        "and that the reading order goes from top to bottom."
    )
    y = write_block(d, 110, y, body, fr, W - 220, 42)
    y += 40
    y = write_block(d, 110, y, "Invoice No: 2026-0142    Date: 22 December 2026    Total: 1,480.50 MAD    Status: Paid in full", fr, W - 220, 42)
    return img


def page_en_2() -> Image.Image:
    img = Image.new("RGB", (W, H), 252)
    d = ImageDraw.Draw(img)
    fb = font(FONT_BOLD, 34)
    fr = font(FONT_REG, 26)
    d.text((110, 140), "Checklist", font=fb, fill=10)
    lines = [
        "1. Open the scanned PDF in SolutPDF.",
        "2. Choose Convert whole PDF to searchable PDF.",
        "3. Wait for the page by page OCR to finish.",
        "4. Search for invoice number 2026-0142 in the result.",
        "5. Every page is processed locally on this device.",
    ]
    y = 220
    for line in lines:
        d.text((110, y), line, font=fr, fill=15)
        y += 52
    return img


def page_fr_2col() -> Image.Image:
    img = Image.new("RGB", (W, H), 248)
    d = ImageDraw.Draw(img)
    fb = font(FONT_BOLD, 40)
    fr = font(FONT_REG, 25)
    d.text((100, 110), "Rapport d'activité — Décembre 2026", font=fb, fill=12)
    col_w = 480
    left = (
        "La reconnaissance optique de caractères transforme une image de document en texte "
        "sélectionnable. Les accents français doivent être reconnus correctement : é, è, ê, à, ç, "
        "œuvre, naïve, déjà vu.\n"
        "Le traitement reste entièrement local : aucune donnée ne quitte l'appareil."
    )
    right = (
        "Deuxième colonne : l'ordre de lecture doit être respecté. Les numéros comme 4 250,75 € "
        "ou 12/2026 doivent rester lisibles.\n"
        "Un document numérisé de mauvaise qualité peut être incliné, flou ou bruité ; le pipeline "
        "doit malgré tout produire un texte exploitable."
    )
    write_block(d, 90, 240, left, fr, col_w, 38)
    write_block(d, 660, 240, right, fr, col_w, 38)
    return img


def page_ar() -> Image.Image | None:
    ar_font = next((p for p in AR_CANDIDATES if Path(p).is_file()), None)
    if not ar_font:
        return None
    try:
        font(ar_font, 28, raqm=True)
    except Exception:
        pass
    img = Image.new("RGB", (W, H), 250)
    d = ImageDraw.Draw(img)
    fb = font(ar_font, 42, raqm=True)
    fr = font(ar_font, 28, raqm=True)
    lines = [
        "وثيقة تجريبية للتعرف الضوئي على الحروف",
        "يجب أن يعمل التعرف على النصوص باللغة العربية محليا دون اتصال بالإنترنت.",
        "الملفات الممسوحة ضوئيا تحتاج إلى طبقة نصية قابلة للبحث.",
    ]
    y = 200
    for i, line in enumerate(lines):
        d.text((W - 110, y), line, font=fb if i == 0 else fr, fill=10, anchor="ra")
        y += 80
    return img


def save_pdf(pages: list[Image.Image], path: Path, jpeg_q: int = 60, angle: float = 1.0, noise: float = 0.002, blur: float = 0.4) -> None:
    out_pages = [degrade(p, angle=angle * (1 if i % 2 == 0 else -0.6), noise=noise, jpeg_q=jpeg_q, blur=blur) for i, p in enumerate(pages)]
    out_pages[0].save(path, "PDF", save_all=True, append_images=out_pages[1:], resolution=150.0, quality=jpeg_q)
    print(f"wrote {path} ({path.stat().st_size/1024:.0f} KB, {len(out_pages)} page(s))")


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    save_pdf([page_en_1(), page_en_2()], OUT / "scan_en.pdf", jpeg_q=55, angle=1.0)
    # low quality fax-like French two-column page
    save_pdf([page_fr_2col()], OUT / "scan_fr_2col.pdf", jpeg_q=38, angle=1.4, noise=0.004, blur=0.7)
    ar = page_ar()
    if ar is not None:
        save_pdf([ar], OUT / "scan_ar.pdf", jpeg_q=60, angle=0.6, noise=0.002, blur=0.3)
    else:
        print("skipping Arabic fixture (no Arabic-capable font found)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
