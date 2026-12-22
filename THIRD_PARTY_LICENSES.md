# Third-party licenses

SolutPDF is licensed under the Apache License 2.0 (`LICENSE`). It uses or bundles the following
third-party components.

| Component | Used for | License | Notes |
|---|---|---|---|
| ONNX Runtime (JVM + Android) | running the ONNX OCR models on CPU | MIT | https://github.com/microsoft/onnxruntime |
| Apache PDFBox 3 | desktop PDF rendering, text extraction, text-layer writing | Apache-2.0 | https://pdfbox.apache.org |
| PdfBox-Android (Tom Roush) | Android PDF text extraction and text-layer writing | Apache-2.0 | https://github.com/TomRoush/PdfBox-Android |
| Kotlin, kotlinx.coroutines | language/runtime | Apache-2.0 | https://kotlinlang.org |
| Jetpack Compose, AndroidX Activity | Android UI | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Compose Multiplatform (JetBrains) | desktop UI | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform |
| PaddleOCR PP-OCR ONNX models | text detection, recognition, orientation | Apache-2.0 | official PaddlePaddle exports on Hugging Face, fetched by `tools/fetch_models.py` |
| DejaVu Sans font | glyphs for the invisible PDF text layer | DejaVu Fonts License (Bitstream Vera + Arev, permissive) | license text: `core/src/main/resources/solutpdf/DejaVuSans.LICENSE.txt` |

## Ideas and pipelines (no source code copied)

- pdfmux — MIT — https://github.com/NameetP/pdfmux
- OCRmyPDF — MPL-2.0 — https://github.com/ocrmypdf/OCRmyPDF
- Docling — MIT — https://github.com/docling-project/docling
- PaddleOCR — Apache-2.0 — https://github.com/PaddlePaddle/PaddleOCR
- MinerU — Apache-2.0 with additional conditions — https://github.com/opendatalab/MinerU

SolutPDF re-implements the pipeline concepts in Kotlin; no source files from those projects are
included, so their license obligations do not extend to SolutPDF's code.

## Model files

The OCR models are not stored in the git repository. `tools/fetch_models.py` downloads the official
ONNX exports from `https://huggingface.co/PaddlePaddle/<repo>` and records sizes and SHA-256
hashes in `models/manifest.json`. The models are Apache-2.0.
