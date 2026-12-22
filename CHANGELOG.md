# Changelog

All notable changes to SolutPDF are documented here.
Format based on [Keep a Changelog](https://keepachangelog.com/), versioning follows [SemVer](https://semver.org/).

## [0.1.0] — 2026-12-22

First public release: local, offline PDF OCR for Android (arm64), Windows x64 and Linux x64.

### Added

- **Shared Kotlin OCR engine** (ONNX Runtime): PP-OCRv6 small DBNet text detection with connected
  components → PCA oriented boxes → unclip; PP-LCNet text-line orientation; CTC recognition with
  dynamic width and batching; PP-OCRv5/6 Latin, Arabic and CJK/50+ recognition heads.
- **Page orientation** classifier (0/90/180/270) with box mapping back to the original page, so
  sideways and upside-down scans come out upright with the right reading order.
- **Arabic** output converted from visual to logical order while keeping numbers/Latin runs intact.
- **Page audit & router** (pdfmux-inspired): digital pages are kept untouched, scanned or broken
  pages are OCR'd; weak pages are retried once at higher resolution and then flagged for review.
- **Reading order** via recursive XY-cut (two columns, full-width titles).
- **Outputs**: UTF-8 TXT; lossless searchable PDF (invisible text layer in PDF rendering mode 3,
  aligned to OCR boxes for every `/Rotate` value, CropBox offsets, vertical and skewed lines);
  area OCR (drag a rectangle → text) on both apps.
- **Android app** (Jetpack Compose, minSdk 26, targetSdk 36): in-app file open via SAF, "open with"
  and share intents for PDFs, progress + cancel, copy/open/share results, bundled models,
  **no INTERNET permission**, arm64-v8a.
- **Desktop app** (Compose Desktop, JVM 21): in-app file browser, page preview, TXT/searchable PDF
  conversion, area OCR, report; headless CLI (`convert`, `info`, `ocr-image`, `ocr-area`).
- **Tests**: 16 core unit tests + 6 desktop end-to-end tests on synthetic hard scans (skew, noise,
  low-quality JPEG, two columns, French accents, Arabic, rotated pages with automatic ink-alignment
  check). CI on Linux + Windows; release workflow builds signed APK, `.deb`, Linux zip, Windows zip
  (and MSI when WiX is available) and publishes a GitHub release; GitHub Pages download site.
- Apache-2.0 license, NOTICE, ADRs in `docs/adr/`.

### Known limitations

- No tables/formulas structure or Markdown/JSON export yet.
- Searchable-PDF text layer does not cover CJK glyphs (TXT does).
- Handwriting and encrypted PDFs are not supported.
- Desktop UI manually verified on Linux; Windows verified by CI build/tests only.
