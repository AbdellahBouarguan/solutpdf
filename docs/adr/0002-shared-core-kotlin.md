# ADR 0002 — One shared Kotlin/JVM core + two thin UIs

- Status: accepted
- Date: 2026-12-22

## Context

The app must run on Android (arm64 phone) and on Linux/Windows desktop, stay simple to build on a
laptop without Android Studio, and share as much logic as possible. Options considered:

1. **Kotlin Multiplatform + Compose Multiplatform** for shared UI and engine (suggested by Claude
   during planning). Most sharing, but more Gradle plugins/version alignment and per-platform PDF
   rendering is still needed.
2. **Separate Android and desktop apps** with duplicated pipeline code. Fast to start, but the OCR
   pipeline would drift between platforms.
3. **Shared pure-Kotlin `:core` (JVM library, no UI/AWT dependencies) + Jetpack Compose on Android
   + Compose Desktop on desktop.** The core compiles against ONNX Runtime's JVM API (same classes as
   `onnxruntime-android`) and own image type (`RgbImage`), so it runs unchanged on both platforms.

## Decision

Option 3. `:core` contains the OCR engine, page audit, reading order, text formatting and
text-layer math. `:android` and `:desktop` contain only platform glue:

- rendering: `android.graphics.pdf.PdfRenderer` vs PDFBox `PDFRenderer`
- PDF reading/text layer: PdfBox-Android 2.0.x vs PDFBox 3.0.x
- UI: Jetpack Compose vs Compose Desktop (same visual language, ~2 screens each)

The small converter loop (probe → render → OCR → retry → output) is implemented once per module
(~150 lines each) because the two PDF libraries have different packages and threading needs
(Android processes strictly page-by-page with small renders to limit memory).

## Consequences

- ~90% of the algorithmic code is shared and tested once.
- No Kotlin Multiplatform plugin risk; Android SDK 36 + AGP 8.13 + Kotlin 2.2 + Compose Desktop
  1.10 build from Gradle 8.14 on Linux and Windows CI.
- Cost: two thin converter wrappers to keep in sync; a future refactor can move them into `:core`
  behind a `PdfBackend` interface if they diverge.
