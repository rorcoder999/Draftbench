package com.draftbench.tools

/**
 * Spec VI — the 57 tools, as data.
 *
 * The registry is the single source of truth for the home grid, search, and the
 * "Send to…" chaining menu. A tool becomes real by flipping [status] to READY and
 * adding a route; nothing else in the UI needs to change.
 */
enum class ToolStatus { READY, PLANNED }

enum class ToolCategory(val letter: String, val title: String) {
    A("A", "PDF Generation & Conversion"),
    B("B", "PDF Manipulation"),
    C("C", "Image Processing"),
    D("D", "Text & Documents"),
    E("E", "Specialized Tools"),
    F("F", "Organization & Workflow"),
    G("G", "Performance & Battery"),
    H("H", "Accessibility & Customization"),
}

data class Tool(
    val number: Int,
    val id: String,
    val title: String,
    val blurb: String,
    val category: ToolCategory,
    val status: ToolStatus = ToolStatus.PLANNED,
) {
    val route: String get() = "tool/$id"
}

private fun t(
    n: Int,
    id: String,
    title: String,
    blurb: String,
    cat: ToolCategory,
    status: ToolStatus = ToolStatus.PLANNED,
) = Tool(n, id, title, blurb, cat, status)

object ToolRegistry {

    val tools: List<Tool> = listOf(
        // ---- A: PDF Generation & Conversion ---------------------------------
        t(1, "images-to-pdf", "Images → PDF", "Combine photos and scans into one PDF", ToolCategory.A, ToolStatus.READY),
        t(2, "word-to-pdf", "Word → PDF", "DOCX, ODT, RTF with a fidelity report", ToolCategory.A, ToolStatus.READY),
        t(3, "sheet-to-pdf", "Excel/CSV → PDF", "XLSX and CSV, one table per sheet", ToolCategory.A, ToolStatus.READY),
        t(4, "slides-to-pdf", "PowerPoint → PDF", "One page per slide, with speaker notes", ToolCategory.A, ToolStatus.READY),
        t(5, "email-to-pdf", "Email → PDF", "EML headers, body, attachment names", ToolCategory.A, ToolStatus.READY),
        t(6, "scan", "Scan & Smart Crop", "Photograph a page, flatten and clean it", ToolCategory.A, ToolStatus.READY),
        t(7, "merge", "Batch PDF Merge", "Join PDFs in any order, text preserved", ToolCategory.A, ToolStatus.READY),
        t(8, "paste-to-pdf", "Paste as PDF", "Clipboard text or Markdown, instantly", ToolCategory.A, ToolStatus.READY),

        // ---- B: PDF Manipulation --------------------------------------------
        t(9, "organize", "Organize Pages", "Reorder, rotate, delete, extract", ToolCategory.B, ToolStatus.READY),
        t(10, "pdf-to-word", "PDF → Word", "Editable DOCX with detected headings", ToolCategory.B, ToolStatus.READY),
        t(11, "pdf-to-images", "PDF → Images", "96–600 dpi, JPG/PNG/WebP, page ranges", ToolCategory.B, ToolStatus.READY),
        t(12, "compress-pdf", "Compress PDF", "Live estimate before you commit", ToolCategory.B, ToolStatus.READY),
        t(13, "watermark", "Watermark & Stamp", "Text stamps and page numbers", ToolCategory.B, ToolStatus.READY),
        t(14, "sign", "Digital Signature", "PAdES signing and verification, on device", ToolCategory.B, ToolStatus.READY),
        t(15, "pdf-search", "PDF Search", "Full text and regex, with page context", ToolCategory.B, ToolStatus.READY),
        t(16, "pdf-forms", "PDF Forms", "Detect and fill AcroForm fields, flatten", ToolCategory.B, ToolStatus.READY),
        t(17, "pdf-diff", "PDF Comparison", "Line-by-line text diff between two files", ToolCategory.B, ToolStatus.READY),
        t(18, "pdf-metadata", "PDF Info & Metadata", "View, edit, and strip identifying fields", ToolCategory.B, ToolStatus.READY),
        t(19, "pdf-encrypt", "PDF Encryption", "AES-256, permissions, password removal", ToolCategory.B, ToolStatus.READY),

        // ---- C: Image Processing --------------------------------------------
        t(20, "resize", "Resize & Scale", "Longest edge, percentage, or exact fit", ToolCategory.C, ToolStatus.READY),
        t(21, "rotate", "Rotate & Flip", "Quarter turns, mirroring, EXIF handling", ToolCategory.C, ToolStatus.READY),
        t(22, "crop", "Crop & Aspect", "Ratios, thirds guide, exact ID photo sizes", ToolCategory.C, ToolStatus.READY),
        t(23, "adjust", "Brightness & Colour", "Contrast, saturation, warmth — batchable", ToolCategory.C, ToolStatus.READY),
        t(24, "scan-mode", "Scan Mode", "Auto-levels, greyscale, Otsu black & white", ToolCategory.C, ToolStatus.READY),
        t(25, "convert", "Format Conversion", "JPG, PNG, WebP — batch, metadata stripped", ToolCategory.C, ToolStatus.READY),
        t(26, "compress-image", "Compress Image", "Quality slider or target file size", ToolCategory.C, ToolStatus.READY),
        t(27, "palette", "Colour Picker & Palette", "Dominant colours, harmonies, WCAG contrast", ToolCategory.C, ToolStatus.READY),
        t(28, "enlarge", "Image Enlargement", "2× and 4× resampling. No invented detail", ToolCategory.C, ToolStatus.READY),
        t(29, "remove-bg", "Background Removal", "Colour keying for plain backgrounds", ToolCategory.C, ToolStatus.READY),
        t(30, "denoise", "Denoise & Restore", "Median, smoothing, edge-aware cleanup", ToolCategory.C, ToolStatus.READY),
        t(31, "annotate-image", "Annotate & Draw", "Freehand marks and real redaction", ToolCategory.C, ToolStatus.READY),
        t(32, "batch-image", "Batch Image Ops", "Several changes in one pass, with renaming", ToolCategory.C, ToolStatus.READY),
        t(33, "perspective", "Perspective & Straighten", "Drag four corners onto a rectangle", ToolCategory.C, ToolStatus.READY),
        t(34, "curves", "Histogram & Levels", "Live histogram, black/white point, gamma", ToolCategory.C, ToolStatus.READY),

        // ---- D: Text & Documents --------------------------------------------
        t(35, "text-to-pdf", "Text → PDF", "TXT, Markdown, HTML, RTF", ToolCategory.D, ToolStatus.READY),
        t(36, "grammar", "Writing Checks", "Repeated words, punctuation, common typos", ToolCategory.D, ToolStatus.READY),

        // ---- E: Specialized --------------------------------------------------
        t(37, "qr", "QR Codes", "Wi-Fi, contacts, links — generate and read", ToolCategory.E, ToolStatus.READY),
        t(38, "barcode", "Barcodes", "Code128, EAN, UPC, Data Matrix, PDF417", ToolCategory.E, ToolStatus.READY),
        t(39, "icon-gen", "Icon & Asset Generator", "Favicon, Android and iOS sets in one pass", ToolCategory.E, ToolStatus.READY),
        t(40, "rename", "Batch Rename", "Tokens, regex, natural sort, live preview", ToolCategory.E, ToolStatus.READY),
        t(41, "lut", "Colour Grading", "Eight looks, blended by intensity", ToolCategory.E, ToolStatus.READY),
        t(42, "collage", "Collage & Grid", "Eight layouts, spacing, rounding, reorder", ToolCategory.E, ToolStatus.READY),

        // ---- F: Organization & Workflow --------------------------------------
        t(43, "files", "File Manager", "One folder you grant, sorted and searchable", ToolCategory.F, ToolStatus.READY),
        t(44, "recent", "Recent Files", "What you made, kept only on this device", ToolCategory.F, ToolStatus.READY),
        t(45, "presets", "Templates & Presets", "Save a tool's settings and reapply them", ToolCategory.F, ToolStatus.READY),
        t(46, "chains", "Tool Chaining", "Hand a result straight to the next tool", ToolCategory.F, ToolStatus.READY),
        t(47, "vault", "Encrypted Vault", "AES-256-GCM, local only, no recovery", ToolCategory.F, ToolStatus.READY),
        t(48, "export", "Export & Share", "Bundle into a ZIP or hand to the share sheet", ToolCategory.F, ToolStatus.READY),

        // ---- G: Performance ---------------------------------------------------
        t(49, "battery", "Battery Saver", "Lower preview cost, less motion", ToolCategory.G, ToolStatus.READY),
        t(50, "stats", "Processing Statistics", "Local only, resettable", ToolCategory.G, ToolStatus.READY),
        t(51, "memory", "Memory", "Live heap usage against the app's real limit", ToolCategory.G, ToolStatus.READY),
        t(52, "background", "Background Processing", "What survives leaving the screen, honestly", ToolCategory.G, ToolStatus.READY),
        t(53, "cache", "Cache Management", "Measured from disk, cleared in one tap", ToolCategory.G, ToolStatus.READY),

        // ---- H: Accessibility -------------------------------------------------
        t(54, "themes", "Themes & Text Size", "Four variants, 100–200% text", ToolCategory.H, ToolStatus.READY),
        t(55, "gestures", "Gesture Controls", "Swipe to go back, fully disableable", ToolCategory.H, ToolStatus.READY),
        t(56, "shortcuts", "Keyboard Shortcuts", "External keyboard reference", ToolCategory.H, ToolStatus.READY),
        t(57, "talkback", "Screen Reader Support", "Live status, what works and what does not", ToolCategory.H, ToolStatus.READY),

        // ---- Added after v5.3 --------------------------------------------------
        t(58, "ocr", "Extract Text (OCR)", "Reads printed Latin text. A guess, not a transform", ToolCategory.D, ToolStatus.READY),
    )

    /**
     * The spec described 57 tools; OCR was added as 58 when the zero-ML rule was
     * lifted. The count is asserted rather than derived so that a copy-paste slip
     * fails here instead of in a store listing — moving it is meant to be a
     * deliberate edit, not something a merge can do quietly.
     */
    private const val EXPECTED_TOOL_COUNT = 58

    init {
        require(tools.size == EXPECTED_TOOL_COUNT) {
            "Registry has ${tools.size} tools, expected $EXPECTED_TOOL_COUNT"
        }
        require(tools.map { it.number } == (1..EXPECTED_TOOL_COUNT).toList()) {
            "Tool numbers are not 1..$EXPECTED_TOOL_COUNT in order"
        }
        require(tools.map { it.id }.toSet().size == EXPECTED_TOOL_COUNT) { "Duplicate tool id" }
    }

    fun byId(id: String): Tool? = tools.firstOrNull { it.id == id }

    /**
     * Words people actually type, for tools whose title and blurb do not contain
     * them. Someone looking to make a PDF smaller searches "shrink"; someone
     * blacking out a name searches "redact"; neither word appeared anywhere in the
     * registry, so both searches returned nothing.
     *
     * Kept apart from the tool definitions on purpose: synonyms are a search
     * concern and get edited far more often than the catalogue itself.
     */
    private val SYNONYMS: Map<String, String> = mapOf(
        "images-to-pdf" to "photo jpg png combine multiple album",
        "word-to-pdf" to "docx doc odt rtf document office convert",
        "sheet-to-pdf" to "xlsx spreadsheet table excel workbook convert",
        "slides-to-pdf" to "pptx powerpoint presentation deck convert",
        "email-to-pdf" to "eml message mail archive save",
        "scan" to "camera photograph document deskew flatten scanner",
        "merge" to "combine join append concatenate together",
        "paste-to-pdf" to "clipboard copy quick note markdown",
        "organize" to "reorder rotate delete extract split page arrange remove",
        "pdf-to-word" to "docx editable export convert",
        "pdf-to-images" to "export render jpg png rasterize screenshot",
        "compress-pdf" to "shrink reduce smaller size optimise optimize email limit",
        "watermark" to "stamp overlay draft confidential page numbers header footer",
        "sign" to "signature pades certificate sign esign initial",
        "pdf-search" to "find text grep lookup regex within",
        "pdf-forms" to "acroform fill fields flatten application",
        "pdf-diff" to "compare difference changes versions against",
        "pdf-metadata" to "properties author title strip sanitize sanitise clean privacy",
        "pdf-encrypt" to "password protect lock secure decrypt unlock permissions",
        "resize" to "scale smaller bigger dimensions pixels shrink enlarge",
        "rotate" to "turn flip mirror orientation sideways upside",
        "crop" to "trim cut aspect square passport id photo",
        "adjust" to "brightness contrast saturation exposure colour color warmth",
        "scan-mode" to "threshold otsu monochrome greyscale grayscale document clean",
        "convert" to "format jpg jpeg png webp change type",
        "compress-image" to "shrink reduce quality smaller size optimise optimize",
        "palette" to "colour color picker eyedropper hex swatch contrast wcag harmony",
        "enlarge" to "upscale bigger resample zoom magnify",
        "remove-bg" to "background transparent cutout chroma key isolate",
        "denoise" to "noise grain clean smooth restore repair",
        "annotate-image" to "draw redact blackout markup highlight hide censor pen",
        "batch-image" to "bulk multiple many mass process all",
        "perspective" to "skew keystone straighten deskew corners rectify",
        "curves" to "histogram levels gamma exposure black white point",
        "text-to-pdf" to "txt markdown html rtf plain notes convert",
        "grammar" to "spelling spellcheck typo proofread writing check punctuation",
        "qr" to "code scan wifi contact vcard link generate reader",
        "barcode" to "code128 ean upc datamatrix pdf417 label sku scan",
        "icon-gen" to "favicon launcher app asset appicon sizes generate",
        "rename" to "batch bulk filename pattern numbering sequence tokens",
        "lut" to "grading filter look preset cinematic tone film",
        "collage" to "grid montage layout multiple arrange sheet contact",
        "files" to "browser folder directory explorer storage saf",
        "recent" to "history recently made log journal previous",
        "presets" to "template saved settings defaults reuse favourite favorite",
        "chains" to "workflow pipeline sequence handoff send to next",
        "vault" to "encrypted secure private password locker hide safe",
        "export" to "share zip bundle send out save archive",
        "battery" to "power saving performance economy low",
        "stats" to "statistics usage numbers totals analytics history",
        "memory" to "ram heap usage limit oom",
        "background" to "service batch long running survive killed",
        "cache" to "storage clear space temporary cleanup free",
        "themes" to "dark light oled appearance colour color text size font",
        "gestures" to "swipe back navigation touch",
        "shortcuts" to "keyboard keys hotkeys external",
        "talkback" to "screen reader accessibility a11y voice blind",
        "ocr" to "text recognition scan read extract copy transcribe recognise recognize letters words photo",
    )

    // A second init, because this one has to run after SYNONYMS is initialised and
    // Kotlin runs initialisers in declaration order. A synonym key that matches no
    // tool is dead weight nobody would ever notice from the UI.
    init {
        val unknown = SYNONYMS.keys - tools.map { it.id }.toSet()
        require(unknown.isEmpty()) { "Synonyms for unknown tool ids: $unknown" }
    }

    fun search(query: String): List<Tool> {
        val q = query.trim()
        if (q.isEmpty()) return tools
        return tools.filter {
            it.title.contains(q, true) ||
                it.blurb.contains(q, true) ||
                it.category.title.contains(q, true) ||
                it.number.toString() == q ||
                SYNONYMS[it.id]?.contains(q, true) == true
        }
    }

    val readyCount: Int get() = tools.count { it.status == ToolStatus.READY }
}
