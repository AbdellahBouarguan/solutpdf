# ADR 0004 — Lossless text layer, page rotation and what testing changed

- Status: accepted
- Date: 2026-12-22

## Context

Two features interact in non-obvious ways: (1) a `/Rotate` 90/180/270 page displays a scan that is
sideways or upside down, and (2) the page-orientation classifier makes OCR read it upright. When
writing the invisible text layer, every OCR box (originally in the rendered display image) has to
be mapped to PDF user space of the un-rotated page so that the invisible run lies exactly on top
of the visible glyphs, in every PDF viewer.

## Decision

1. **Keep original pages, append invisible text.** Open the source with PDFBox, embed a subset of
   DejaVu Sans (`PDType0Font`, Identity-H, ToUnicode), and append one `BT … ET` block per OCR line
   in `PDPageContentStream.APPEND` mode with `RenderingMode.NEITHER` (PDF `3 Tr`). Horizontal
   scaling (`Tz`) stretches each run to the OCR box width; the font size is 0.8 × box thickness.
   Pages already having native text are not touched at all. If a PDF cannot be loaded, nothing is
   written (the caller reports the error).
2. **Shared `TextLayerMath.place(box corners …)`.** Works from the oriented OCR box (TL → TR
   direction, BL for thickness), not from axis-aligned bounds, so vertical (sideways scan) and
   skewed lines are placed correctly. It converts image px → displayed page points (CropBox and
   /Rotate aware) → user space:
   - 0°: `(dx, H − dy)`, 90°: `(dy, dx)`, 180°: `(W − dx, dy)`, 270°: `(W − dy, H − dx)`
   The text angle in user space is derived by mapping a small direction vector through the same
   transform: horizontal displayed text becomes horizontal for 0/180 and vertical in user space for
   90/270; a sideways displayed line on a 90° page becomes horizontal.
3. **Keep two boxes per line.** `OcrLine.box` is in the original rendered image (for the text
   layer); `OcrLine.layoutBox` is in the upright OCR frame (for reading order and TXT formatting).
   After a 90/180/270 page correction, `box` is the inverse-rotated corner list.
4. **Text sanitisation.** NFKC + `font.hasGlyph(codePoint)` filtering keeps Latin/Arabic/Greek/
   Cyrillic; characters the font cannot draw are skipped (not replaced by boxes).

## What testing changed (keep these as regression tests)

- **AWT `FileDialog` was blank on KDE/Wayland** (XWayland) — replaced by a Compose in-app file
  browser with a path bar, used identically on Windows and Linux.
- **Line classifier was skipped for normal horizontal lines** (`width/height ≥ 1.5` returned
  early) — fixed: run it on every crop.
- **/Rotate 180 mapping was vertically flipped in user space** (`H − dyTop` instead of `dyTop`).
  Found by an end-to-end test that paints the text layer red and measures whether red pixels sit on
  dark scan ink; it failed for 180° while looking plausible in code. The debug render is in the
  test history; rotated reading order was fixed by `layoutBox`.
- **Arabic recognition head emits visual order**; conversion to logical order keeps digit and Latin
  runs (`RtlText.visualToLogical`).
- **Page orientation classifier**: labels 0/90/180/270 equal the clockwise rotation of the page
  image; we apply `(360 − label) % 360` and require a ≥ 0.08 probability margin so ambiguous pages
  are left alone.

## Consequences

- 6 end-to-end tests + 16 unit tests guard: TXT accuracy, two-column order, Arabic order, digital
  pages untouched, text layer extractable and aligned on 0/90/180/270 pages.
- `pdftotext -bbox` is not used for geometric assertions (poppler reports rotated-page boxes in its
  own frame); the red-paint alignment test is renderer-independent.
