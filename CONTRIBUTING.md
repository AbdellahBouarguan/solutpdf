# Contributing to SolutPDF

Thanks for helping! Small, verified changes are preferred.

## Quick start

```bash
python3 tools/fetch_models.py --core   # ONNX models -> ./models (git-ignored)
./gradlew :core:test :desktop:test     # logic + end-to-end OCR tests
./gradlew :desktop:run                 # desktop app
./gradlew :desktop:cli --args="convert fixtures/scan_en.pdf --txt out.txt"
./gradlew :android:assembleDebug       # needs ANDROID_HOME or local.properties
```

Regenerate the synthetic test scans after editing `tools/make_fixtures.py`:

```bash
python3 tools/make_fixtures.py
```

## Guidelines

- **Spec → test → code.** If you change OCR post-processing, reading order, text-layer math or the
  converter, add or adjust a test in `core/src/test` or `desktop/src/test` first.
- **Keep `:core` platform-free**: no AWT, no Android imports, only `java.*` + ONNX Runtime API.
- **One idea per commit**, Conventional Commits (`feat:`, `fix:`, `test:`, `docs:`, `chore:`).
- **New language/model** = add an entry to `tools/fetch_models.py`, an `OcrLanguage` value in
  `core/.../OcrTypes.kt`, then add the file to the bundled lists in `ModelLocator.kt`,
  `desktop/build.gradle.kts`, `android/build.gradle.kts` and `AndroidModels` in AndroidPdfOps.kt.
- **Never commit** models, keystores, `keystore.properties`, `local.properties`, build outputs.
- Record non-trivial design decisions as a new ADR in `docs/adr/`.

## Reporting issues

Include the platform (Android version / OS), the kind of PDF (digital / scanned / rotated /
language), and if possible the page report printed by the CLI (`solutpdf convert …`). Do not attach
private documents — a synthetic reproduction is better.
