# Arabic PDF extraction — ToUnicode support

**Implementation branch:** `work/pdf-tounicode-2026-12-29`  
**Merged into:** `drak-ai-continue` as `3b0d3161f0e712d77831ffa82bbbc74ee33213ce`  
**Validated PR head:** `7549f85c4bb78741860e55107bcaf32febabee84` (PR merge-ref build `6fa322dc8164a395362ac2614aa1300f4d116703`)  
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

`FileExtractTest.pdfType0ArabicToUnicodeCMapBfcharAndBfrange` builds a synthetic PDF using a Type0/Identity-H font and a Flate-compressed ToUnicode CMap with `bfchar`, scalar `bfrange` and array-form `bfrange`; it asserts `سلامابتث` and no replacement characters. `FileExtractTest.pdfType0ArabicToUnicodeWorksWithInheritedResourcesAndTJ` places the font resources on the parent Pages node and uses a `TJ` array; it verifies that the inherited map is applied and the extracted fragments are separated correctly.

## Verified evidence

On validated PR head `7549f85c4bb78741860e55107bcaf32febabee84` (merge-ref commit `6fa322dc8164a395362ac2614aa1300f4d116703`), subsequently merged as `3b0d3161f0e712d77831ffa82bbbc74ee33213ce`:

- JVM/unit tests: **427/427 passed**.
- DRAK LLM engine fixture tests: **41/41 passed** (no training job was run).
- Lint: passed its CI gate.
- OSV dependency audit: **105 resolved artifacts; 0 with known vulnerabilities**.
- Emulator API 27: **140/140 passed**.
- Emulator API 29: **139 passed, 1 skipped, 0 failed**.
- Emulator API 34: **140/140 passed**.
- Release APK built; persistent signing certificate matched (`CERT_MATCH=OK`); published artifact re-verification passed.
- API 27 in-place install/upgrade passed: `INSTALL_TEST_UPGRADE=OK`, `INSTALL_TEST_DATA_KEPT=OK`, `INSTALL_TEST_FRESH=OK`, `INSTALL_TEST_RESULT=PASS`.
- Release artifact: `DRAKAI-release-6fa322d.apk`, package `com.drak.ai`, versionName `0.4.1`, versionCode `8`, minSdk `27`.
- APK SHA-256: `49b7d799f600cfb3038b4a4dabfdc48582c318c58190245a1e00871ac78af948`.
- Signer certificate SHA-256: `cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23`.
- Build and signed APK / install verification: [run 52626068474](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52626068474).
- Emulator matrix: [run 52626068524](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52626068524).

The API 27 emulator successfully installed the APK over the previous baseline and confirmed that existing app data was preserved. This is **not** proof of installation on the physical OPPO A3s. The artifact is a GitHub Actions test-signed artifact, not a public GitHub Release.
## Explicit limitations

This support applies only when the PDF contains a compatible ToUnicode map and the current parser can reach the relevant font and content objects. It does **not** mean all Arabic PDFs will extract correctly.

Still unsupported or approximate:

- encrypted PDFs;
- compressed object streams (`/ObjStm`, common in PDF 1.5+);
- image-only/scanned pages (there is no OCR);
- complex layout reconstruction, columns and exact reading order;
- unsupported CMap stream filters and fonts with no usable ToUnicode map.

These limitations are disclosed rather than silently presenting corrupted text as a correct extraction.
