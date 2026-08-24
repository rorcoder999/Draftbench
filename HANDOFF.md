# Draftbench — handoff notes

Context for continuing this project in a fresh session.

## What it is

An offline-only Android document and image toolkit. Kotlin + Jetpack Compose.
Full specification in [DRAFTBENCH_SPEC_v5.3.md](DRAFTBENCH_SPEC_v5.3.md) — read
Sections IV (the guarantees), V (the Word → PDF engine) and VII.5 (size budget)
before making architectural decisions.

## Non-negotiable invariants

These are the product, not preferences. CI gates in `app/build.gradle.kts`
enforce them and must stay passing:

1. **No `INTERNET`, `ACCESS_NETWORK_STATE` or `RECORD_AUDIO` permission**, ever —
   including via a merged library manifest. `verifyNoNetworkPermission` parses
   the XML rather than grepping, so a comment mentioning a permission is fine.
   **This one still holds and is still absolute.**
2. ~~No machine learning.~~ **Lifted 2026-08-12 by the project owner.** OCR
   (feature 58) uses the bundled ML Kit Latin recogniser. It runs on device and
   the app still has no way to reach a network, so the offline guarantee above is
   untouched — the *determinism* guarantee is what was traded away, and only for
   that one tool. `verifyDependencyBlocklist` still blocks network clients and
   the heavyweight ML runtimes; `verifyNoMlArtifacts` now only stops loose model
   files being committed into `src/`, since a model must arrive as a declared
   dependency with a version and a licence trail.
3. **Say what does not work.** Every tool that approximates, drops or refuses
   something states it in the UI. Fidelity reports, "this resamples, it does not
   invent detail", and now "the output is a guess, check it". Do not soften
   these. The Guarantees screen was rewritten when OCR landed — if the product's
   behaviour changes again, that screen changes in the same commit.
4. Size budget 100 MB (user-agreed ceiling; spec target is 24 MB).

## Current state

All 57 tools are implemented and wired. The `AnnotateScreen.kt` name collision
(a private `Stroke` shadowed by Compose's `drawscope.Stroke`, renamed to `Mark`)
is fixed and **confirmed to compile** — the whole of `app/src/main` type-checks
under Kotlin 2.0.21 with the Compose plugin. See *Build* for how that was
verified without Gradle.

**Nothing has ever run on a device.** Every tool compiles but none has been
executed. Treat all runtime behaviour as unverified. Getting the APK onto the
phone and finding out which tools actually work is worth more than any new
feature.

## Build

The environment used for development could not run Gradle — the daemon fails
with `java.io.IOException: Unable to establish loopback connection`. Confirmed
again on 2026-08-11, including outside the tool sandbox and with
`-Djava.net.preferIPv4Stack=true`. `gradlew --version` works, because it needs no
daemon. **The user runs builds and shares `build.log`.** Ask them to run:

```
.\gradlew.bat :app:assembleDebug > build.log 2>&1
```

then read `build.log` directly rather than asking them to paste it.

### Verifying compilation without Gradle

The Kotlin compiler runs fine in-process — only Gradle's daemon IPC is broken.
Everything needed is already in `~/.gradle/caches/modules-2/files-2.1`: the
2.0.21 compiler, the Compose compiler plugin, JUnit, and every dependency
(`.aar`s yield a `classes.jar`). Two scripts in `scripts/` do this:

```
.\scripts\verify-tests.ps1      # engines + unit tests, runs JUnit
.\scripts\verify-compile.ps1    # type-checks all of app/src/main with Compose
```

Last run: **105 tests passing**, and **all 94 main sources compile**.
`scripts\build-apk.ps1` was re-run on 2026-08-18 against unchanged sources and
went green end to end — 96 Kotlin files compiled, 3 dex files, 133 assets,
20.9 MB signed APK, byte-identical in size to the 2026-08-12 build. Catching a
Compose type error in seconds beats waiting on a round trip, so run these before
asking for a real build.

`verify-compile.ps1` pins Compose, activity, lifecycle, navigation and core to
the versions the build declares. That pinning is not cosmetic: while it resolved
"highest in the cache" it accepted `TextOverflow.MiddleEllipsis`, which needs
Compose 1.8, against a project on the 2024.10.01 BOM — a green here that Gradle
would have rejected. **If a dependency version changes in `build.gradle.kts`,
update `$pins` to match or the script goes back to lying.**

Remaining honest caveats, also stated in the scripts: neither runs aapt (the one
`R.drawable` reference is stubbed), merges manifests, dexes, or runs the IV.3
gates. A green run means the Kotlin type-checks — not that `:app:assembleDebug`
is green. They also need a populated Gradle cache, so a real build has to have
happened at least once on the machine.

`JAVA_HOME` is set permanently to Android Studio's JBR. SDK at
`%LOCALAPPDATA%\Android\Sdk`, platform 34, Gradle 8.13, AGP 8.7.3,
Kotlin 2.0.21, minSdk 28.

## Installing on the phone

`scripts\install.ps1` installs the manual APK over adb and, when the phone
refuses it, prints the `INSTALL_FAILED_*` code and what it means. That matters
because a file-manager install on MIUI reports failure with no reason at all,
and the reason is the only thing separating "the APK is broken" from "the phone
refused it".

The APK built on 2026-08-18 was checked and is sound: v1, v2 and v3 signatures
all verify against the standard debug key, `zipalign -c -p 4` passes,
`resources.arsc` is stored uncompressed, three dex files are present, and
`aapt dump badging` parses the manifest with no network permission. So a refusal
is device-side. In likelihood order on this phone:

1. *Install via USB* off, or USB debugging not authorised. MIUI hides the first
   behind Developer options and may demand a Mi account and a SIM.
2. An older copy installed under a different user or signed by a different key —
   `adb uninstall --user 0 com.draftbench.debug`.
3. Play Protect or MIUI's scan blocking an unknown 21 MB package.

`native-code` is **arm64-v8a only** — deliberate, per spec VII.5.2 trap #4. The
Redmi Note 10 Pro is arm64 so this is fine, but any 32-bit or x86 target
(including most emulator images) is refused with
`INSTALL_FAILED_NO_MATCHING_ABIS`. `install.ps1` reads `ro.product.cpu.abi` and
says so before it tries.

## Target device

Redmi Note 10 Pro — Snapdragon 732G, Super AMOLED, **108 MP camera**, MIUI.
Consequences already handled: image decoding budgets by pixel count against the
actual heap (a 108 MP photo is 434 MB decoded), `largeHeap` is on, and the OLED
theme is a real power saving on that panel. MIUI kills background work
aggressively and needs *Developer options → Install via USB* for `adb install`.

## Architecture

- `tools/ToolRegistry.kt` — all 57 tools as data, with a self-check that they
  are numbered 1..57. Single source of truth for the home grid and search.
- `ui/DraftbenchApp.kt` — navigation. A tool becomes reachable by adding one
  `tool.id == "…" ->` branch here.
- `tools/texttopdf/` — the shared `Block` document model and the paginating
  renderer. DOCX, ODT, XLSX, PPTX, EML, CSV, Markdown, HTML and plain text all
  parse into `Block` and render through one engine. Add formats here, not by
  writing another renderer.
- `tools/office/` — the OOXML parsers and `DocxWriter`.
- `tools/image/ImageEngine.kt` + `ImageBatch.kt` — shared image pipeline used by
  nine tools via `ImageToolScreen`'s mode enum.
- `tools/pdf/PdfToolkit.kt` — PDFBox operations for Category B.
- `data/` — `Journal` (recent files), `Vault` (AES-256-GCM), `Settings`,
  `PresetStore`, `Handoff` (tool chaining).

## Dependencies

Compose BOM 2024.10.01, ZXing core, PDFBox-Android 2.0.27.0, BouncyCastle
`jdk15to18` (the Android-compatible variant), androidx documentfile. Nothing
else. Adding a dependency over 1 MB needs a reason and a check for a platform
equivalent first — the platform provides PDF rendering, ICU, fonts and crypto.

## Known gaps

- **Touch UIs still unexercised by a human**: the four-corner editor, the
  signature pad and the annotation canvas. Four defects found by reading were
  fixed on 2026-08-11 (below), but drag *feel* is still a guess until someone
  uses it.
- **Journal coverage is now complete for saving tools.** `Journal.recordSaved`
  reads the name and size back from the SAF provider, and the eight PDF screens
  that write a file call it. Anything new that saves through SAF should too, or
  it will be missing from Recent Files and Statistics with no other symptom.
- **Tests cover four engines only.** `TextSource`, `RenameEngine`,
  `TextCheckEngine` and `PdfDiff.diff` have 91 JUnit tests in `app/src/test`.
  Everything else is uncovered. `PdfDiff` was split so the diff is a pure
  function over line lists — do the same for any engine worth testing rather
  than reaching for Robolectric.
- **No foreground service** — long batches can be killed in the background. The
  Background Processing screen says so.
- Word → PDF does not reproduce Word's line breaking, hyphenation or footnotes.
  Headers, footers, page geometry, fonts, sizes, alignment and spacing do come
  through. Tier 1 (LibreOfficeKit) is specified but not built.

## Fixed on 2026-08-11 (all found by reading, none by running)

Recorded because each was invisible until something forced a close look, and the
same classes of bug are likely still elsewhere in code that has never executed.

1. `RenameEngine.ILLEGAL` contained a **raw NUL byte** and a hyphen, so every
   `quarterly-report.pdf` was silently renamed to `quarterly_report.pdf` — and it
   contradicted `resolveCollisions`, which appends `-2` itself.
2. `TextSource.decode` could never reach its UTF-16-without-BOM branch: NUL is a
   valid UTF-8 byte, so the strict UTF-8 decode always "succeeded" first and
   returned text with a NUL between every letter.
3. `CornerEditor` keyed `pointerInput` on `quad`, which changes on every drag
   frame — so the first movement of a drag tore down the detector reporting it.
   Its grab radius was 22% of the preview width (~240 px), so any touch anywhere
   seized a corner; both are now fixed and handle sizes are in dp, not raw px.
4. `SignaturePad` never reported its size, so `PdfSignScreen` passed a hardcoded
   600×180 to `strokesToBitmap`, which clamps the ink box to it. Against a real
   pad of roughly 1000×495 px that cropped every signature to its top-left
   corner.
5. `textTertiary` failed WCAG AA in every theme — 3.3:1 on the OLED surface and
   2.8:1 on white — and it is the colour every tool card's blurb uses, so it was
   simultaneously the most-read and least-legible text in the app. Light-mode
   `success`, `alert` and `info` failed as status text too. All measured and
   corrected in `ui/theme/Color.kt`, with the ratios recorded beside each value.
   Worth keeping that discipline: the app's own feature 27 reports WCAG contrast,
   so shipping text that fails it is an embarrassment waiting to be found.

## OCR added as feature 58 (2026-08-12)

The zero-ML rule was lifted by the owner. `com.google.mlkit:text-recognition`
(the **bundled** variant, so no Play Services and no download) is now a declared
dependency; `tools/ocr/` holds the engine and screen; the registry is 58 tools
and its self-check moved deliberately via `EXPECTED_TOOL_COUNT`.

**ML Kit tries to bring INTERNET with it.** Its closure includes Google's
datatransport telemetry libraries, which declare `INTERNET` and
`ACCESS_NETWORK_STATE`. A real Gradle build merges those and
`verifyNoNetworkPermission` fails — correctly. `app/src/main/AndroidManifest.xml`
now strips both with `tools:node="remove"`, so the offline guarantee survives and
only the telemetry loses. **Do not remove those two lines without changing the
Guarantees screen in the same commit.**

Things that will bite whoever touches this next:

- **`aapt2 link -A` is unusable on Windows.** It writes asset zip entries with
  native separators — `assets/models\latin\model.fb` — and `AssetManager` looks
  up with forward slashes, so the model ships in the APK and is still not found
  at runtime. `build-apk.ps1` packages assets itself with explicit forward
  slashes. AGP never hits this because it does not route assets through aapt2.
- **ML Kit's closure carries older androidx and Kotlin copies**, which duplicate
  classes and make d8 refuse. `build-apk.ps1` dedupes by artifact name, keeping
  the pinned cache version. Gradle does this by version resolution instead.
- `scripts/fetch-mlkit.ps1` downloads the closure for the manual build only. A
  real Gradle build resolves it from the coordinate in `build.gradle.kts`.

## Tool chaining now actually works (2026-08-12)

`Handoff.offer` and `Handoff.consume` had **no callers anywhere**. Features 45
(Presets) and 46 (Tool Chaining) were marked READY but were inert — the screens
rendered, nothing ever filled the slot. Chaining is now wired end to end:

- Nine PDF save paths call `Handoff.offer` after a successful write.
- `ui/common/HandoffUi.kt` holds both ends: `HandoffOffer` (the receiving banner)
  and `SendToNextTool`. Eight PDF screens show the banner above their dropzone.
- The payload carries a mime type, and `Handoff.mimeMatches` decides whether a
  tool is offered the file at all — split out as a pure function so it is tested
  without an Android `Uri`. Chain screen receivers now follow the payload type.
- Accepting is an explicit tap, never automatic. Silently adopting a file the
  user chose three screens ago is how you edit the wrong document.

**Presets (45) is still inert.** `PresetStore` has no callers outside its own
screen. Making it real means each tool exposing its settings as a
`Map<String, String>`, which is a change across all 57.

### A Kotlin trap worth knowing

Kotlin **nests block comments**. Writing a wildcard mime literally in a KDoc puts
a slash-star inside the comment, which opens a nested one; the closing tag then
ends only that, and the rest of the file is silently swallowed. It cost a
confusing round of "why has `Handoff.peek` disappeared". Both sites now carry a
warning comment.

## Still open from the 2026-08-11 feature pass

Asked for and not yet done, in the order they were requested:

- **Word → PDF depth.** Spec V names what Tier 2 does not do: footnotes, Word's
  line breaking, hyphenation. The engine work is well specified; what is missing
  is the V.6 corpus to check it against, so this wants a device and reference
  renders before it is worth starting.
- **Presets, chaining and batch depth.** `PresetStore`, `Handoff` and the
  workflow screens exist but only a few tools participate. The generalisation is
  making every tool declare its settings as a serialisable object.

## Working style that has been used

Comments explain *why*, not what. UI copy is plain and admits limitations.
Prefer platform APIs over dependencies. When something cannot be done properly,
it is cut and named rather than shipped half-working.
