# SolutPDF

**Local, offline PDF → text for hard scanned PDFs** — Android phone, Windows and Linux desktop.
Built with Kotlin. No cloud, no account, no Python runtime, no Internet permission.

[![CI](https://github.com/AbdellahBouarguan/solutpdf/actions/workflows/ci.yml/badge.svg)](https://github.com/AbdellahBouarguan/solutpdf/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/AbdellahBouarguan/solutpdf)](https://github.com/AbdellahBouarguan/solutpdf/releases/latest)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

**Download page:** https://abdellahbouarguan.github.io/solutpdf/

<p align="center">
  <img src="docs/screenshots/android-home.png" width="220" alt="SolutPDF home">
  <img src="docs/screenshots/android-actions.png" width="220" alt="PDF preview">
  <img src="docs/screenshots/android-actions.png" width="220" alt="Convert actions">
  <img src="docs/screenshots/android-result.png" width="220" alt="Result and text preview">
  <img src="docs/screenshots/android-area.png" width="220" alt="Area OCR (Arabic)">
</p>

## What it does

- **Whole PDF → TXT** (fast; pages that already contain real text are copied as-is, not OCR'd)
- **Whole PDF → searchable PDF** (original pages stay untouched, an invisible text layer is aligned
  under the scanned words, like OCRmyPDF)
- **Select an area on a page → text** (drag a rectangle; copy or share the recognised text)
- Works on **image-only scans**: skew, noise, low quality JPEG, two columns, French accents,
  Arabic (right-to-left), sideways or upside-down pages
- **Never silently drops a page**: weak pages get retried once at a higher resolution and are then
  flagged for review in the report (mean confidence, notes)

| Platform | Package | Notes |
|---|---|---|
| Android 8+ (API 26+) | `SolutPDF-android-arm64.apk` | 64-bit ARM phones; OCR models bundled; no Internet permission |
| Windows 10/11 x64 | `SolutPDF-windows-x64.zip` (and `.msi` when available) | portable app image with its own Java runtime |
| Linux x64 | `SolutPDF-linux-x64.deb`, `SolutPDF-linux-x64.zip` | Debian/Ubuntu package or portable app image |

All four downloads are attached to the [latest release](https://github.com/AbdellahBouarguan/solutpdf/releases/latest)
with a `SHA256SUMS.txt` file.

## How it works

The pipeline distils the best ideas of five open projects into one small on-device engine:

```
 PDF ──► probe embedded text per page (PDFBox / PdfBox-Android)
          │
          ▼
        page audit  (char density, printability, garbage ratio)          ◄── pdfmux
          ├── real text? ──────────────────────────────► keep as-is (no OCR)
          └── scanned / broken
                │
                ▼
        render page 250–300 DPI (PdfRenderer / PDFBox)
                │
                ▼
        page orientation 0/90/180/270 (PP-LCNet doc_ori)                 ◄── OCRmyPDF --rotate-pages
                │
                ▼
        text detection DBNet (PP-OCRv6 small det) → connected components
        → PCA oriented boxes → unclip                                   ◄── PaddleOCR
                │
                ▼
        line orientation 0/180 (PP-LCNet textline_ori) → recognition
        (PP-OCRv5/6 rec, CTC, batched, dynamic width)                   ◄── PaddleOCR / RapidOCR
                │
                ▼
        reading order: recursive XY-cut (columns, title spanning, rows)  ◄── MinerU / Docling
        + Arabic visual → logical order fix
                │
                ▼
        self-heal: retry weak pages at higher resolution, flag REVIEW    ◄── pdfmux audit
                │
                ▼
        TXT  |  searchable PDF (invisible text layer at OCR boxes)  |  area text
```

### Ideas borrowed (no source code copied)

| Project | What SolutPDF takes from it |
|---|---|
| [pdfmux](https://github.com/NameetP/pdfmux) (MIT) | Per-page router + 4-signal quality audit, retry of weak pages with a stronger pass, review flags instead of silent drops |
| [OCRmyPDF](https://github.com/ocrmypdf/OCRmyPDF) (MPL-2.0) | Skip pages that already have text, keep the original pages and add only an invisible text layer aligned to the OCR boxes, page orientation |
| [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) (Apache-2.0) | PP-OCR detection → line classifier → CTC recognition pipeline and the official ONNX models (PP-OCRv6 / PP-OCRv5 mobile) |
| [MinerU](https://github.com/opendatalab/MinerU) | Tiered quality/effort profiles, ONNX CPU inference, reading-order and multi-column handling |
| [Docling](https://github.com/docling-project/docling) (MIT) | Page → lines → outputs document model, local-first processing (layout model and Markdown export are on the roadmap) |

### Models (Apache-2.0, official PaddlePaddle ONNX exports)

Fetched by `tools/fetch_models.py` from Hugging Face and pinned by SHA-256 in `models/manifest.json`
(models are never committed to git):

| Pack | Size | Role |
|---|---:|---|
| `det_small.onnx` (PP-OCRv6 small det) | 9.9 MB | text-line detection |
| `rec_latin.onnx` + dict | 8.0 MB | English / French / Latin scripts |
| `rec_arabic.onnx` + dict | 8.0 MB | Arabic (with visual → logical fix) |
| `rec_v6_small.onnx` + dict | 21.2 MB | Chinese / Japanese / Korean / 50+ languages (text output) |
| `doc_ori.onnx` (PP-LCNet x1_0 doc ori) | 6.8 MB | page orientation 0/90/180/270 |
| `cls_line.onnx` (PP-LCNet x0_25 textline ori) | 1.0 MB | upside-down text lines |

Extras used by the evaluation / future "Best" tier: `det_tiny`, `rec_v6_tiny`, `rec_en`, `det_medium`, `rec_v6_medium`.

## Using the apps

### Android

1. Install `SolutPDF-android-arm64.apk` (allow installation from the browser/file manager when asked).
2. Tap **Open PDF** (or share/open a PDF from any file manager or app with SolutPDF).
3. Pick the language (English/Français, العربية, or CJK/50+).
4. **Whole PDF → TXT** or **Whole PDF → searchable PDF**, choose where to save.
5. Or tap **Select area**, drag a rectangle on the page, then **OCR selected area → text**, and
   **Copy**/**Share** the text.

Measured on a Redmi 14C (Android 16, arm64): the 2-page synthetic scan fixture
(`fixtures/scan_en.pdf`) converted to TXT in **14.0 s** with mean confidence 0.99; searchable PDF
output was 133 KB for the 2 pages; peak memory ~205 MB PSS after conversions.

### Windows / Linux desktop

- **Windows**: unzip `SolutPDF-windows-x64.zip` and run `SolutPDF\SolutPDF.exe` (bundled runtime,
  no Java installation needed). If an `.msi` is published for the release, it can be used instead.
- **Linux**: `sudo apt install ./SolutPDF-linux-x64.deb` then start *SolutPDF* from the menu, or
  unzip `SolutPDF-linux-x64.zip` and run `SolutPDF/bin/SolutPDF`.
- The desktop app uses an in-app file browser (path bar + folder buttons) so it behaves the same on
  every desktop environment.

### Headless CLI (desktop jar / package)

```bash
# audit a PDF: which pages have real text, which need OCR
solutpdf info document.pdf

# whole PDF -> TXT
solutpdf convert document.pdf --txt document.txt --lang latin

# whole PDF -> searchable PDF (invisible text layer, original pages kept)
solutpdf convert document.pdf --pdf document-searchable.pdf --lang latin

# OCR an image or a region of an image
solutpdf ocr-image scan.png --out scan.txt --lang latin
solutpdf ocr-area scan.png --crop 100,200,800,300 --lang latin
```

`--lang` is `latin` (English/French), `arabic` or `multi`. Other options: `--dpi 300`,
`--max-side 3600`, `--force-ocr`, `--no-retry`, `--strict` (exit code 4 if a page needs review).
From the source tree use `./gradlew :desktop:cli --args="convert document.pdf --txt document.txt"`.

## Build from source

Requirements: JDK 21, Python 3.10+ with PyYAML (`pip install pyyaml`), curl, and for Android the
Android SDK (platform 36, build-tools 36.0.0).

```bash
# 1) fetch the OCR models into ./models (about 60 MB for --core)
python3 tools/fetch_models.py --core

# 2) tests: core logic + end-to-end OCR / searchable PDF / rotated-page alignment
./gradlew :core:test :desktop:test

# 3) desktop app
./gradlew :desktop:run                 # run from source
./gradlew :desktop:cli --args="convert fixtures/scan_en.pdf --txt out.txt"
./gradlew :desktop:createDistributable # app image (bundled JRE) with bundled models
./gradlew :desktop:packageDeb          # Linux .deb (needs fakeroot + dpkg-deb)

# 4) Android (needs ANDROID_HOME or local.properties with sdk.dir)
./gradlew :android:assembleDebug       # debug APK
./gradlew :android:assembleRelease     # signed release APK if keystore.properties is present
```

Release signing: create a keystore, put `storeFile`, `storePassword`, `keyAlias`, `keyPassword` in
`keystore.properties` at the repo root (git-ignored). CI expects the secrets `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

### Project layout

```
core/       shared Kotlin engine (both apps): ONNX PaddleOCR pipeline, page audit,
            reading order, text formatting, text-layer math (no Android/JVM UI dependencies)
desktop/    PDFBox 3 backend, converter, CLI, Compose Desktop UI, integration tests
android/    Jetpack Compose app: PdfRenderer + PdfBox-Android, SAF, share/open intents
tools/      fetch_models.py (models + dicts + SHA-256 manifest), make_fixtures.py
fixtures/   synthetic hard scans used by the tests (skew, noise, two columns, Arabic)
docs/       GitHub Pages download site + ADRs + screenshots
```

Architecture decisions are recorded in [`docs/adr/`](docs/adr/).

## Honest limitations (v0.1.0)

- **Tables and formulas** are read as plain text lines; no Markdown/JSON structure yet (roadmap).
- **CJK / 50+ language model**: TXT output works, but the embedded invisible-layer font (DejaVu
  Sans) has no CJK glyphs, so the searchable-PDF layer only covers Latin, Arabic, Greek and
  Cyrillic text. Use TXT for CJK for now.
- **Arabic searchable PDF**: the text layer stores logical order with correct positions; some PDF
  viewers reorder RTL glyph runs when copying. Arabic TXT output is logical and tested.
- **Handwriting, heavy stamps and photos of crumpled paper** are not supported.
- OCR speed on a phone is a few seconds per dense page (CPU only, 2 threads, 250 DPI).
- Windows packaging is built and unit-tested in CI on `windows-latest`, but the UI was exercised
  manually only on Linux and Android in this release.
- No encrypted/password-protected PDF support yet.

## Roadmap

- Layout model pack (PP-DocLayout ONNX) for columns/tables → Markdown and JSON export
- "Best" tier: medium PP-OCRv6 det/rec pack download for hard pages
- Batch folder mode on desktop, multi-page parallel OCR
- CJK-capable invisible font for searchable PDFs, encrypted PDF support

## License

[Apache-2.0](LICENSE). Third-party components and their licenses: [NOTICE](NOTICE),
`THIRD_PARTY_LICENSES.md`. The OCR models are Apache-2.0 official PaddlePaddle exports.
