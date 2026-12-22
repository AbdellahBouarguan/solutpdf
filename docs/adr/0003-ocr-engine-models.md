# ADR 0003 — Local OCR engine: PaddleOCR PP-OCR ONNX on ONNX Runtime

- Status: accepted
- Date: 2026-12-22

## Context

SolutPDF must OCR scanned PDFs fully offline on an Android phone and on CPU-only Linux/Windows
laptops. Candidates reviewed: Tesseract, PaddleOCR (PP-OCRv5/v6 mobile), Docling/MinerU Python
pipelines, RapidOCR, cloud APIs (excluded: not local).

Constraints: no Python runtime in the app, arm64 and x86-64 desktop support, small downloads,
multilingual (English, French with accents, Arabic, optionally CJK), CPU only.

## Decision

Re-implement the PaddleOCR inference pipeline in Kotlin on **ONNX Runtime** with the official
PaddlePaddle ONNX exports (all Apache-2.0, pinned by SHA-256 in `models/manifest.json`):

| Role | Model | Size | Why |
|---|---|---:|---|
| detection | PP-OCRv6 small det | 9.9 MB | modern, fast on CPU, better than v5 mobile in PaddleOCR's benchmarks |
| Latin rec | PP-OCRv5 mobile Latin rec | 8.0 MB | covers English + French accents with a compact head |
| Arabic rec | PP-OCRv5 mobile Arabic rec | 8.0 MB | dedicated head; output is reordered to logical text |
| CJK / 50+ rec | PP-OCRv6 small rec | 21.2 MB | one 18 710-class head for Chinese/Japanese/Korean + 50 languages (TXT) |
| page orientation | PP-LCNet x1_0 doc_ori | 6.8 MB | fixes 0/90/180/270 pages before OCR (like OCRmyPDF `--rotate-pages`) |
| line orientation | PP-LCNet x0_25 textline_ori | 1.0 MB | flips individual upside-down lines |

Total bundled ≈ 55 MB. ONNX Runtime provides the same Java API on desktop (`onnxruntime` JVM jar)
and Android (`onnxruntime-android` AAR with `libonnxruntime.so`, arm64 only in the APK).

Implementation details:

- Images use an internal packed-ARGB `RgbImage`; preprocessing (bilinear resize, BGR channel order,
  PaddleOCR mean/std) writes NCHW float tensors directly.
- Detection post-processing: threshold 0.3 → 8-connected components → PCA oriented rectangle →
  DB unclip (ratio 1.6) → box score ≥ 0.55 → back to image pixels.
- Recognition: perspective rectification (8×8 homography), batched by width, CTC greedy decode,
  class map `[blank] + dict + [space]`, confidence = mean of selected glyph probabilities.
- Tuning: `detLimitSide=960`, render 250–300 DPI capped at 2800–3600 px long side, retry weak pages
  at 1.45–1.6× the cap.
- `onnxruntime` sessions: `ALL_OPT`, intra-op threads 1–4 (2 on phones), CPU arena allocator
  disabled to keep phone RSS predictable.

## Alternatives rejected

- **Tesseract**: lighter but weaker on noisy scans/accents and needs native builds per platform
  (plus language data); the ONNX route gave one dependency for both targets.
- **Paddle-Lite / Paddle Inference**: extra native runtimes; ONNX Runtime is smaller to integrate
  and officially supported by the exported models.
- **Docling / MinerU / Python pipeline**: excellent quality but requires a Python stack and heavy
  models; their ideas (tiers, reading order, audit) are used instead.
- **RapidOCR4j**: a Java port exists, but it depends on OpenCV natives; writing the ~600-line
  pipeline on ONNX Runtime + our own image ops avoided that dependency and is fully testable.

## Consequences

- Process startup loads 20–40 MB of models; first page takes ~2–3 s on the laptop, whole 1-page
  fixture ~2.4 s; dense pages on the phone take a few seconds.
- Adding a language = adding one `.onnx` + `.dict.txt` pair to `tools/fetch_models.py` and the
  bundled lists.
- The searchable-PDF font (DejaVu) has no CJK glyphs, so CJK currently produces TXT only.
- **Privacy enforcement**: `onnxruntime-android` merges `INTERNET`, `ACCESS_NETWORK_STATE` and a
  telemetry `ContentProvider` into the APK manifest. `android/src/main/AndroidManifest.xml` removes
  all three with `tools:node="remove"`. Verified with `aapt2 dump permissions` on the signed release
  APK (only the AndroidX-generated `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` remains) and on the
  installed package (`dumpsys package … | grep INTERNET` → 0 lines). OCR works normally without
  them.
