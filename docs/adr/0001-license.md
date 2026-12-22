# ADR 0001 — License: Apache-2.0

- Status: accepted
- Date: 2026-12-22

## Context

SolutPDF is a Kotlin app that runs OCR models through ONNX Runtime and writes PDFs with PDFBox.
Its pipeline is inspired by pdfmux (MIT), OCRmyPDF (MPL-2.0), Docling (MIT), PaddleOCR
(Apache-2.0) and MinerU (Apache-2.0 with additional conditions), but no source code is copied.
Relevant dependencies and assets: ONNX Runtime (MIT), PDFBox / PdfBox-Android (Apache-2.0), Kotlin
and Compose (Apache-2.0), official PP-OCR ONNX models (Apache-2.0), DejaVu Sans (permissive
Bitstream Vera / Arev).

## Options

| License | Permissive | Patent grant | Copyleft | Assessment |
|---|---|---|---|---|
| **Apache-2.0** | yes | explicit | no | matches the whole stack, protects contributors and users with a patent clause, only requires keeping LICENSE / NOTICE |
| MIT | yes | silent | no | simpler, but weaker (no explicit patent grant) |
| MPL-2.0 | yes (file-level) | yes | weak | useful if we copied OCRmyPDF files; we do not |
| GPL-3.0 / AGPL-3.0 | no | yes | strong | forces forks to stay open, complicates reuse and store distribution; not wanted |
| LGPL-3.0 | mostly | yes | weak | for libraries, awkward for an app |
| BSD-3-Clause | yes | no | no | equivalent to MIT here |
| Unlicense / CC0 | yes | no | no | drops attribution and warranty protection |

## Decision

License SolutPDF under **Apache-2.0**. Ship `LICENSE`, `NOTICE`, `THIRD_PARTY_LICENSES.md` and the
DejaVu font license. Do not copy code from OCRmyPDF (MPL-2.0) or MinerU (Apache-2.0 + conditions);
keep re-implementing the ideas in Kotlin. Models are fetched by script (not committed) together
with their license information.

## Consequences

- Anyone can use, modify and redistribute SolutPDF, including commercially, with attribution and
  patent protection.
- We must keep a NOTICE file and note changes; the name "SolutPDF" is not trademark-licensed.
- If a future version copies MPL-2.0 code (e.g. from OCRmyPDF), those specific files must stay
  MPL-2.0 — prefer re-implementation.
