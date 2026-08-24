# Draftbench Android APK v5.3 — Complete Feature & Design Specification
## Production-Ready Specification (No Code) · **Fully Offline · Zero-ML Edition**

**Last Updated:** 2026-07-25 · **Version:** 5.3 · **Status:** Ready for Development
**Supersedes:** v5.2, v5.1, v5.0

---

## 0. CHANGE HISTORY

### 0.1 — v5.3: OCR removed, no neural code of any kind (this revision)

The Tesseract exception is closed. There is now **zero** neural-network code in the package, with no caveat and no footnote.

**Removed (3 tools):**

| Was | Consequence |
|-----|-------------|
| **OCR — Extract Text from Images** | No searchable-PDF output. No text extraction from photographs or scans. |
| **Document Scanning & Receipt Recognition** | Receipt/invoice and business-card parsing gone. **Camera scanning survives intact as feature 6** — the capture, edge detection, perspective warp and enhancement are pure OpenCV and never needed OCR. |
| **Calendar & Event Extractor** | Extracting events from an image required reading the image. Gone. |

**Downstream changes:**
- **Feature 10 (PDF → Word)** loses its scanned-PDF path. It now detects a missing text layer and says so plainly instead of offering a route that no longer exists.
- **Feature 15 (PDF Search)** works only on PDFs that already carry a text layer. Scanned PDFs are images to Draftbench, and the UI states that up front rather than returning zero results and letting the user assume the document is empty.
- Category D collapses from 4 tools to 2 (Text → PDF, Grammar Check) and is renamed **Text & Documents**.
- `Documents/Draftbench/tessdata/` and the whole language-pack import flow are removed.

**What it bought:**

| Metric | v5.2 | v5.3 |
|--------|------|------|
| Tool count | 60 | **57** |
| Core build | ~62 MB | **~45 MB** → **≤ 24 MB** with the VII.5 budget |
| Complete APK | ~250 MB | **~230 MB** → **~95–130 MB** per-ABI |
| Neural code in package | Tesseract LSTM (1 exception) | **none — no exceptions** |
| Dependencies dropped | — | Tesseract4Android, 5 × `tessdata` |
| Timeline (2 devs) | 26–30 weeks | **24–28 weeks** |

The honest cost: Draftbench can no longer turn a picture of text into text. It scans, crops, enhances, converts, compresses, signs and organizes documents — it does not read them.

### 0.2 — v5.2: all bundled AI models removed

Every neural-network / bundled-AI-model feature was removed. Everything achievable with deterministic, classical algorithms was kept and, where possible, reimplemented classically rather than deleted.

#### Removed outright (6 tools — no honest non-ML implementation exists)

| Was | Why it's gone |
|-----|---------------|
| PDF → Handwritten Text Extraction | Handwriting recognition without a neural model does not work at usable accuracy. Not worth shipping badly. |
| Handwriting Extraction (Enhanced) | Same. Cursive/print detection and writer identification are inference tasks. |
| Translation (offline neural MT) | Rule-based MT is 1990s-quality. Better to have no translation than bad translation on a legal document. |
| Vehicle Plate Recognition | Classical plate detection is unreliable in the wild, and this was the most surveillance-adjacent feature in the spec. Good riddance. |
| Audio Transcription → PDF | Whisper is the whole feature. Without it there is nothing left but a voice recorder. |
| Voice Commands | Keyword spotting is a model. Removing it also drops `RECORD_AUDIO` from the manifest entirely. |

#### Reimplemented classically (kept, engine swapped)

| Tool | Was | Now |
|------|-----|-----|
| Scan & Smart Crop | ML boundary detection | Canny → dilate → `findContours` → largest convex quadrilateral → perspective warp (OpenCV, deterministic) |
| Image Enlargement (was "AI Upscaler") | Real-ESRGAN / ONNX | Lanczos-3 + edge-directed interpolation + adaptive unsharp. Honest 2×/4× resampling, not invented detail |
| Background Removal | U²-Net segmentation | GrabCut + colour-range/chroma selection + flood-fill magic wand + manual refinement brush |
| Denoise | Neural denoiser | Non-local means, bilateral, median, morphological |
| QR / Barcode | ML Kit | ZXing (pure algorithmic decode) |

#### Consequences

| Metric | v5.1 | v5.2 |
|--------|------|------|
| Tool count | 66 | **60** |
| Core build size | ~95 MB | **~62 MB** |
| Complete APK | ~420 MB | **~250 MB** |
| Runtime dependencies dropped | — | ONNX Runtime, NNAPI/GPU delegates, whisper.cpp, ML Kit, 4 model files |
| Permissions dropped | — | `RECORD_AUDIO` |
| Min viable device | 4 GB RAM | **2 GB RAM** |
| Timeline (2 devs) | 30–34 weeks | **26–30 weeks** |
| Model-licence review needed | 4 models | **none** |

---

## I. PROJECT VISION

**Draftbench on Android:** A comprehensive, on-device document & image manipulation suite. **Zero network capability, zero machine learning.** Offline by construction, deterministic by construction, OLED-optimized. 57 tools across 8 categories. Android 9+ (API 28–35).

**Target Users:** Professionals, students, field workers, journalists, legal and medical staff, and anyone working where uploading a document is not an option — regulated industries, air-gapped networks, aircraft, remote sites — plus everyone who simply refuses to hand their files to a server.

**The pitch:** *Draftbench cannot leak your documents, because it cannot reach the internet. And it cannot surprise you, because it does not guess.*

---

## II. BRAND IDENTITY & LOGO

### II.1 The Mark

The Draftbench mark is a geometric **"D"** built from three primitives:

| Element | Meaning | Geometry (512 grid) |
|---------|---------|---------------------|
| **Spine** | The bench leg / the bound edge of a document | Vertical stroke, x = 114, y 96→416, 56 px round cap |
| **Bowl** | A page curving away — the "draft" being turned | Arc, r = 160, centre (238, 256), 56 px round cap, flats to x = 210 |
| **Bench bar** | The worktop / a line of set text | Rounded rect, 140 × 56, rx 28, centred in the counter |

The spine is **detached** from the bowl by a 40 px gap. That gap is the whole idea: a document and the bench it sits on are two separate things. It also gives the mark an unmistakable silhouette at 24 px, where a solid "D" would read as a generic letterform.

**Why it works on OLED:** the counter is left completely empty and renders as true `#000000` — zero lit pixels across the largest region of the icon. The mark is literally cheaper to display than a filled logo.

### II.2 Colour

| Use | Treatment |
|-----|-----------|
| Primary | Linear gradient `#7CA5F6` → `#5B8DEF`, 135° |
| Bench bar | Solid `#7CA5F6` — internal hierarchy without a second hue |
| Light backgrounds | Gradient `#5B8DEF` → `#3D5FA8` (AA contrast on `#ECEFF3`) |
| Monochrome | Single `currentColor`; white on dark, `#0F1520` on light. Required for status-bar and notification icons |
| High Contrast theme | Solid `#FF00FF` on `#000000`, no gradient |

**Never** recolour outside these five treatments. No per-feature tinting, no drop shadows.

### II.3 Wordmark & Lockup

- Wordmark: **`draftbench`** — lowercase, one word, no camelCase.
- Type: Inter / Roboto, weight 600, letter-spacing −4 at 150 px, optical.
- Two-tone: `draft` = `#E8EEF8`, `bench` = `#5B8DEF`. On light, `draft` = `#0F1520`.
- Lockup: mark at 240 px cap height, 80 px gap, wordmark vertically centred.
- **Clear space:** ≥ one spine-stroke width (56 px at 512 scale) on all sides.
- **Minimum sizes:** mark 24 px · lockup 120 px wide. Below that, mark alone.

### II.4 Asset Manifest (delivered)

| File | Purpose |
|------|---------|
| `assets/logo/draftbench-mark.svg` | Mark only, transparent — in-app headers, About, watermarks |
| `assets/logo/draftbench-icon-oled.svg` | 512 legacy launcher icon, true-black tile + `#1A2130` hairline |
| `assets/logo/draftbench-icon-light.svg` | Light-theme tile, store listing on light surfaces |
| `assets/logo/draftbench-adaptive-foreground.svg` | Adaptive foreground, glyph @ 0.55 inside the 66dp safe circle |
| `assets/logo/draftbench-adaptive-background.svg` | Adaptive background, flat `#000000` |
| `assets/logo/draftbench-mono.svg` | Single-colour — status bar, notifications, print, PDF stamps |
| `assets/logo/draftbench-lockup.svg` | Horizontal mark + wordmark |
| `assets/logo/brand-preview.svg` | Reference sheet: all variants + legibility at 96→24 px |

### II.5 Production Notes

1. **Outline the wordmark before shipping.** The lockup references `Inter/Roboto` by name; a missing font reflows it. Convert `<text>` to paths for any asset leaving the app.
2. **Rasterize at build time** to `mipmap-{m,h,xh,xxh,xxxh}dpi` (48/72/96/144/192) + 512 for the store. Ship the adaptive pair as `mipmap-anydpi-v26`.
3. **Notification icon must be the mono variant, alpha-only** — Android renders a coloured notification icon as a white blob.
4. **Splash (Android 12+ `SplashScreen` API):** adaptive foreground on `#000000`, no bottom branding image, ≤ 1000 ms.
5. **Themed icon (Android 13+):** supply `<monochrome>` in `ic_launcher.xml` for Material You tinting.

---

## III. DESIGN LANGUAGE & THEME

### OLED Pure Black Philosophy

- **Background:** `#000000` · **Card/Sheet:** `#0F1520` · **Text Primary:** `#E8EEF8` · **Text Secondary:** `#8B9AB5`
- **Accent:** `#5B8DEF` · **Accent Highlight:** `#7CA5F6` · **Danger:** `#E08A5A` · **Success:** `#4CC38A`

**Theme Variants:** OLED (default) · Dark `#0C1220` · Light `#ECEFF3` · High Contrast (`#000`/`#FFF`/`#FF00FF`)

**No greys in OLED mode** — every card is pure black or deep navy.

### UI Layout Philosophy

- **Card Grid Home:** 2–3 columns portrait, lazy icons, sticky search
- **Tool View:** full-bleed, top bar only (back + jump dropdown), no nav bar
- **Dropzone:** prominent, animated drag-highlight border fade
- **Results:** minimal cards, "Share" primary, "Send to…" secondary
- **Progress:** 2 px line, blue fill, text separate — always determinate (no ML means no unpredictable durations; every operation can report real progress)
- **Offline badge:** a non-dismissible `⛨ Offline` chip in the home top bar, opening the Offline Guarantee screen (IV.4)

---

## IV. THE TWO GUARANTEES

### IV.1 No Network Capability At All

```
AndroidManifest.xml — permissions in full:

  android.permission.CAMERA                      (document scan, photo input)
  android.permission.READ_MEDIA_IMAGES           (Android 13+, image picker)
  android.permission.READ_MEDIA_VIDEO            (Android 13+, thumbnail read only)
  android.permission.POST_NOTIFICATIONS          (Android 13+, batch progress)
  android.permission.FOREGROUND_SERVICE          (background batch processing)
  android.permission.FOREGROUND_SERVICE_DATA_SYNC
  android.permission.MANAGE_EXTERNAL_STORAGE     (optional, user-toggled)
  android.permission.READ_EXTERNAL_STORAGE       (maxSdkVersion="32")
  android.permission.WRITE_EXTERNAL_STORAGE      (maxSdkVersion="28")

  ✗ android.permission.INTERNET                  — NOT DECLARED
  ✗ android.permission.ACCESS_NETWORK_STATE      — NOT DECLARED
  ✗ android.permission.RECORD_AUDIO              — NOT DECLARED  [v5.2]
```

Without `INTERNET`, every socket call in the process fails at the kernel with `EPERM`. Not a policy — an OS-enforced impossibility. Bluetooth and NFC are not declared either; sharing goes through the system share sheet, where the **receiving** app owns the transport.

### IV.2 No Machine Learning **[v5.2]**

No neural networks. No inference runtime. No model files. No NNAPI, no GPU delegate, no ONNX, no TFLite, no ML Kit.

**What that buys:**

1. **Determinism.** The same input plus the same settings produces a byte-identical output on every device, every time. Reproducible, auditable, testable — a property no model-based pipeline can offer.
2. **No black box.** Every transformation is a documented algorithm with parameters the user can see and change. Nothing "decides" anything.
3. **No model bias.** No segmentation model trained mostly on one skin tone, no OCR model that quietly fails on your alphabet.
4. **No silent invention.** The enlarger resamples; it does not hallucinate detail that was never in the photo. For evidence, legal, and medical documents this is a requirement, not a preference.
5. **Runs on anything.** 2 GB RAM, no GPU, no NPU, seven-year-old hardware. Battery cost is a fraction of inference.
6. **Zero model licensing.** No weights with unclear provenance or non-commercial clauses in the shipping artifact.

**No exceptions [v5.3].** Earlier revisions carried one — Tesseract OCR, whose recognizer is internally an LSTM. It is now removed. Nothing in the package contains neural-network code, weights, or an inference path of any kind. The claim needs no footnote, which is the only kind of claim worth making about a privacy product.

**What this rules out, so nobody wastes time proposing it:** reading text from a photo or scan, searchable-PDF output, receipt parsing, handwriting, translation, speech, subject cut-out from a cluttered background, and detail-inventing upscale. Draftbench manipulates documents and images. It does not interpret their contents.

### IV.3 CI Gates (must pass before any build is signed)

1. **Manifest gate:** merged manifest must not contain `INTERNET`, `ACCESS_NETWORK_STATE`, or `RECORD_AUDIO`. A transitive dependency that quietly adds one fails the build.
2. **Network dependency gate:** blocklist on `okhttp`, `retrofit`, `firebase-*`, `play-services-*` (except `play-core` for asset packs), `ktor-client`, `axios`, `node-fetch`.
3. **ML dependency gate [v5.3 — tightened]:** blocklist on `onnxruntime*`, `tensorflow*`, `tflite*`, `mlkit*`, `pytorch*`, `whisper*`, **`tesseract*`**, and on `*.onnx`, `*.tflite`, `*.pt`, `*.gguf`, **`*.traineddata`** anywhere in the packaged assets. This gate is what keeps the zero-ML claim true after the twentieth dependency bump, when nobody remembers the policy.
4. **Symbol gate:** APK scanned for `java.net.Socket`, `HttpURLConnection`, and `WebView.loadUrl(http…)` in first-party code.
5. **Runtime gate:** instrumentation test asserts `SocketException` on any outbound attempt.
6. **Determinism gate [v5.2]:** the image and PDF corpora are processed twice on two device profiles; outputs must hash identically.
7. **WebView policy:** where a WebView renders HTML→PDF, it runs with `setBlockNetworkLoads(true)`, `setAllowFileAccess(false)`, JS off unless required, and a client returning an empty response for every non-`data:` URL.

### IV.4 What This Costs, Stated Honestly

| Capability lost | Replacement |
|-----------------|-------------|
| Cloud backup / sync | Encrypted Local Vault + user-driven export via SAF (feature 47) |
| RFC-3161 trusted timestamps | Local device time, labelled "device-attested, not authority-attested" |
| **Text extraction from images / scans (OCR)** | **None [v5.3].** Scan, crop, enhance and store the image; the text stays an image |
| **Searchable PDF output** | **None [v5.3].** Scanned PDFs cannot be indexed or searched — stated in the UI, not discovered later |
| **Receipt / invoice / business-card parsing** | **None [v5.3].** Scan and file the receipt manually |
| Translation | **None.** Feature removed rather than shipped badly |
| Handwriting recognition | **None.** Feature removed |
| Speech transcription | **None.** Feature removed |
| Automatic subject cut-out | GrabCut + colour selection + manual brush — a few seconds of user input instead of one tap |
| Detail-inventing upscale | Honest Lanczos resampling; sharper, but no fabricated texture |
| Crash telemetry | Local crash log, exported only by explicit user action |

### IV.5 The Guarantees Screen (in-app)

Reachable from the home chip and Settings:
- The full declared permission list, read live from `PackageManager` — never a hardcoded string.
- Green rows: **"INTERNET: not granted, not requested, not present."** · **"MICROPHONE: not requested."** · **"No model files in this package."**
- An amber row, because a guarantee screen that only lists wins is marketing: **"Draftbench cannot read text inside images or scans. No OCR."** — with a one-line explanation of what that means for scanned PDFs, so nobody discovers it mid-task.
- A "Verify yourself" section: `adb shell dumpsys package com.draftbench`, any permission viewer, or unzip the APK and look for model files.
- Links to reproducible-build instructions and F-Droid build metadata.

This screen is the marketing. It must be truthful, live, and impossible to fake.

---

## V. WORD → PDF: THE FLAGSHIP ENGINE

The most-requested conversion, and the one most apps do badly. Draftbench treats it as a subsystem, not a feature row. **All three tiers run entirely on-device, with no ML anywhere in the pipeline.**

### V.1 Tier Architecture

Tiers are attempted in order; the first success wins. The tier used is always disclosed on the result card — the user is never left guessing why a layout shifted.

#### **Tier 1 — LibreOfficeKit (Fidelity Engine)** — default when installed

- **What it is:** LibreOffice's layout/rendering core compiled for ARM64/ARMv7 (`liblo-native-code.so`), driven headlessly through the LibreOfficeKit C API via JNI. No UI, no `soffice` process, no socket RPC.
- **Fidelity:** the same engine that produced the document's reference rendering on desktop. Pixel-parity for practical purposes.
- **Handles:** `.docx .doc .docm .odt .rtf .wpd .fodt` — sections, columns, headers/footers, footnotes/endnotes, cross-references, field codes, generated TOC, embedded charts and OLE objects, floating frames, text boxes, WordArt, drop caps, tracked changes, comments, bidi/RTL, vertical CJK, deeply nested tables with merged cells.
- **Output:** real vector PDF — selectable text, subset-embedded fonts, working links and bookmarks, PDF/A-2b and tagged-PDF options.
- **Size:** ~150 MB native libs + ~35 MB fonts/config, trimmed (no Calc/Impress/Base modules, no UI resources, no help).
- **Delivery:** install-time Play Asset Delivery pack, or bundled in the Complete APK. **Never downloaded by the app** — the app has no network.
- **Licence:** MPL-2.0 / LGPL-3.0. Distribution requires the standard notices, source availability, and a relinking path. **This is the single hard compliance item in the project** — budget legal review before Phase 5. (With ML gone, it is now the *only* third-party licensing question of consequence.)

#### **Tier 2 — Native OOXML Layout Engine (Portable Engine)** — always present, ~6 MB

Draftbench's own parser and layout engine. Ships in every build; runs whenever Tier 1 is absent.

**Pipeline:**
1. **Unzip & parse** the OPC package: `document.xml`, `styles.xml`, `numbering.xml`, `settings.xml`, `theme1.xml`, `fontTable.xml`, headers/footers, footnotes, `.rels`, embedded media.
2. **Resolve formatting** in strict precedence: `docDefaults` → `<w:style>` chain (with `basedOn` inheritance) → table-style conditional formatting → numbering-level properties → direct `rPr`/`pPr`. This ordering is where most converters go wrong; it is non-negotiable.
3. **Build the box tree:** blocks, inline runs, tab-stop resolution, floats, tables with two-pass auto-fit width (`tblLayout=auto` grid resolution, `gridSpan`, `vMerge`).
4. **Line-break & justify:** greedy breaking with Unicode UAX-14 line-break classes, ICU word segmentation for CJK/Thai, kashida-free Arabic justification, hyphenation off by default (matches Word).
5. **Paginate:** widow/orphan control, `keepNext`, `keepLines`, `pageBreakBefore`, section breaks (`nextPage`, `evenPage`, `oddPage`, `continuous`), first-page and even-page header variants.
6. **Two-pass field resolution:** pass 1 lays out and records page numbers; pass 2 resolves `PAGE`, `NUMPAGES`, `SECTIONPAGES`, `REF`, `PAGEREF`, `TOC`, `DATE`/`TIME` (frozen to conversion time and labelled), `SEQ`. Cached results in the DOCX are honoured when a field can't be computed.
7. **Emit PDF:** vector text with subset-embedded fonts, image XObjects (DCTDecode passthrough for JPEG — no recompression), link annotations, outline tree from heading levels, document properties from `core.xml`.

**Also accepts:** `.odt`, `.rtf`, `.md`, `.html`, `.txt`, `.epub`.

**Deliberately not attempted:** OLE rendering, chart re-rendering (falls back to the embedded EMF/PNG preview, or a labelled placeholder), macro-generated content, interactive form behaviour. Each raises a specific named warning in the fidelity report — never a silent drop.

#### **Tier 3 — Salvage Extractor** — last resort, never fails

Streams `document.xml` for text nodes, keeps paragraph boundaries, bold/italic, heading levels and list structure, drops the rest, emits a clean single-column PDF. For corrupt files, `.doc` binaries Tier 2 can't parse when Tier 1 is absent, and password-protected files once the user supplies the password. The card says plainly: **"Text recovered — original layout not preserved."**

### V.2 Font Matching (the real cause of "it looks wrong")

Layout drifts when substituted fonts have different metrics. Draftbench bundles **metric-compatible** substitutes, not merely similar-looking ones.

| Document font | Bundled substitute | Metric-compatible |
|---------------|--------------------|-------------------|
| Calibri | Carlito | ✅ exact |
| Cambria | Caladea | ✅ exact |
| Arial / Helvetica | Liberation Sans | ✅ exact |
| Times New Roman | Liberation Serif | ✅ exact |
| Courier New | Liberation Mono | ✅ exact |
| Georgia | Gelasio | ✅ exact |
| Segoe UI | Selawik | ✅ exact |
| Aptos (Office 2024 default) | Carlito | ⚠️ close |
| Wingdings / Webdings / Symbol | Glyph-mapped to Noto Symbols / OpenSymbol | ⚠️ mapped |
| CJK (SimSun, MS Mincho, Malgun) | Noto Sans/Serif CJK SC·TC·JP·KR (subset) | ⚠️ close |
| Arabic, Hebrew, Devanagari, Thai, Cyrillic, Greek | Noto family | ⚠️ close |

**Rules:**
- Fonts **embedded in the DOCX** (`fontTable.xml` + `w:embedRegular` obfuscated ODTTF) are de-obfuscated and used directly — perfect fidelity, zero substitution. Checked first, always.
- Device-installed fonts are enumerated and used on exact family-name match.
- Substitution is the third choice, and **every substitution appears in the fidelity report** with the original name.
- A script with no bundled coverage produces a blocking warning naming the script — never a page of tofu boxes.

### V.3 The Fidelity Report

```
Engine:        Tier 2 — Native layout
Pages:         14
Fidelity:      92%  ▓▓▓▓▓▓▓▓▓░
Fonts:         Calibri → Carlito (metric-exact)
               Aptos → Carlito (approximate) ⚠
Preserved:     headings · TOC · 6 tables · 23 hyperlinks · bookmarks
               headers/footers · page numbers · footnotes
Approximated:  1 chart (embedded preview used)
Dropped:       nothing
```

The score is computed, not decorative: unresolved fields, approximate substitutions, dropped objects and table auto-fit fallbacks are weighted against total content volume. Below 80%, the card offers "Try the Fidelity Engine" if Tier 1 isn't installed.

### V.4 Conversion Options

| Option | Values | Default |
|--------|--------|---------|
| Page size | Follow document · A4 · Letter · A3 · A5 · Legal · custom | Follow document |
| Margins | Follow document · override (mm/in) | Follow document |
| PDF standard | PDF 1.7 · PDF/A-2b · PDF/A-3b | PDF 1.7 |
| Tagged PDF (accessibility) | on / off | on |
| Text | Selectable (vector) · Flattened to image | Selectable |
| Hyperlinks | Preserve · Strip | Preserve |
| Bookmarks | From headings · From TOC · None | From headings |
| Comments | Drop · Margin notes · Appendix | Drop |
| Tracked changes | Show markup · Accept all · Reject all | Accept all |
| Fields | Resolve · Keep cached values | Resolve |
| Images | Passthrough · Downsample to 150/220/300 dpi | Passthrough |
| Metadata | Preserve · Sanitize (author, company, revision) | Preserve |
| Encryption | None · Password + permissions | None |
| Batch | Separate PDFs · Merge in order · Merge with per-file bookmarks | Separate |

### V.5 Performance (Pixel 4a class)

| Document | Tier 1 | Tier 2 |
|----------|--------|--------|
| 1-page letter | 1.5–3 s (+2 s first-run init) | 0.4–0.8 s |
| 20-page report, 8 images, 3 tables | 6–10 s | 3–5 s |
| 150-page thesis, TOC, footnotes | 25–40 s | 15–25 s |
| Batch of 20 documents | background service, ~1.2× sum | ~1.1× sum |

Tier 1 initialises once per process, stays warm 60 s after the last conversion, then releases ~80 MB.

### V.6 Correctness Test Corpus (ships with the repo)

120 fixed documents gate every engine change: Word 2007/2010/2016/2021/365 output, Google Docs export, Pages export, LibreOffice output, RTL Arabic and Hebrew, vertical Japanese, a 400-page book with generated TOC, nested tables with merged cells, forms, tracked changes, embedded fonts, corrupt/truncated files, and a zip-bomb DOCX. Each has a checked-in reference render; regressions are diffed page-by-page with a perceptual hash plus a text-extraction diff. **Because nothing in the pipeline is stochastic, a diff is always a real regression — never model noise.**

---

## VI. CORE FEATURE SET (57 Tools)

> **[v5.3]** = new or changed in this revision · **[classical]** = ML implementation replaced with a deterministic algorithm · **[offline]** = network dependency removed in v5.1

### **Category A: PDF Generation & Conversion (8 tools)**

**1. Images → PDF**
- Multi-select, drag reorder, auto-orientation, margin/padding
- Page sizes: A3, A4, A5, A6, Letter, Legal, Tabloid, custom px
- Quality presets: draft (50%), standard (85%), archive (100%), RAW PNG
- Predicted file size shown before running
- Batch mode: one PDF per image, or merge all

**2. Word → PDF (Flagship)** — full spec in **Section V**. Three offline tiers, metric-compatible font matrix, fidelity report. In: `.docx .doc .docm .odt .rtf .wpd .fodt .md .html .txt .epub`

**3. Excel/CSV → PDF**
- Delimiter and encoding auto-detect, preview grid before convert
- Sheet selection, print-area and freeze-pane awareness
- Column widths, header styling, repeat header row per page
- Formula results from cached values; pivot tables rendered as static tables
- Large sheets: auto-split, force orientation, or scale-to-fit-width

**4. PowerPoint → PDF**
- Slides as vector shapes (Tier 1) or images (Tier 2)
- Speaker notes → footnotes, appendix, or separate file
- Animations: skip, or one page per build step
- Aspect ratio auto-detect or forced 4:3 / 16:9
- Handout layouts: 2-up, 3-up with note lines, 6-up

**5. Email (MSG/EML) → PDF**
- Sender / recipients / date / subject header block preserved
- Inline images and attachments embedded
- Thread flattening into one chronological document
- **[offline]** Remote `<img>` tags render as labelled placeholders — also a tracking-pixel defence

**6. Scan & Smart Crop** **[classical]**
- **Engine change [v5.2]:** grayscale → Gaussian blur → adaptive Canny → morphological dilate → `findContours` → largest convex quadrilateral (Douglas-Peucker simplified, area + aspect gated) → perspective warp. Pure OpenCV, no model.
- Real-time camera overlay drawing the detected quad at ~20 fps
- Manual corner handles always available — when detection is unsure it says so and hands over control rather than guessing
- Auto-enhance: denoise, sharpen, contrast, illumination-gradient removal
- Single or multi-page PDF, batch capture with page counter

**7. Batch PDF Merge with Intelligence**
- Merge by filename pattern, date range, or size
- Page-range syntax: `file1:1-5, file2:all, file3:10-15`
- Bookmarks auto-created from filenames
- Blank page insertion between documents (duplex printing)

**8. Paste as PDF** — clipboard text/HTML → instant PDF, Markdown toggle, quick share

---

### **Category B: PDF Manipulation (11 tools)**

**9. Organize Pages**
- Virtualized thumbnail grid (100 px, smooth to 2000+ pages)
- Drag-reorder, multi-select, batch rotate/delete/extract
- Split by custom ranges (`1-10 → file1`, `11-20 → file2`)
- 2-up / 4-up handout layout, booklet imposition
- Page labels (`i`, `1`, `A`) preserved through every operation
- Duplicate pages, blank insertion, odd/even extraction

**10. PDF → Word/RTF**
- Text-layer extraction with heuristic paragraph grouping
- Font-size clustering → heading styles H1–H6
- Table detection from cell bounding boxes and ruling lines
- Hyperlinks preserved; images placed as anchored objects
- Extraction confidence score
- **[v5.3]** Scanned PDFs (no text layer) are detected up front and the tool declines with a clear message — *"This PDF contains images of text, not text. Draftbench cannot read it."* No OCR route exists, and the UI never implies one does.

**11. PDF → Images** — 96/150/220/300/600 dpi · JPG, PNG, WebP, AVIF, TIFF (multi-page) · batch ZIP · SVG vectorization (Potrace tracing, adjustable path simplification)

**12. PDF Compress (with Estimate)**
- Live sample-page preview at the chosen dpi
- Estimate = sample size × page count × structural overhead (±15%)
- Rasterize mode: JPEG at 30–100% quality
- Lossless mode: strip metadata, dedupe identical image XObjects, subset fonts, recompress streams, drop unused objects
- Downsample embedded images while keeping text vector-sharp
- Linearize (fast web view)

**13. Watermark & Annotation**
- Text watermark: diagonal, tiled, top, bottom, corner; opacity, rotation, colour
- Image watermark: logo, opacity, position, scale
- Page numbers: `1/10`, `page 1`, roman, alpha; start offset, skip-first
- Highlight, underline, strikethrough, squiggly markers
- Freehand shapes: line, rect, circle, arrow, polygon
- Text annotations with timestamps and a local-only author name

**14. Digital Signature (Cryptographic)** **[offline]**
- Draw on device or import a signature image
- Self-signed certificate generated on device, or import `.p12`/`.pfx`
- Keys in the **Android Keystore**, hardware-backed (StrongBox where available), non-exportable
- Tap-to-place on the page preview
- Visible appearance + invisible cryptographic signature (PAdES B-B)
- Verify any signed PDF: chain, integrity, modification detection
- **Timestamps are device time**, labelled **"device-attested — not from a timestamp authority."** For PAdES B-T/B-LT the app exports a signing request to complete on a networked machine. Stated in the UI at signing time, not buried in docs.

**15. PDF Search & Index** — full-text search, highlight all, jump between hits, persistent per-file index, regex support, export results as a PDF booklet with page refs and context. **[v5.3]** Requires an existing text layer; a scanned PDF is flagged as image-only *before* the user searches it, so an empty result is never mistaken for an empty document.

**16. PDF Form Filling & Detection** — AcroForm auto-detect (XFA detected and reported, never silently mangled); reusable auto-fill templates; batch fill from CSV; validation (required, regex, date, numeric range); export filled or flattened

**17. PDF Comparison (Diff View)** — side-by-side with synced scroll · visual overlay (red removed / green added) · text-only diff ignoring layout · metadata diff

**18. PDF Info & Metadata Editor** — view/edit title, author, subject, keywords, creator, producer, dates · one-tap sanitize (all metadata + XMP + hidden info) · custom XMP fields

**19. PDF Encryption & Protection** — user and owner passwords · restrict print, hi-res print, copy, edit, annotate, fill, accessibility extract, assemble · AES-256 (PDF 2.0) and AES-128 · remove a password **when the user supplies it** (no brute-forcing, by design)

---

### **Category C: Image Processing (15 tools)**

**20. Resize & Scale** — presets (1920/1280/800/400), exact px, percentage, aspect lock; bilinear / bicubic / Lanczos-3; JPG, PNG, WebP, AVIF, BMP; quality slider; smart resize (contain / cover / centre-fill)

**21. Rotate, Flip, Transpose** — 90/180/270 (lossless for PNG/WebP and lossless JPEG transform where dimensions allow); flip H/V/both; EXIF auto-rotate; free-angle rotation with background fill choice

**22. Crop & Aspect Lock** — draggable crop rect; presets 1:1, 4:3, 16:9, 3:2, golden ratio, custom; **ID photo generator** (35×45 mm, 51×51 mm, 2×2 in @ 300 dpi, white background, head-position guides); document crop using the feature-6 detector

**23. Brightness / Contrast / Saturation / Hue** — sliders −100…+100, real-time on a ≤520 px proxy; gamma; selective colour; colour balance across shadows / midtones / highlights

**24. Scan Mode & Document Enhancement** — adaptive B&W threshold (Sauvola / Otsu, 20–85%); denoise (bilateral, median, morphological); unsharp mask; auto-levels and CLAHE; skew correction from a Hough-derived text angle; shadow and illumination-gradient removal

**25. Format Conversion** — JPG, PNG, WebP, AVIF, GIF (static), BMP, TIFF, ICO, HEIC decode via system codec; quality presets; metadata strip (EXIF, GPS, ICC); RGB ↔ CMYK with bundled ICC profiles; batch convert with pattern rename

**26. Image Compress (with Live Estimate)** — Mode A: quality slider 30–100% · Mode B: target size 0.1–5 MB via binary-search quality with dimension fallback · 256 px sample extrapolation (±20%)

**27. Colour Picker & Palette Generator** — tap to sample (hex / RGB / HSL / CMYK); k-means dominant palette (6–12 swatches); tap to copy; harmony suggestions (complementary, analogous, triadic, split-complementary); WCAG contrast checker between any two swatches

**28. Image Enlargement** **[classical]** *(was "AI Upscaler")*
- **Engine change [v5.2]:** Lanczos-3 resampling + edge-directed interpolation to suppress staircase artifacts + adaptive unsharp masking, with optional iterative refinement for 4×
- 2× and 4× (8× offered with an explicit "diminishing returns" warning)
- **Honest framing in the UI:** *"Resamples what is there. Does not invent detail."* No fabricated texture — which is exactly what you want for evidence, ID documents, and scans
- Instant preview, batch mode, ~0 MB added to the package

**29. Background Removal** **[classical]** *(was U²-Net segmentation)*
- **Engine change [v5.2]:** three cooperating classical tools —
  1. **Colour-range / chroma selection** with tolerance and edge feathering (near-perfect on plain or studio backgrounds)
  2. **Magic-wand flood fill** with contiguous / global modes
  3. **GrabCut** — draw a rough box, two or three foreground/background strokes, iterate
- Manual refinement brush with adjustable hardness for hair and fine edges
- Output: transparent PNG, or solid / gradient / image fill
- **Honest framing:** a few seconds of user input instead of one tap, and a result the user controls rather than one a model chose

**30. Denoise & Restore** **[classical]** — non-local means, bilateral, median, and morphological filters; JPEG artifact (blocking/ringing) reduction; noise-type detection (Gaussian, salt-and-pepper, Poisson) to pick sensible defaults; dust-and-scratch removal for scanned photos. *(Neural super-resolution removed; see feature 28 for enlargement.)*

**31. Image Annotation & Drawing** — freehand with colour, brush size, stylus pressure; shapes (line, rect, circle, arrow, polygon); text overlay with font, size, colour, opacity; **blur or pixelate regions for privacy masking**; grid overlays (rule of thirds, golden spiral); measure tool (distance, angle) with calibration

**32. Batch Image Operations** — apply a filter chain to 100+ images; rename tokens `{name} {n} {ext} {date} {w} {h}`; ZIP export; contact-sheet / grid generation; panorama stitching (ORB feature matching + homography — classical, no model)

**33. Perspective & Lens Correction** — trapezoid/keystone with draggable corner handles; barrel and pincushion distortion; vertical and horizontal straightening

**34. Histogram & Curve Adjustment** — live RGB + luminance histogram; draggable per-channel tone curve; split-toning; tone mapping for high-contrast images

---

### **Category D: Text & Documents (2 tools)** **[v5.3]**

**35. Text → PDF (Multiple Formats)** — TXT, Markdown, HTML, RTF; encoding auto-detect (UTF-8, UTF-16, Latin-1, Windows-1252, Shift-JIS); Markdown with headings, emphasis, code blocks, tables, blockquotes, task lists, footnotes; HTML with a CSS subset and **`data:`-URI images only** (enforced by the WebView policy in IV.3)

**36. Text Correction & Grammar Check** **[offline]** — LanguageTool's **rule-based** core with offline rule sets (~14 MB English, other languages importable); inline suggestions; export corrected text or a marked-up PDF. No n-gram server, no premium API, no statistical model.

> **Removed from this category in v5.3:** OCR (text from images) and Document Scanning & Receipt Recognition. Both depended on a neural recognizer. **Camera scanning itself is unaffected** — capture, edge detection, perspective correction and enhancement live in feature 6 and are pure OpenCV. Draftbench still turns a photo of a page into a clean, cropped, deskewed PDF; that PDF just contains an image of the text rather than the text.

---

### **Category E: Specialized Tools (6 tools)**

**37. QR Code Generate & Read** **[classical]** — generate text, URL, vCard, WiFi, SMS, email, geo, iCalendar; EC level L/M/Q/H; centre logo auto-sized to stay inside the EC budget; colour customization with contrast validation; **ZXing** decoding of multiple codes in one image; batch generate up to 500 from a CSV

**38. Barcode Generate & Scan** **[classical]** — Code128, Code39, EAN-13/8, UPC-A/E, ITF, Codabar, Data Matrix, PDF417, Aztec; ZXing camera scanning with type detection; shipping and inventory label layouts on printable sheets

**39. Icon & Asset Generator** — one image in, full sets out: favicon (16–512), PNG/ICO/ICNS, **Android adaptive icon (fg/bg + monochrome, all densities, `mipmap-anydpi-v26` XML)**, iOS icon set, Material variants, Play feature-graphic sizing

**40. Batch Rename with Intelligence** — tokens `{name} {n} {ext} {date} {time} {uuid} {hash} {parent}`; regex find/replace with live preview; collision auto-suffix; natural sort (`file2` before `file10`); original timestamps preserved

**41. Colour Grading & LUT Application** — built-in LUTs (cinematic, vintage, cool, warm, B&W, high-key, film-neg); import custom `.cube` 3D LUTs; blend mode and opacity; selective application to shadows / midtones / highlights

**42. Collage & Grid Creator** — 2×2, 2×3, 3×3, 3×4 and custom grids; drag-drop fill; spacing, border, radius, background; auto-arrange by date or filename; text overlay for titles and dates

> **Removed from this category in v5.3:** Calendar & Event Extractor — reading dates off an image requires reading the image.

---

### **Category F: Organization & Workflow (6 tools)**

**43. File Manager & Organization** — browse `Documents/Draftbench/`, create folders; favourites; custom tags; sort by name/date/size/type; smart folders (saved filters, e.g. "PDFs from last week"); trash with 30-day retention and manual empty

**44. Recent Files & History** — last 50 files opened or produced; clear history; CSV export for audit trails. Stored in app-private SQLite; it cannot be transmitted.

**45. Custom Templates & Presets** — save any tool's settings as a named template ("compress for email = 2 MB target"); filter presets; PDF layout templates; one-tap apply; share as a `.dbpreset` file or QR code (the QR carries settings, never documents)

**46. Tool Chaining with History** — "Send to…" on every result; visual chain view (`img2pdf → compress → organize → stamp`); 10-step undo/redo; save a chain as a macro and replay it on new files or a whole folder

**47. Encrypted Local Vault & Offline Transfer** **[offline]**
- **No cloud backup. No sync. No server.**
- **Vault:** optional encrypted area in app-private storage. AES-256-GCM, key wrapped by the Android Keystore behind biometric or device credential. Invisible to other apps and to the system gallery.
- **Backup:** a single encrypted `.dbvault` archive (AES-256-GCM, Argon2id KDF from a user passphrase) written anywhere the user chooses through SAF — SD card, USB-OTG, any local destination.
- **Restore:** import and enter the passphrase. **A lost passphrase means lost data** — stated bluntly at setup with a mandatory confirmation. There is no recovery path, because a recovery path needs a server.
- **Device-to-device:** export and move the archive with any transport via the system share sheet. Draftbench declares no networking or Bluetooth permissions.
- **Versioning:** last 5 revisions kept locally, under a user-set space cap.

**48. Export & Share** — system share sheet (receiving app owns transport); export as PDF, ZIP, or a self-contained HTML report; operation reports (what ran, on what, when, with which settings); batch export with naming conventions

---

### **Category G: Performance & Battery (5 tools)**

**49. Battery Saver Mode** — reduced preview resolution, animations off, single-threaded processing, deferred thumbnails; pre-run time estimate; auto-engages below 15% (overridable)

**50. Processing Statistics** — files processed, bytes in/out, time taken; per-tool stats (most used, average duration, failure rate); energy estimate. All local, with an obvious Reset; nothing leaves the device.

**51. Memory Optimization** — live memory display; cache cleanup after 1 hour idle; temp compaction above 500 MB; aggressive mode (clean after every operation); hard ceiling with graceful degradation instead of OOM kills on large batches

**52. Multithreading & Background Processing** — large batches in a foreground service with progress notification; pause / resume / cancel from the notification; worker pool at `availableProcessors − 1`; WorkManager scheduling for "while charging" or overnight (no network constraints exist). **With no inference workloads, the CPU pool is the only resource to schedule — no GPU/NPU contention, no thermal-throttling cliff mid-batch.**

**53. Cache Management** — size by category (thumbnails, temp renders, PDF text indexes); one-tap clear; selective clear by tool or age

---

### **Category H: Accessibility & Customization (4 tools)**

**54. Theme System (4 variants)** — OLED (default), Dark, Light, High Contrast; text scale 100 / 125 / 150 / 200%; font toggle (Roboto vs bundled OpenDyslexic); follows the system dark-mode setting on first run

**55. Gesture Controls** — swipe left → home; swipe right → recent; double-tap → fullscreen preview; pinch-zoom on previews; custom gesture recording with action assignment; every gesture disableable for users with motor impairments

**56. Keyboard Shortcuts** — Ctrl+Z / Ctrl+Y, Ctrl+S, Ctrl+N, Ctrl+O, Tab traversal, `/` for search, Esc to cancel; external Bluetooth/USB keyboard detection; shortcut sheet on `Ctrl+?`

**57. Screen Reader Support (TalkBack)** — every control labelled; meaningful thumbnail descriptions ("page 3 of 12, rotated 90 degrees"); logical focus order; live regions for progress and completion; ≥48×48 dp targets; nothing conveyed by colour alone

---

## VII. TECHNICAL ARCHITECTURE

### VII.1 Stack

| Layer | Choice | Note |
|-------|--------|------|
| Shell | **Kotlin + Jetpack Compose** (recommended) or bare React Native | Expo *managed* workflow cannot host LibreOfficeKit or OpenCV JNI. Compose is the lower-risk choice for a native-heavy app; bare RN is acceptable if JS expertise dominates the team. |
| State | ViewModel + StateFlow / Redux Toolkit | |
| Navigation | Navigation-Compose / React Navigation | |
| UI | Material 3 | `dynamicColor` disabled in OLED mode |
| PDF rasterize | **platform `PdfRenderer`** | zero bytes — it is PDFium, already on the device (VII.5) |
| PDF parse/write | **own parser + emitter** | the Tier 2 emitter already exists; PDFBox-Android is the fallback if the budget allows |
| Office fidelity | **LibreOfficeKit (JNI)** | Tier 1, asset pack |
| Office portable | **Draftbench OOXML engine** | Tier 2, in-package |
| Spreadsheets | **own streaming XLSX/CSV reader** | Apache POI + `ooxml-schemas` is an 18 MB trap — see VII.5.2 |
| Text segmentation | **`android.icu`** | platform ICU, API 24+ — no ICU4J |
| Fonts | **platform fonts + bundled metric-compatible set** | CJK and Noto scripts come from the device (VII.5.5) |
| OCR | **none [v5.3]** | removed — see IV.2 |
| Imaging | **OpenCV, custom-built** (`core, imgproc, photo, calib3d, features2d`, `-Os`, no IPP/TBB/OpenCL, stripped) | scan detection, GrabCut, denoise, stitching, warps — ~4.5 MB/ABI instead of 30–40 |
| Barcodes | **ZXing** | replaces ML Kit |
| Vector trace | Potrace | SVG output |
| Storage | SAF + `MediaStore`, Room/SQLite | scoped-storage compliant |
| Crypto | Android Keystore + platform JCA + minimal ASN.1/CMS | vault + PDF signing; full BouncyCastle is ~9 MB and avoidable (VII.5.5) |
| Background | WorkManager + foreground service | |
| Networking | **none** | no HTTP client in the dependency graph |
| ML runtime | **none** | no ONNX, TFLite, NNAPI, GPU delegate, or model file |

### VII.2 Process & Threading
1. **Workers** run off the main thread in a bounded pool; every long operation is cancellable and reports **determinate** progress (possible precisely because runtimes are predictable).
2. **LibreOfficeKit runs in an isolated `:converter` process.** A native crash kills that process, not the app; the UI falls back to Tier 2 with a visible notice.
3. **Streaming, not slurping:** PDFs and DOCX packages are read incrementally. A 500 MB PDF must never be fully materialized in heap.

### VII.3 Storage Layout

```
Documents/Draftbench/          ← user-visible output (SAF/MediaStore)
  ├── Converted/
  ├── Scans/
  └── Templates/

<app-private>/                 ← not user-visible
  ├── vault/                   ← encrypted, Keystore-wrapped
  ├── cache/
  └── draftbench.db            ← metadata, history, tags, presets
```

### VII.4 Build Variants & Size

Sizes are **delivered download size for one ABI (arm64-v8a)** — the number a user actually pays for — not the fat universal APK. See **VII.5** for how each figure is reached.

| Variant | Contents | Naive | **Target** |
|---------|----------|-------|-----------|
| **Core** (Play base / F-Droid default) | All 57 tools, Tier 2 + Tier 3 Word engine, fonts, imaging, ZXing | ~45 MB | **≤ 24 MB** |
| **+ Fidelity pack** (install-time asset pack, optional) | LibreOfficeKit, trimmed, arm64 only | +185 MB | **+70–110 MB** |
| **Complete APK** (GitHub / F-Droid full flavour, arm64) | Everything, one file, no store and no network needed | ~230 MB | **~95–130 MB** |
| Universal fat APK (all ABIs) | last-resort artifact | — | ~2.2× the native portion — **publish per-ABI APKs instead** |

Play Asset Delivery packs are fetched by **Google Play at install time**, never by Draftbench at runtime. Users who object can install the Complete APK from an SD card and never touch a store.

---

## VII.5 SIZE BUDGET & MINIMIZATION PLAN

The honest answer to "how small can this be?": **Core ≤ 24 MB delivered, all 57 features intact, no functionality traded away.** Around 14–16 MB is reachable but costs 4–6 weeks and puts hand-written cryptographic and PDF-parsing code on the critical path. The recommendation below stops before that line.

### VII.5.1 Where the bytes actually go

Naive figures assume the obvious library for each job. Every "target" line is a specific technique, not optimism.

| Component | Naive | Target | Technique |
|-----------|------:|-------:|-----------|
| Compose + AndroidX + Kotlin stdlib | 6.0 | **4.0** | R8 full mode, `resConfigs`, no `material-icons-extended`, prune unused AndroidX |
| Draftbench engines & UI code (OOXML layout, PDF emitter, 57 tools) | 3.0 | **2.5** | — |
| Metric-compatible fonts (Carlito, Caladea, Liberation ×3, Gelasio, Selawik) | 6.0 | **4.5** | ship 4 styles for the common four families, regular+bold only for the rest |
| Noto Latin / Greek / Cyrillic / Arabic / Hebrew / Devanagari / Thai | 6.0 | **0** | **use the platform fonts** — present on every Android 9+ device |
| Noto Sans + Serif **CJK** | 20–40 | **0** | **use `/system/fonts/NotoSansCJK*.ttc`**, subset-embed into the output PDF at write time. This single item is the largest saving available |
| OpenDyslexic (a11y) | 0.5 | **0.5** | keep — it is a feature |
| PDF rasterization (bundled PDFium) | 7.0/ABI | **0** | **platform `PdfRenderer`** (itself PDFium, already on the device) for thumbnails, previews, PDF→Images, and the rasterize-compress path |
| PDF parse/write (PDFBox-Android) | 5.0 | **0.6** | Tier 2 already contains our own PDF *emitter*; add a focused parser for features 9–19 |
| Crypto — full BouncyCastle `bcprov`+`bcpkix` | 12.0 | **0.15** | platform JCA + AndroidKeyStore for hashing, RSA/EC and AES-GCM; a minimal ASN.1/CMS encoder for PAdES; `libargon2` (~50 KB) for the vault KDF |
| Spreadsheets — Apache POI + `ooxml-schemas` | 18.0 | **0.2** | own streaming XLSX reader. XLSX is zipped XML; `sheet1.xml` + `sharedStrings.xml` via SAX is a small, boring class |
| Imaging — full OpenCV | 30–40/ABI | **4.5** | custom build, `BUILD_LIST=core,imgproc,photo,calib3d,features2d`, `-Os`, no IPP/TBB/OpenCL, no Java wrapper, stripped |
| ZXing core | 0.5 | **0.5** | keep |
| Potrace (SVG trace) | 0.06 | **0.06** | keep |
| ICU — line breaking (UAX-14), word segmentation | 12.0 | **0** | **`android.icu.text.BreakIterator`** is in the platform from API 24. minSdk is 28 |
| Grammar & spelling — full LanguageTool + EN resources | 15.0 | **2.0** | Hunspell + a curated rule set in Core; the full LanguageTool rule set becomes an optional asset pack |
| ICC profiles (CMYK) | 2.0 | **0.5** | one open CMYK profile, not a set |
| Built-in LUTs | 3.0 | **0.3** | 17³ instead of 33³, and generate the parametric ones (warm/cool/B&W) in code |
| Icons, drawables, misc resources | 2.0 | **0.7** | VectorDrawable only; the one raster is the launcher icon |
| **Total (arm64 delivered)** | **≈ 150–170** | **≈ 21** | |

### VII.5.2 The four traps

Each of these silently adds 8–20 MB and is easy to merge without noticing:

1. **`androidx.compose.material:material-icons-extended`** — thousands of generated icons for the three you use. Reference individual icons or draw your own.
2. **Apache POI with `ooxml-schemas`** — ~15 MB of XMLBeans-generated classes, and painful on Android besides. Draftbench parses OOXML itself already.
3. **Full BouncyCastle** — ~9 MB to obtain a CMS encoder the platform *almost* gives you. Pull in a minimal ASN.1 layer instead.
4. **A fat universal APK** — every native lib for every ABI in one file. Use App Bundle ABI splits on Play and publish per-ABI APKs on GitHub, with a universal build offered only as an explicit fallback download.

Add to the list: any ML runtime (already banned by the IV.3 gates — worth remembering those gates are also *size* gates).

### VII.5.3 Three tiers of saving, and where to stop

**Tier A — free wins. No functional risk. Do all of them.**
Platform `PdfRenderer` · platform fonts including CJK · `android.icu` · drop POI · drop `material-icons-extended` · ABI splits · R8 full mode + resource shrinking · custom trimmed OpenCV.
→ **Core ≈ 28 MB.** Roughly a week of build work, no feature changes.

**Tier B — cheap and low-risk. Recommended.**
Own streaming XLSX reader · minimal ASN.1/CMS instead of BouncyCastle · Hunspell + curated rules in Core with full LanguageTool as an asset pack · procedural LUTs · single CMYK profile.
→ **Core ≈ 21–24 MB.** Around two further weeks. The only sensitive item is the CMS encoder (see VII.5.5).

**Tier C — aggressive. Not recommended for v1.**
Replace PDFBox entirely with our own parser *including* AES-256 encryption/decryption · replace OpenCV with hand-written kernels (Canny, contours, warp, GrabCut, non-local means, ORB) · Views instead of Compose.
→ **Core ≈ 14–16 MB**, at the cost of 4–6 weeks and putting hand-rolled crypto and image kernels on the critical path next to the Word engine. **The 7 MB is not worth the risk in v1.** Revisit for v2 once the corpus and test suite are mature.

**Decision: ship Tier A + Tier B. Core target ≤ 24 MB, hard-gated in CI.**

### VII.5.4 Making it stick

A size budget with no gate regresses within a month.

- **CI gate:** `bundletool get-size total --dimensions=ABI,SDK` on every PR. Fail the build if arm64 Core delivered size exceeds **24 MB**, or if any single dependency adds more than 500 KB without an explicit waiver in the PR description.
- **Per-PR size diff** posted as a comment, so a 3 MB jump is visible at review time rather than at release.
- **APK Analyzer** in the release checklist, with the top-20 contributors recorded per release so drift has a paper trail.
- **Dependency review rule:** anything above 1 MB needs a written justification and a check for a platform equivalent first. The platform is remarkably generous — PDF rendering, ICU, fonts, crypto, and codecs are all already on the device.

### VII.5.5 Risks this plan creates, stated plainly

| Technique | Risk | Mitigation |
|-----------|------|------------|
| Platform fonts, incl. CJK | OEMs replace or rename system fonts; file paths are not a stable API. `SystemFonts.getAvailableFonts()` is API 29+, and minSdk is 28 | Discovery layer: `SystemFonts` on 29+, `/system/fonts` scan on 28, family-name matching, and a 1.5 MB bundled Latin fallback if nothing suitable is found. Cache the resolution. |
| Embedding a platform font into an output PDF | An OEM-supplied font may forbid embedding | **Read the OS/2 `fsType` bits before embedding.** If embedding is restricted, substitute a bundled metric-compatible face and record it in the fidelity report — never emit a PDF that violates a font licence |
| Platform `PdfRenderer` | Cannot open encrypted PDFs (`SecurityException`); no per-annotation control; rendering varies slightly by API level | Decrypt to a temp file with our own code first, then render. Keep PDFium as an optional component inside the Fidelity pack for the few tools that need finer control |
| Minimal ASN.1 / CMS for PAdES | Security-sensitive, hand-written code | Validate every signature against Adobe Acrobat and the EU DSS verifier in CI; a malformed signature must fail loudly, never silently produce an invalid one. If validation proves troublesome, accept `bcpkix` alone (~1 MB) rather than the full provider |
| Own XLSX reader | Legacy binary `.xls` (BIFF8) is not covered | Support `.xlsx`/`.csv`/`.tsv` in Core; declare `.xls` unsupported with a clear message (or route it through the Fidelity pack, which handles it natively) |
| Trimmed OpenCV | A later feature needs an excluded module | The module list lives in one build file with a comment explaining the budget; adding a module is a reviewed decision, not an accident |
| R8 full mode | Reflection-heavy libraries break at runtime | Keep rules per library, plus a smoke-test suite over all 57 tools running against the release build, not just debug |

### VII.5.6 Sizing note

Every figure in this section is a **planning estimate from published library sizes, not a measurement of this codebase** — it does not exist yet. Before Phase 2 begins, run a **one-week size spike**: a skeleton app with the real dependency set, one representative tool per category, R8 and ABI splits configured, measured with `bundletool`. That produces the numbers this budget then gets held to. Expect ±20% on individual lines and rather better than that on the total, since the large items (fonts, PDFium, ICU, POI, BouncyCastle) are eliminated outright rather than shrunk.

---

## VIII. OLED THEME SPECIFICATIONS

### Colour Palette (OLED Mode — Default)

| Element | Colour | Hex | RGB | Use |
|---------|--------|-----|-----|-----|
| Background | True Black | `#000000` | 0,0,0 | Screen bg, full bleed |
| Surface | Deep Navy | `#0F1520` | 15,21,32 | Cards, sections |
| Surface Alt | Darker Navy | `#0A0F19` | 10,15,25 | Pressed state, elevation |
| Text Primary | Cool White | `#E8EEF8` | 232,238,248 | Body text, labels |
| Text Secondary | Muted Blue | `#8B9AB5` | 139,154,181 | Hints, secondary info |
| Text Tertiary | Subdued | `#5A6A85` | 90,106,133 | Disabled, very dim |
| Accent Primary | Mid Blue | `#5B8DEF` | 91,141,239 | Buttons, active states |
| Accent Light | Bright Blue | `#7CA5F6` | 124,165,246 | Hover, emphasis |
| Accent Muted | Dim Blue | `#3D5FA8` | 61,95,168 | Inactive state |
| Success | Soft Green | `#4CC38A` | 76,195,138 | Completion, offline badge |
| Alert | Coral Orange | `#E08A5A` | 224,138,90 | Errors, warnings, delete |
| Info | Cyan | `#5DD9FF` | 93,217,255 | Info badges |
| Link | Bright Blue | `#6BA3FF` | 107,163,255 | Hyperlinks |
| Border | Hairline Navy | `#1A2130` | 26,33,48 | Card and input borders |

### Contrast Ratios (WCAG)
Text Primary on bg **14.2:1** ✅ AAA · Text Secondary **5.1:1** ✅ AA · Accent **4.8:1** ✅ AA · component boundaries **≥3:1** ✅ AA (1.4.11)

### Component Styling
- **Buttons:** filled (blue bg, `#000` label) or ghost (transparent, 1.5 px blue border)
- **Cards:** `#0F1520` fill, 1 px `#1A2130` border, 16 px radius, shadow `rgba(0,0,0,0.5)` 1 px
- **Inputs:** 1 px `#1A2130`, focus `#5B8DEF` 2 px, error `#E08A5A`
- **Progress:** 2 px height, blue fill on `#1A2130` track
- **Modals:** `rgba(0,0,0,0.7)` scrim
- **Badges:** coloured fill with `#000` text on light accents
- **Ripple:** `rgba(232,238,248,0.08)` — subtle, never a flash
- **Shadows:** minimal; elevation is expressed with border and surface tone

### Animation
Fade 200 ms · slide 300 ms · standard easing · nothing above 3 Hz (WCAG 2.3.1) · honours the system "Remove animations" setting and an in-app reduced-motion toggle

---

## IX. USER EXPERIENCE FLOWS

### Onboarding (first launch)
1. **Welcome:** the mark, then *"Draftbench. Your documents never leave this device — it can't send them."*
2. **Three slides:** PDF tools · Image & scanning tools · Organization and chaining
3. **The Guarantees screen** (IV.5) — shown once, always reachable later
4. **Permissions:** camera requested *in context* at first use, never up front. Storage via SAF pickers. **No microphone prompt exists any more.**
5. **Theme choice:** OLED (recommended) · Dark · Light · High Contrast
6. **Optional:** set up the Encrypted Vault (off by default, with the lost-passphrase warning)
7. **Home:** tool grid + search

### Tool Entry (any tool)
1. Prominent dropzone → drag or tap to browse
2. File cards render immediately (thumbnail + metadata)
3. Grouped settings with sensible defaults
4. Live preview / size estimate where applicable
5. Primary "Run" button, always in the same place
6. Determinate progress with a cancel affordance
7. Result card → Share · Save · Send to…

### Batch Workflow: "Compress 10 PDFs and email them"
1. Home → **Compress PDF** → drop 10 PDFs
2. Adjust dpi/quality — estimate updates live
3. **Estimate** → *"≈ 45 MB total (from 180 MB)"*
4. **Compress** → progress bar, notification if backgrounded
5. Results: 10 files + **Export as ZIP**
6. **Send to…** → system share sheet → the mail app sends it (Draftbench cannot)

### Word → PDF Flow (flagship)
1. Home → **Word → PDF** → drop `report.docx`
2. Card shows 14 pages, 2.1 MB, fonts detected
3. Engine selector shows **Tier 2 — Native** (or Tier 1 if the Fidelity pack is installed)
4. Options collapsed to defaults; power users expand
5. **Preview page 1** in ~0.5 s before committing to the whole document
6. Convert → progress → **fidelity report** (V.3)
7. Below 80% fidelity without Tier 1, an inline card explains what the Fidelity Engine would fix

### Background Removal Flow **[v5.2 — new interaction]**
1. Drop image → Draftbench proposes the likely method (plain background detected → colour-range; complex → GrabCut box)
2. User draws a rough box, or taps the background colour
3. Result previews instantly; two or three refinement strokes tighten it
4. Refinement brush for hair and fine edges → export transparent PNG or a filled background

Slower than a one-tap model, and entirely under the user's control. The UI never pretends it happened automatically.

### Undo/Redo
10-step in-memory stack per tool session, cleared on tool switch · `Ctrl+Z` / `Ctrl+Y` with a keyboard · context-aware top-bar buttons otherwise

---

## X. PERFORMANCE TARGETS

**[v5.2]** Faster and tighter across the board — no inference, no model load, no NNAPI warm-up.

| Operation | Target | Device |
|-----------|--------|--------|
| Cold app launch | **< 1.5 s** | Pixel 4a |
| Word → PDF, 1 page (Tier 2) | 0.4–0.8 s | Pixel 4a |
| Word → PDF, 20 pages (Tier 1) | 6–10 s | Pixel 4a |
| PDF compress, 10 pages | 8–15 s | Pixel 4a |
| Batch image resize, 100 files | 30–45 s | Pixel 4a |
| Scan detect + crop, 1 photo | **0.3–0.8 s** | Pixel 4a |
| Background removal — colour range | **< 0.5 s** | Pixel 4a |
| Background removal — GrabCut, 5 iterations | **2–4 s** | Pixel 4a |
| Image enlarge 4×, 1 MP source | **2–4 s** (was 10–18 s) | Pixel 4a |
| Denoise (non-local means), 8 MP | 4–8 s | Pixel 4a |
| Signature drawing | 60 fps | Pixel 4a |
| Organize view, 100 pages | 3–5 s | Pixel 4a |

**Memory:** < 280 MB RSS for the UI process (down from 350 MB — no model residency). The `:converter` process may peak at 300 MB during Tier 1 and releases after 60 s idle.
**Minimum device:** 2 GB RAM, no GPU or NPU requirement.
**Storage:** user data unbounded; cache self-limits at 500 MB.

---

## XI. ROLLOUT & MONETIZATION

### Deployment
1. **Closed Alpha** — internal + 20 testers, 1 week
2. **Closed Beta** — Play, 100–500 users, 2 weeks
3. **Open Beta** — Play, 2 weeks
4. **Production 1.0.0**

### Distribution
- **Google Play** — Core base + the Fidelity asset pack
- **F-Droid** — Core, fully unlocked, reproducible (now much easier to accept: no model blobs, no proprietary runtime, no Play Services)
- **GitHub Releases** — Complete APK, signed, published SHA-256, reproducible-build instructions

### Monetization

Subscriptions and metering need a network round-trip; both are removed.

| Tier | Contents | Price |
|------|----------|-------|
| **Free** | All 57 tools, unlimited processing, no ads, no watermarks, no caps | $0 |
| **Supporter unlock** (optional, one-time) | Cosmetic only: extra themes, custom accent colours, home layouts. Plus priority support and a credits mention. **No tool is gated.** | one-time IAP |

- Verification uses Play Billing's **locally cached, signed purchase token**, validated offline against an embedded public key. No verification server.
- F-Droid and Complete-APK builds have no billing library at all.
- **No ads. No tracking. No analytics SDK. No A/B testing. No remote config.**
- Realistic expectation: low-single-digit conversion. The business case rests on reputation and the Complete APK, not funnel optimization.

### Privacy Policy (in full)
> Draftbench does not collect, transmit, or store any of your data anywhere except on your own device. The app does not have permission to access the internet or your microphone. There is no account, no analytics, no crash reporting, and no advertising. Your files stay in the folder you choose. If you delete the app, that data goes with it unless you exported it yourself.

Play Data Safety declaration: **no data collected, no data shared** — verifiable from the manifest, which is the point.

---

## XII. DEVELOPMENT CHECKLIST

### Phase 0 — Foundations (Weeks 1–2)
- [ ] Repo, CI, signing, reproducible builds
- [ ] **Offline + no-ML + determinism CI gates (IV.3) before any feature code**
- [ ] **Size spike (VII.5.6):** skeleton app, real dependency set, one tool per category, R8 + ABI splits, measured with `bundletool` — this sets the real budget
- [ ] **Size CI gate at 24 MB** (arm64 Core, delivered) with a per-PR size diff comment
- [ ] Brand assets integrated: adaptive icon, monochrome, splash, in-app mark
- [ ] Theme system (4 variants), text scaling, reduced motion

### Phase 1 — Shell (Weeks 3–5)
- [ ] Home grid, search, tool registry
- [ ] Tool frame, dropzone, file cards, SAF integration
- [ ] Guarantees screen (live permission + package read)
- [ ] Background service and progress notifications

### Phase 2 — Word → PDF Tier 2 & 3 (Weeks 6–11) **[flagship]**
- [ ] OPC parser, style resolution chain, numbering
- [ ] Layout engine: lines, tabs, tables, floats
- [ ] Pagination, sections, headers/footers, footnotes
- [ ] Two-pass fields, TOC, bookmarks, hyperlinks
- [ ] Font matrix + embedded-font extraction
- [ ] Fidelity report + salvage tier
- [ ] **120-document corpus green**

### Phase 3 — Core PDF Tools (Weeks 12–15)
- [ ] Images → PDF · Organize · PDF → Images · Compress (+ estimate) · Merge/Split · Metadata · Encryption · Search · Forms · Diff

### Phase 4 — Image Tools (Weeks 16–19)
- [ ] Resize · Rotate · Crop · Adjust · Convert · Compress · Colour picker · Annotation · Scan mode · Histogram/Curves · LUTs

### Phase 5 — OpenCV Tools + Tier 1 (Weeks 20–23)
- [ ] Scan detection (Canny/contour pipeline) + perspective warp
- [ ] GrabCut background removal + refinement brush
- [ ] Enlargement (Lanczos + EDI), denoise suite, stitching
- [ ] LibreOfficeKit JNI in an isolated process, asset-pack packaging, **licence compliance sign-off**

### Phase 6 — Specialized & Workflow (Weeks 24–26)
- [ ] QR/Barcode (ZXing) · Icon generator · Batch rename · Signature + Keystore · Vault + encrypted export · Templates · Chaining/macros

### Phase 7 — Polish, A11y, Launch (Weeks 27–28+)
- [ ] Perf and memory tuning against Section X
- [ ] TalkBack pass, high-contrast pass, 200% text pass
- [ ] Device matrix: Android 9–15, **2 GB and 4 GB devices**, tablets, foldables
- [ ] Reproducible build verified on a second machine
- [ ] Play + F-Droid + GitHub release

**Estimate: 24–28 weeks, 2 full-time developers.** Down from 26–30 in v5.2 and 30–34 in v5.1 — no model integration, no inference tuning, no delegate fallback matrix, no model licence review, and now no OCR engine, language-pack import flow, or rules engines for receipts and dates. **The Word → PDF engine and LibreOfficeKit integration are the critical path and account for roughly 40% of the schedule; everything else can slip without moving the launch date.**

---

## XIII. SUCCESS METRICS

With no analytics SDK, **none of these are measured inside the app.** They come from Play Console aggregates, F-Droid counts, store reviews, and voluntary feedback. A deliberate trade: the privacy claim is worth more than the dashboard.

| Metric | Target | Source |
|--------|--------|--------|
| Installs, month 1 | 10K+ | Play Console |
| Day-7 retention | > 40% | Play Console (aggregate) |
| Crash rate | < 0.5% | Play vitals (OS-level) |
| ANR rate | < 0.2% | Play vitals |
| Play rating | 4.5+ | Store |
| Word → PDF fidelity ≥ 90% | on 95% of the 120-doc corpus | Internal CI |
| Output determinism | 100% hash match across device profiles | Internal CI |
| Complete-APK downloads | 5K+ month 1 | GitHub release stats |

---

## XIV. KNOWN LIMITATIONS & ROADMAP

### v1 Limitations (stated plainly, in-app where relevant)
- **Draftbench cannot read text in an image. [v5.3]** This is the largest limitation in the product and the most important one to communicate honestly:
  - No OCR, no searchable-PDF output, no receipt/invoice parsing, no business-card capture, no event extraction from photos.
  - **PDF Search (15)** and **PDF → Word (10)** work only on PDFs that already carry a text layer. Both detect an image-only PDF and say so before the user acts.
  - **Camera scanning is unaffected (6).** Capture, edge detection, perspective correction, deskew, enhancement and multi-page PDF output are all pure OpenCV. You get a clean, sharp, small PDF of the page — it just isn't searchable.
  - Users who need OCR should be pointed to a dedicated OCR app rather than sold a feature that doesn't exist. The Guarantees screen (IV.5) states this plainly.
- **No handwriting recognition, no translation, no speech transcription.** Removed, not hidden. If a user needs these, the app says so instead of shipping a bad version.
- **Background removal needs user input** on complex or cluttered backgrounds. Plain backgrounds are one tap; a person in front of a bookshelf is 20 seconds of strokes.
- **Enlargement does not invent detail.** A 4× blurry photo comes back as a larger, sharper, still-blurry photo. That is the honest ceiling of resampling.
- **Tier 1 fidelity requires the Fidelity pack** (70–110 MB, optional, arm64). Without it, complex DOCX layouts are approximated by Tier 2. This is by far the largest artifact in the project and is deliberately not part of the Core download.
- **Signature timestamps are device-attested,** not authority-attested. Insufficient where PAdES B-T is legally required.
- **No cloud, no sync, no multi-device.** By design. A lost device with an un-exported vault means lost data.
- **XFA PDF forms unsupported** — detected and reported, never silently mangled.
- **No video processing.** Out of scope.
- **Play Asset Delivery needs the device online once at install time**, though the app never does. The Complete APK avoids even that.

### v2+ Roadmap (all achievable without ML)
- Watch-folder automation — auto-process new files, entirely local
- Tablet and foldable split-pane UI, landscape optimization
- Deeper imposition and prepress tools (bleed, crop marks, N-up, signatures for booklet printing)
- Redaction with true content removal (not just black boxes) plus verification
- A local intent API so other apps can invoke Draftbench tools without either app touching the network
- Scriptable macro language for chains, with import/export
- **If ML or OCR is ever reconsidered:** it ships as a clearly-labelled optional pack, never in the base build, and never on by default — so the zero-ML and determinism guarantees stay intact for everyone who doesn't opt in, and the Core APK stays honest. This is the *only* acceptable way OCR comes back.

---

## XV. BUILD & RELEASE

```bash
# Core build (no asset packs, F-Droid compatible)
./gradlew :app:assembleCoreRelease

# Play bundle with the Fidelity install-time asset pack
./gradlew :app:bundlePlayRelease

# Complete APK, per-ABI (everything bundled, ~95-130 MB for arm64)
./gradlew :app:assembleCompleteRelease

# Size gate - fails if arm64 Core delivered size exceeds the 24 MB budget
bundletool get-size total --dimensions=ABI,SDK --apks=core.apks
./gradlew verifySizeBudget

# Mandatory gates — CI runs these before signing
./gradlew verifyNoNetworkPermission verifyNoAudioPermission \
          verifyDependencyBlocklist verifyNoMlArtifacts verifyNoSocketSymbols
./gradlew connectedAndroidTest --tests '*GuaranteesTest'

# Determinism: same input twice, two device profiles, identical hashes
./gradlew :engine:determinismTest

# Word->PDF fidelity regression against the 120-document corpus
./gradlew :engine:fidelityCorpusTest

# Reproducible build verification
./gradlew clean assembleCompleteRelease && sha256sum app/build/outputs/apk/complete/release/*.apk
```

---

## FINAL NOTE: DESIGN PHILOSOPHY

**Draftbench v5.2 rests on eight principles:**

1. **Offline is not a feature, it is the architecture.** No internet permission. Everything else follows.
2. **No machine learning, no exceptions.** Every result is a documented algorithm with visible parameters — reproducible, auditable, explainable. No weights, no runtime, no footnote.
3. **Privacy by impossibility, not by promise.** Anyone can verify both claims in ten seconds with a permission viewer and an unzip.
4. **Word → PDF is the flagship.** Most converters are cloud-dependent or bad. Draftbench is neither.
5. **Honest about limits.** Fidelity reports, engine disclosure, device-attested timestamps, "this resamples, it does not invent," "this PDF is an image of text, not text," "lose the passphrase and lose the data." Removed features are named, not quietly missing.
6. **OLED-optimized.** True black, restrained colour, fewer lit pixels — down to the empty counter in the logo.
7. **Accessible.** Four themes, 200% text, TalkBack throughout, nothing conveyed by colour alone, and it runs on a 2 GB phone.
8. **Complete within its remit.** 57 tools, chained, presettable, batchable. It manipulates documents and images; it does not interpret them. Not a lite app — a professional tool suite that fits in your pocket, never phones home, and never guesses.

---

**Version:** 5.3 · **Last Updated:** 2026-07-25 · **Status:** Ready for Development
