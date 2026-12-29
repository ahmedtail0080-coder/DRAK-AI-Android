# Arabic PDF extraction — ToUnicode support

**Implementation branch:** `work/pdf-tounicode-2026-12-29`  
**Code baseline:** `f14795c526f21d080dfe0c841b7782e11f2df786`  
**Owner scope:** lightweight on-device extraction; no OCR engine, network service, or large runtime dependency.

## What was added

The existing PDF text extractor now resolves each page's font resources (including resources inherited from a parent page tree node) and follows a font's `/ToUnicode` reference when present. It decodes compatible Type0/CID text codes into Unicode using:

- `beginbfchar` single-code mappings;
- `beginbfrange` scalar ranges and destination arrays;
- UTF-16BE Unicode destinations;
- Flate-compressed CMap streams, using the extractor's existing bounded inflate path;
- text written with both `Tj` and `TJ`, including hex strings in `TJ` arrays.

To limit memory use, CMap expansion is capped at 65,536 entries and each expanded range at 4,096 entries. The extractor does not claim a full PDF implementation; it reports approximate extraction.

## Regression fixture

`FileExtractTest.pdfType0ArabicToUnicodeCMapBfcharAndBfrange` builds a small synthetic PDF in the test itself. It includes a Type0 font using `Identity-H`, a Flate-compressed ToUnicode CMap, `bfchar`, scalar `bfrange` and array-form `bfrange`. The expected extracted Arabic sequence is `سلامابتث`, with no Unicode replacement characters.

## Verified evidence

On code baseline `f14795c526f21d080dfe0c841b7782e11f2df786`:

- JVM/unit tests: **423/423 passed**.
- DRAK LLM engine fixture tests: **41/41 passed** (no model training was run).
- Lint: passed its CI gate.
- OSV dependency audit: **105 resolved artifacts; 0 with known vulnerabilities**.
- Emulator API 27: **139/139 passed**.
- Emulator API 29: **138 passed, 1 skipped, 0 failed**.
- Emulator API 34: **139/139 passed**.
- Release APK built; signing verification matched the configured certificate (`CERT_MATCH=OK`); published artifact re-verification passed.
- Release artifact: `DRAKAI-release-f14795c.apk`, package `com.drak.ai`, versionName `0.4.1`, minSdk `27`.
- APK SHA-256: `58bc576d15bee5066d8abc591c16476a2032d81395bde0db5b0236c0f19ecfa8`.
- CI run: [52622594268](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52622594268).

At the time this document was written, the workflow's separate **API 27 install/upgrade** job was still running. The APK has **not** been installed on the physical OPPO A3s. A signed CI artifact is not proof of real-device acceptance and is not a public GitHub Release.

## Explicit limitations

This support applies only when the PDF contains a compatible ToUnicode map and the current parser can reach the relevant font and content objects. It does **not** mean all Arabic PDFs will extract correctly.

Still unsupported or approximate:

- encrypted PDFs;
- compressed object streams (`/ObjStm`, common in PDF 1.5+);
- image-only/scanned pages (there is no OCR);
- complex layout reconstruction, columns and exact reading order;
- unsupported CMap stream filters and fonts with no usable ToUnicode map.

These limitations are disclosed rather than silently presenting corrupted text as a correct extraction.
