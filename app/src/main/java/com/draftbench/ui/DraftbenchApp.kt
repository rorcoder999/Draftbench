package com.draftbench.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.draftbench.tools.annotate.AnnotateScreen
import com.draftbench.tools.background.BackgroundRemovalScreen
import com.draftbench.tools.cache.CacheScreen
import com.draftbench.tools.codes.CodeMode
import com.draftbench.tools.codes.CodeScreen
import com.draftbench.tools.collage.CollageScreen
import com.draftbench.tools.crop.CropScreen
import com.draftbench.tools.files.ExportScreen
import com.draftbench.tools.files.FileManagerScreen
import com.draftbench.tools.history.RecentScreen
import com.draftbench.tools.icons.IconGeneratorScreen
import com.draftbench.tools.image.BatchOpsScreen
import com.draftbench.tools.image.ImageToolMode
import com.draftbench.tools.image.ImageToolScreen
import com.draftbench.tools.imagestopdf.ImagesToPdfScreen
import com.draftbench.tools.levels.LevelsScreen
import com.draftbench.tools.ocr.OcrScreen
import com.draftbench.tools.palette.PaletteScreen
import com.draftbench.tools.pdf.PdfCompressScreen
import com.draftbench.tools.pdf.PdfDiffScreen
import com.draftbench.tools.pdf.PdfFormsScreen
import com.draftbench.tools.pdf.PdfMergeScreen
import com.draftbench.tools.pdf.PdfMetadataScreen
import com.draftbench.tools.pdf.PdfOrganizeScreen
import com.draftbench.tools.pdf.PdfSearchScreen
import com.draftbench.tools.pdf.PdfSecurityScreen
import com.draftbench.tools.pdf.PdfToWordScreen
import com.draftbench.tools.pdf.PdfWatermarkScreen
import com.draftbench.tools.pdftoimages.PdfToImagesScreen
import com.draftbench.tools.perspective.PerspectiveScreen
import com.draftbench.tools.perspective.ScanScreen
import com.draftbench.tools.rename.BatchRenameScreen
import com.draftbench.tools.sign.PdfSignScreen
import com.draftbench.tools.system.BackgroundScreen
import com.draftbench.tools.system.BatterySaverScreen
import com.draftbench.tools.system.GesturesScreen
import com.draftbench.tools.system.MemoryScreen
import com.draftbench.tools.system.ScreenReaderScreen
import com.draftbench.tools.system.ShortcutsScreen
import com.draftbench.tools.text.TextCheckScreen
import com.draftbench.tools.texttopdf.DocMode
import com.draftbench.tools.texttopdf.TextToPdfScreen
import com.draftbench.tools.ToolRegistry
import com.draftbench.tools.ToolStatus
import com.draftbench.tools.vault.VaultScreen
import com.draftbench.tools.workflow.ChainScreen
import com.draftbench.tools.workflow.PresetsScreen
import com.draftbench.ui.guarantees.GuaranteesScreen
import com.draftbench.ui.home.HomeScreen
import com.draftbench.ui.settings.ThemeScreen
import com.draftbench.ui.theme.db
import com.draftbench.ui.theme.DbTheme
import com.draftbench.ui.theme.DraftbenchTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftbenchApp() {
    var theme by remember { mutableStateOf(DbTheme.OLED) }
    var textScale by remember { mutableFloatStateOf(1f) }

    DraftbenchTheme(theme = theme, textScale = textScale) {
        val c = db
        val nav = rememberNavController()
        val entry by nav.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        val atHome = route == null || route == "home"

        val title = when {
            route == "guarantees" -> "Guarantees"
            route?.startsWith("tool/") == true ->
                ToolRegistry.byId(entry?.arguments?.getString("id").orEmpty())?.title ?: "Tool"
            else -> null
        }

        Scaffold(
            containerColor = c.background,
            topBar = {
                // Spec III: inside a tool there is a top bar and nothing else —
                // no bottom nav competing for the thumb.
                if (!atHome) {
                    TopAppBar(
                        title = {
                            Text(
                                title.orEmpty(),
                                color = c.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { nav.popBackStack() }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = c.textPrimary,
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = c.background,
                            titleContentColor = c.textPrimary,
                        ),
                    )
                }
            },
        ) { padding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(c.background)
                    .padding(padding),
            ) {
                NavHost(navController = nav, startDestination = "home") {
                    composable("home") {
                        HomeScreen(
                            onOpenTool = { nav.navigate(it.route) },
                            onOpenGuarantees = { nav.navigate("guarantees") },
                        )
                    }
                    composable("guarantees") { GuaranteesScreen() }
                    composable(
                        route = "tool/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val id = backStackEntry.arguments?.getString("id").orEmpty()
                        val tool = ToolRegistry.byId(id)
                        when {
                            tool == null -> com.draftbench.ui.tool.UnknownToolScreen(id)
                            tool.id == "images-to-pdf" -> ImagesToPdfScreen()
                            tool.id == "text-to-pdf" -> TextToPdfScreen(pasteFirst = false)
                            tool.id == "paste-to-pdf" -> TextToPdfScreen(pasteFirst = true)
                            tool.id == "word-to-pdf" -> TextToPdfScreen(mode = DocMode.WORD)
                            tool.id == "sheet-to-pdf" -> TextToPdfScreen(mode = DocMode.SHEET)
                            tool.id == "slides-to-pdf" -> TextToPdfScreen(mode = DocMode.SLIDES)
                            tool.id == "email-to-pdf" -> TextToPdfScreen(mode = DocMode.EMAIL)
                            tool.id == "pdf-to-images" -> PdfToImagesScreen()
                            tool.id == "merge" -> PdfMergeScreen()
                            tool.id == "pdf-metadata" -> PdfMetadataScreen()
                            tool.id == "pdf-encrypt" -> PdfSecurityScreen()
                            tool.id == "organize" -> PdfOrganizeScreen()
                            tool.id == "watermark" -> PdfWatermarkScreen()
                            tool.id == "pdf-search" -> PdfSearchScreen()
                            tool.id == "compress-pdf" -> PdfCompressScreen()
                            tool.id == "pdf-to-word" -> PdfToWordScreen()
                            tool.id == "pdf-forms" -> PdfFormsScreen()
                            tool.id == "pdf-diff" -> PdfDiffScreen()
                            tool.id == "sign" -> PdfSignScreen()
                            tool.id == "vault" -> VaultScreen()
                            tool.id == "recent" -> RecentScreen(showStatistics = false)
                            tool.id == "stats" -> RecentScreen(showStatistics = true)
                            tool.id == "files" -> FileManagerScreen()
                            tool.id == "export" -> ExportScreen()
                            tool.id == "memory" -> MemoryScreen()
                            tool.id == "grammar" -> TextCheckScreen()
                            tool.id == "ocr" -> OcrScreen()
                            tool.id == "presets" -> PresetsScreen()
                            tool.id == "chains" -> ChainScreen(
                                onOpenTool = { id -> nav.navigate("tool/$id") },
                            )
                            tool.id == "battery" -> BatterySaverScreen()
                            tool.id == "background" -> BackgroundScreen()
                            tool.id == "gestures" -> GesturesScreen()
                            tool.id == "shortcuts" -> ShortcutsScreen()
                            tool.id == "talkback" -> ScreenReaderScreen()
                            tool.id == "scan" -> ScanScreen()
                            tool.id == "perspective" -> PerspectiveScreen()
                            tool.id == "annotate-image" -> AnnotateScreen()
                            tool.id == "batch-image" -> BatchOpsScreen()
                            tool.id == "resize" -> ImageToolScreen(ImageToolMode.RESIZE)
                            tool.id == "rotate" -> ImageToolScreen(ImageToolMode.ROTATE)
                            tool.id == "convert" -> ImageToolScreen(ImageToolMode.CONVERT)
                            tool.id == "compress-image" -> ImageToolScreen(ImageToolMode.COMPRESS)
                            tool.id == "adjust" -> ImageToolScreen(ImageToolMode.ADJUST)
                            tool.id == "scan-mode" -> ImageToolScreen(ImageToolMode.SCAN)
                            tool.id == "enlarge" -> ImageToolScreen(ImageToolMode.ENLARGE)
                            tool.id == "denoise" -> ImageToolScreen(ImageToolMode.DENOISE)
                            tool.id == "lut" -> ImageToolScreen(ImageToolMode.GRADE)
                            tool.id == "remove-bg" -> BackgroundRemovalScreen()
                            tool.id == "rename" -> BatchRenameScreen()
                            tool.id == "qr" -> CodeScreen(CodeMode.QR)
                            tool.id == "barcode" -> CodeScreen(CodeMode.BARCODE)
                            tool.id == "collage" -> CollageScreen()
                            tool.id == "crop" -> CropScreen()
                            tool.id == "curves" -> LevelsScreen()
                            tool.id == "cache" -> CacheScreen()
                            tool.id == "palette" -> PaletteScreen()
                            tool.id == "icon-gen" -> IconGeneratorScreen()
                            tool.id == "themes" -> ThemeScreen(
                                current = theme,
                                textScale = textScale,
                                onThemeChange = { theme = it },
                                onTextScaleChange = { textScale = it },
                            )
                            tool.status == ToolStatus.PLANNED ->
                                com.draftbench.ui.tool.PlannedToolScreen(tool)
                            else -> com.draftbench.ui.tool.PlannedToolScreen(tool)
                        }
                    }
                }
            }
        }
    }
}
