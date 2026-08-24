# Draftbench

On-device document and image tools for Android. **No internet permission. No machine learning.**

- Specification: [DRAFTBENCH_SPEC_v5.3.md](DRAFTBENCH_SPEC_v5.3.md)
- Brand assets: [assets/logo/](assets/logo/)

## Status

Phase 0–1 scaffold. 4 of 57 tools implemented end to end. Debug APK 24.0 MB.

| Area | State |
|------|-------|
| Gradle project, AGP 8.7.3 / Kotlin 2.0.21 / Compose | done |
| Manifest without `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO` | done |
| Build gates: no-network, dependency blocklist, no-ML artifacts, size budget | done |
| Brand: adaptive icon + monochrome themed icon + in-app mark | done |
| Theme system, 4 variants + text scaling | done |
| Tool registry, all 57 tools, with a self-check on numbering | done |
| Home grid + search + planned-tool screens | done |
| Guarantees screen, live from `PackageManager` | done |
| **Tool 1 — Images → PDF** (platform `PdfDocument`, zero dependencies) | done |
| **Tool 8 — Paste as PDF** | done |
| **Tool 35 — Text → PDF** (TXT, Markdown, HTML, RTF) | done |
| **Tool 54 — Themes & Text Size** | done |
| Remaining 53 tools | specified, not built |

**Unverified at runtime.** Everything compiles, but no build has yet run on a
device or emulator. The Markdown parser, the RTF extractor and the encoding
detector have never executed against real input.

## Build

```bash
./gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Install with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release build, which also runs the size gate:

```bash
./gradlew :app:assembleRelease
```

## Guarantee gates

These run automatically before every `assemble` and as part of `check`. They are
the product promise expressed as build failures.

```bash
./gradlew :app:verifyNoNetworkPermission :app:verifyDependencyBlocklist :app:verifyNoMlArtifacts
```

- `verifyNoNetworkPermission` — fails if `INTERNET`, `ACCESS_NETWORK_STATE` or
  `RECORD_AUDIO` appear in any manifest, **including one merged in by a library**.
- `verifyDependencyBlocklist` — fails if an HTTP client or any ML runtime
  (ONNX, TFLite, ML Kit, PyTorch, Whisper, Tesseract) reaches the runtime classpath.
- `verifyNoMlArtifacts` — fails if model weights (`.onnx`, `.tflite`, `.gguf`,
  `.traineddata`, …) are packaged.
- `verifySizeBudget` — fails if a release APK exceeds the budget. Default 100 MB;
  override with `-Pdraftbench.sizeBudgetMb=…`.

## Requirements

- JDK 17+ (Android Studio's bundled JBR is fine)
- Android SDK platform 34, build-tools 34+
- Gradle 8.13 via the wrapper

## Layout

```
app/src/main/java/com/draftbench/
  MainActivity.kt
  tools/
    ToolRegistry.kt            all 57 tools as data; the UI reads only this
    imagestopdf/
      ImagesToPdfEngine.kt     conversion, off the main thread
      ImagesToPdfScreen.kt     dropzone, options, progress, result
  ui/
    DraftbenchApp.kt           navigation and the tool frame
    common/Components.kt       card, mark, offline chip, thin progress
    guarantees/                the screen that proves the claims
    home/HomeScreen.kt         grid + search
    settings/ThemeScreen.kt    tool 54
    theme/                     palette and Material mapping
```

## Adding a tool

1. Flip its `status` to `ToolStatus.READY` in `ToolRegistry.kt`.
2. Add a branch for its `id` in `DraftbenchApp.kt`.
3. Put the work in an engine object that takes a `Context` and returns a result —
   no Android UI types in engine code, so it stays unit-testable.
