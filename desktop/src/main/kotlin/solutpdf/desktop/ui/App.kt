package solutpdf.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import solutpdf.core.ImageOps
import solutpdf.core.PageAudit
import solutpdf.core.PageKind
import solutpdf.core.RgbImage
import solutpdf.core.TextFormat
import solutpdf.core.ocr.OcrLanguage
import solutpdf.core.ocr.OcrModels
import solutpdf.core.ocr.SolutModels
import solutpdf.desktop.ConvertOptions
import solutpdf.desktop.ConvertReport
import solutpdf.desktop.Converter
import solutpdf.desktop.ModelLocator
import solutpdf.desktop.OutputKind
import solutpdf.desktop.PdfBoxOps
import java.awt.Desktop
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess
import javax.swing.SwingUtilities
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val Ink = Color(0xFF1B2430)
private val Muted = Color(0xFF5B6B7C)
private val Accent = Color(0xFF0F6E5C)
private val Paper = Color(0xFFF6F4EF)
private val Panel = Color(0xFFFFFFFF)
private val ErrorRed = Color(0xFFB3261E)

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    surface = Panel,
    background = Paper,
    onSurface = Ink,
)

private class UiState {
    var file by mutableStateOf<File?>(null)
    var pageCount by mutableStateOf(0)
    var pageIndex by mutableStateOf(0)
    var pageKinds by mutableStateOf<List<PageKind>>(emptyList())
    var preview by mutableStateOf<ImageBitmap?>(null)
    var previewDims by mutableStateOf(IntSize.Zero)
    var previewLoading by mutableStateOf(false)

    var language by mutableStateOf(OcrLanguage.LATIN)
    var selectionMode by mutableStateOf(false)
    var selStart by mutableStateOf<Offset?>(null)
    var selEnd by mutableStateOf<Offset?>(null)

    var busy by mutableStateOf(false)
    var progress by mutableStateOf(0f)
    var status by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var report by mutableStateOf<ConvertReport?>(null)
    var txtPreview by mutableStateOf<String?>(null)
    var areaText by mutableStateOf<String?>(null)
    var lastOutput by mutableStateOf<File?>(null)
    var models by mutableStateOf<OcrModels?>(null)
    var modelsError by mutableStateOf<String?>(null)
    val cancelFlag = AtomicBoolean(false)

    // In-app file dialog (robust on every desktop; AWT FileDialog is blank on some Linux setups)
    var dialogKind by mutableStateOf<DialogKind?>(null)
    var dialogDir by mutableStateOf<File?>(null)
    var dialogEntries by mutableStateOf<List<File>>(emptyList())
    var dialogName by mutableStateOf("")
    var dialogPath by mutableStateOf("")
    var dialogError by mutableStateOf<String?>(null)
}

private enum class DialogKind { OPEN, SAVE_TXT, SAVE_PDF }

@Composable
fun App(onExit: () -> Unit = { exitProcess(0) }) {
    val state = remember { UiState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { SolutModels.fromDir(ModelLocator.resolve()) }
                .onSuccess { m -> SwingUtilities.invokeLater { state.models = m; state.language = OcrLanguage.entries.first { m.supports(it) } } }
                .onFailure { e -> SwingUtilities.invokeLater { state.modelsError = e.message ?: "models missing" } }
        }
    }

    val windowState = rememberWindowState(width = 1220.dp, height = 800.dp)
    Window(onCloseRequest = onExit, title = "SolutPDF — local PDF OCR", state = windowState) {
        MaterialTheme(colorScheme = LightColors) {
            Surface(Modifier.fillMaxSize(), color = Paper) {
                Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    // ---------- Left / preview ----------
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("SolutPDF", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink)
                            Text("local · offline PDF → text", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.weight(1f))
                            Button(onClick = { state.showDialog(DialogKind.OPEN) }, enabled = !state.busy) { Text("Open PDF…") }
                        }

                        val f = state.file
                        if (f == null) {
                            EmptyState(state.modelsError)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(f.name, fontWeight = FontWeight.SemiBold, color = Ink)
                                Text("· ${state.pageCount} page(s)", color = Muted)
                                Spacer(Modifier.weight(1f))
                                OutlinedButton(onClick = { state.goTo(state.pageIndex - 1, scope) }, enabled = state.pageIndex > 0 && !state.busy) { Text("◀") }
                                Text("Page ${state.pageIndex + 1} / ${state.pageCount}", color = Ink)
                                OutlinedButton(onClick = { state.goTo(state.pageIndex + 1, scope) }, enabled = state.pageIndex < state.pageCount - 1 && !state.busy) { Text("▶") }
                            }
                            val kind = state.pageKinds.getOrNull(state.pageIndex)
                            val kindText = when (kind) {
                                PageKind.DIGITAL -> "This page already has a text layer — it will be kept as-is."
                                PageKind.SCANNED -> "Scanned / image-only page — OCR will run on it."
                                PageKind.BROKEN -> "Embedded text looks broken — OCR will replace it."
                                null -> ""
                            }
                            Text(kindText, color = Muted, fontSize = 12.sp)

                            Box(
                                Modifier.weight(1f).fillMaxWidth().background(Color(0xFFE9E5DC), RoundedCornerShape(10.dp))
                                    .border(1.dp, if (state.selectionMode) Accent else Color(0xFFD8D2C6), RoundedCornerShape(10.dp)),
                            ) {
                                val bmp = state.preview
                                if (bmp == null || state.previewLoading) {
                                    Text(if (state.previewLoading) "Rendering page…" else "No preview", Modifier.align(Alignment.Center), color = Muted)
                                } else {
                                    PagePreview(state)
                                }
                                if (state.selectionMode) {
                                    Text(
                                        "Drag a rectangle on the page, then press “OCR selected area”.",
                                        Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color(0xE6FFFFFF), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                                        color = Ink, fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }

                    // ---------- Right / actions ----------
                    Column(
                        Modifier.width(370.dp).fillMaxHeight().background(Panel, RoundedCornerShape(10.dp)).padding(14.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Actions", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                        val ready = state.file != null && state.models != null && !state.busy
                        val modelErr = state.modelsError
                        if (modelErr != null) {
                            Text("OCR models unavailable: $modelErr", color = ErrorRed, fontSize = 12.sp)
                        }

                        Button(
                            onClick = { state.showDialog(DialogKind.SAVE_TXT) },
                            enabled = ready, modifier = Modifier.fillMaxWidth(),
                        ) { Text("Convert whole PDF → TXT") }

                        Button(
                            onClick = { state.showDialog(DialogKind.SAVE_PDF) },
                            enabled = ready, modifier = Modifier.fillMaxWidth(),
                        ) { Text("Convert whole PDF → searchable PDF") }

                        HorizontalDivider(color = Color(0xFFE6E1D8))

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Language", color = Ink)
                            Spacer(Modifier.weight(1f))
                            LanguagePicker(state)
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (state.selectionMode) "Area select: ON" else "Area select: off", color = if (state.selectionMode) Accent else Muted, fontSize = 13.sp)
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(onClick = {
                                state.selectionMode = !state.selectionMode
                                state.selStart = null
                                state.selEnd = null
                            }, enabled = state.file != null && !state.busy) { Text(if (state.selectionMode) "Disable" else "Select area") }
                        }
                        Button(
                            onClick = { runAreaOcr(state, scope) },
                            enabled = ready && state.selStart != null && state.selEnd != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("OCR selected area → text") }

                        if (state.busy || state.status.isNotEmpty()) {
                            HorizontalDivider(color = Color(0xFFE6E1D8))
                            if (state.busy) {
                                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth(), color = Accent)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(state.status, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { state.cancelFlag.set(true) }) { Text("Cancel") }
                                }
                            } else {
                                Text(state.status, color = Muted, fontSize = 12.sp)
                            }
                        }

                        state.error?.let { err ->
                            Text(err, color = ErrorRed, fontSize = 13.sp)
                        }

                        state.report?.let { rep ->
                            HorizontalDivider(color = Color(0xFFE6E1D8))
                            ReportView(rep, state.lastOutput)
                        }

                        state.txtPreview?.let { text ->
                            HorizontalDivider(color = Color(0xFFE6E1D8))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Text preview", fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                                TextButton(onClick = { copyToClipboard(text) }) { Text("Copy") }
                            }
                            SelectionContainer {
                                Text(text.take(24000), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ink)
                            }
                        }

                        state.areaText?.let { text ->
                            HorizontalDivider(color = Color(0xFFE6E1D8))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Selected area", fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                                TextButton(onClick = { copyToClipboard(text) }) { Text("Copy") }
                            }
                            SelectionContainer {
                                Text(text.ifBlank { "(no text recognized)" }, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ink)
                            }
                        }
                    }

                }
                state.dialogKind?.let { kind ->
                    FileDialogOverlay(state, kind, scope)
                }
                }
            }
        }
    }
}

@Composable
private fun FileDialogOverlay(state: UiState, kind: DialogKind, scope: kotlinx.coroutines.CoroutineScope) {
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { },
        contentAlignment = Alignment.Center,
    ) {
        Surface(color = Panel, shape = RoundedCornerShape(12.dp), tonalElevation = 4.dp, modifier = Modifier.widthIn(min = 520.dp, max = 640.dp).height(560.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val title = when (kind) {
                    DialogKind.OPEN -> "Open PDF"
                    DialogKind.SAVE_TXT -> "Save text file"
                    DialogKind.SAVE_PDF -> "Save searchable PDF"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, modifier = Modifier.weight(1f))
                    TextButton(onClick = { state.dialogKind = null }) { Text("Cancel") }
                }
                val dir = state.dialogDir
                Text(dir?.absolutePath ?: "", color = Muted, fontSize = 12.sp, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { dir?.parentFile?.let { state.setDialogDir(it) } }, enabled = dir?.parentFile != null) { Text("↑ Up") }
                    OutlinedButton(onClick = { state.setDialogDir(homeDir()) }) { Text("Home") }
                    OutlinedButton(onClick = { state.setDialogDir(File(homeDir(), "Downloads")) }) { Text("Downloads") }
                    OutlinedButton(onClick = { state.setDialogDir(File(homeDir(), "Desktop")) }) { Text("Desktop") }
                }
                OutlinedTextField(
                    value = state.dialogPath,
                    onValueChange = { state.dialogPath = it },
                    label = { Text(if (kind == DialogKind.OPEN) "File or folder path" else "Folder path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        val f = File(state.dialogPath.trim().removeSurrounding("\""))
                        when {
                            f.isDirectory -> state.setDialogDir(f)
                            kind == DialogKind.OPEN && f.isFile -> {
                                state.dialogKind = null
                                state.openPdf(f, scope)
                            }
                            else -> state.dialogError = "Not found: ${f.path}"
                        }
                    }) { Text("Go") }
                    if (kind != DialogKind.OPEN) {
                        OutlinedTextField(
                            value = state.dialogName,
                            onValueChange = { state.dialogName = it },
                            label = { Text("File name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                state.dialogError?.let { Text(it, color = ErrorRed, fontSize = 12.sp) }
                HorizontalDivider(color = Color(0xFFE6E1D8))
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(state.dialogEntries, key = { it.absolutePath }) { entry ->
                        val isDir = entry.isDirectory
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (isDir) {
                                    state.setDialogDir(entry)
                                } else if (kind == DialogKind.OPEN) {
                                    if (entry.name.endsWith(".pdf", true)) {
                                        state.dialogKind = null
                                        if (state.file == null) state.openPdf(entry, scope) else state.reopenAndOpen(entry, scope)
                                    } else {
                                        state.dialogError = "Only PDF files can be opened here."
                                    }
                                } else {
                                    state.dialogName = entry.name
                                }
                            }.padding(horizontal = 6.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (isDir) "▸  ${entry.name}/" else "     ${entry.name}", color = if (isDir) Ink else Muted, fontSize = 13.sp, fontWeight = if (isDir) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    if (kind != DialogKind.OPEN) {
                        Button(onClick = {
                            val d = state.dialogDir ?: return@Button
                            var name = state.dialogName.trim().ifBlank { "output" }
                            val wantPdf = kind == DialogKind.SAVE_PDF
                            if (wantPdf && !name.endsWith(".pdf", true)) name += ".pdf"
                            if (!wantPdf && !name.endsWith(".txt", true)) name += ".txt"
                            val output = File(d, name)
                            state.dialogKind = null
                            state.beginConvert(if (wantPdf) OutputKind.SEARCHABLE_PDF else OutputKind.TXT, output, scope)
                        }) { Text(if (kind == DialogKind.SAVE_PDF) "Save PDF" else "Save TXT") }
                    } else {
                        Text("Double-click a folder to browse, click a PDF to open.", color = Muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(modelsError: String?) {
    Box(Modifier.fillMaxSize().background(Color(0xFFE9E5DC), RoundedCornerShape(10.dp))) {
        Column(
            Modifier.align(Alignment.Center).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Open a PDF to start", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("Scanned pages are rendered on this device and OCR'd locally — nothing is uploaded.", color = Muted, fontSize = 13.sp)
            Text("Whole PDF → TXT · Whole PDF → searchable PDF · drag an area → text", color = Muted, fontSize = 13.sp)
            if (modelsError != null) Text("Models: $modelsError", color = ErrorRed, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LanguagePicker(state: UiState) {
    var open by remember { mutableStateOf(false) }
    val models = state.models
    val available = OcrLanguage.entries.filter { models?.supports(it) == true }.ifEmpty { listOf(OcrLanguage.LATIN) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = !state.busy) {
            Text("${state.language.label} ▾", fontSize = 13.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (lang in available) {
                DropdownMenuItem(text = { Text(lang.label) }, onClick = {
                    state.language = lang
                    open = false
                })
            }
        }
    }
}

@Composable
private fun PagePreview(state: UiState) {
    val bmp = state.preview ?: return
    val imgW = state.previewDims.width
    val imgH = state.previewDims.height
    Canvas(
        Modifier.fillMaxSize().pointerInput(state.selectionMode, state.pageIndex, bmp) {
            if (!state.selectionMode) return@pointerInput
            fun norm(pos: Offset): Offset {
                val scale = min(size.width.toFloat() / imgW, size.height.toFloat() / imgH)
                val dw = imgW * scale
                val dh = imgH * scale
                val ox = (size.width - dw) / 2f
                val oy = (size.height - dh) / 2f
                return Offset(((pos.x - ox) / dw).coerceIn(0f, 1f), ((pos.y - oy) / dh).coerceIn(0f, 1f))
            }
            detectDragGestures(
                onDragStart = { off ->
                    val n = norm(off)
                    state.selStart = n
                    state.selEnd = n
                },
                onDrag = { change, _ -> state.selEnd = norm(change.position) },
                onDragEnd = {},
            )
        },
    ) {
        val scale = min(size.width / imgW, size.height / imgH)
        val dw = imgW * scale
        val dh = imgH * scale
        val ox = (size.width - dw) / 2f
        val oy = (size.height - dh) / 2f
        drawImage(
            image = bmp,
            dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
            dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
        val a = state.selStart
        val b = state.selEnd
        if (a != null && b != null) {
            val x0 = ox + min(a.x, b.x) * dw
            val y0 = oy + min(a.y, b.y) * dh
            val w = kotlin.math.abs(a.x - b.x) * dw
            val h = kotlin.math.abs(a.y - b.y) * dh
            if (w > 2 && h > 2) {
                drawRect(color = Accent.copy(alpha = 0.18f), topLeft = Offset(x0, y0), size = Size(w, h))
                drawRect(color = Accent, topLeft = Offset(x0, y0), size = Size(w, h), style = Stroke(width = 2.5f))
            }
        }
    }
}

@Composable
private fun ReportView(rep: ConvertReport, output: File?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Result", fontWeight = FontWeight.SemiBold, color = Ink)
        val ocr = rep.ocrPages.size
        val native = rep.pages.size - ocr
        Text("${rep.pages.size} page(s) · $ocr OCR'd · $native native text · ${"%.1f".format(rep.totalMs / 1000.0)} s", color = Ink, fontSize = 13.sp)
        if (ocr > 0) Text("Mean OCR confidence ${"%.2f".format(rep.avgConfidence)}", color = Ink, fontSize = 13.sp)
        if (rep.reviewPages.isEmpty()) {
            Text("No pages flagged for review.", color = Accent, fontSize = 13.sp)
        } else {
            Text("Review (${rep.reviewPages.size}): " + rep.reviewPages.joinToString(", ") { "p${it.pageNumber} (${it.notes.joinToString("; ")})" }, color = Color(0xFF8A5A00), fontSize = 12.sp)
        }
        output?.let { f ->
            Text(f.absolutePath, color = Muted, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { openInDesktop(f) }) { Text("Open") }
                OutlinedButton(onClick = { openInDesktop(f.parentFile) }) { Text("Show in folder") }
            }
        }
    }
}

// ---------------- state helpers ----------------

private fun UiState.openPdf(file: File, scope: kotlinx.coroutines.CoroutineScope) {
    error = null
    report = null
    txtPreview = null
    areaText = null
    lastOutput = null
    status = ""
    selStart = null
    selEnd = null
    scope.launch {
        busy = true
        previewLoading = true
        status = "Opening ${file.name}…"
        try {
            val (count, kinds) = withContext(Dispatchers.IO) {
                PdfBoxOps.open(file).use { doc ->
                    val texts = PdfBoxOps.extractNativeTexts(doc)
                    doc.numberOfPages to texts.map { PageAudit.inspect(it).kind }
                }
            }
            this@openPdf.file = file
            pageCount = count
            pageKinds = kinds
            pageIndex = 0
            goTo(0, scope)
        } catch (e: Exception) {
            error = "Could not open PDF: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            busy = false
            status = ""
            previewLoading = false
        }
    }
}

private fun UiState.goTo(index: Int, scope: kotlinx.coroutines.CoroutineScope) {
    val f = file ?: return
    if (index < 0 || index >= pageCount) return
    pageIndex = index
    selStart = null
    selEnd = null
    areaText = null
    previewLoading = true
    scope.launch {
        try {
            val (bmp, dims) = withContext(Dispatchers.IO) {
                PdfBoxOps.open(f).use { doc ->
                    val rp = PdfBoxOps.renderPage(doc, index, dpi = 120, maxSidePx = 1400)
                    rp.image.toBufferedImage().toComposeImageBitmap() to IntSize(rp.image.width, rp.image.height)
                }
            }
            preview = bmp
            previewDims = dims
        } catch (e: Exception) {
            error = "Preview failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            previewLoading = false
        }
    }
}

private fun homeDir(): File = File(System.getProperty("user.home") ?: ".")

private fun UiState.showDialog(kind: DialogKind) {
    dialogKind = kind
    dialogError = null
    val base = file?.parentFile?.takeIf { it.isDirectory }
        ?: listOf(File(homeDir(), "Downloads"), File(homeDir(), "Desktop"), homeDir()).firstOrNull { it.isDirectory }
        ?: homeDir()
    setDialogDir(base)
    val stem = file?.nameWithoutExtension ?: "document"
    dialogName = if (kind == DialogKind.SAVE_PDF) "$stem-searchable.pdf" else "$stem.txt"
}

private fun UiState.setDialogDir(dir: File) {
    val d = dir.takeIf { it.isDirectory } ?: dir.parentFile ?: homeDir()
    dialogDir = d
    dialogEntries = (d.listFiles() ?: emptyArray())
        .filter { it.isDirectory || it.name.endsWith(".pdf", true) }
        .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        .take(500)
    dialogPath = d.absolutePath
    dialogError = null
}

private fun UiState.reopenAndOpen(entry: File, scope: kotlinx.coroutines.CoroutineScope) {
    openPdf(entry, scope)
}

private fun UiState.beginConvert(kind: OutputKind, output: File, scope: kotlinx.coroutines.CoroutineScope) {
    val f = file ?: return
    val models = models ?: return
    val lang = language
    error = null
    report = null
    txtPreview = null
    areaText = null
    lastOutput = null
    busy = true
    progress = 0f
    status = "Starting…"
    cancelFlag.set(false)
    scope.launch {
        try {
            val rep = withContext(Dispatchers.IO) {
                Converter.convert(
                    source = f, output = output, opts = ConvertOptions(kind, lang),
                    models = models, onProgress = { done, total, msg ->
                        SwingUtilities.invokeLater {
                            progress = if (total == 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
                            status = msg
                        }
                    },
                    isCancelled = { cancelFlag.get() },
                )
            }
            report = rep
            lastOutput = output
            status = "Done: ${output.name}"
            if (kind == OutputKind.TXT) {
                txtPreview = runCatching { output.readText(Charsets.UTF_8) }.getOrNull()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            status = "Cancelled"
        } catch (e: Exception) {
            error = "Conversion failed: ${e.message ?: e.javaClass.simpleName}"
            status = ""
        } finally {
            busy = false
        }
    }
}

private fun runAreaOcr(state: UiState, scope: kotlinx.coroutines.CoroutineScope) {
    val f = state.file ?: return
    val models = state.models ?: return
    val a = state.selStart ?: return
    val b = state.selEnd ?: return
    val nx0 = min(a.x, b.x)
    val nx1 = max(a.x, b.x)
    val ny0 = min(a.y, b.y)
    val ny1 = max(a.y, b.y)
    if (nx1 - nx0 < 0.004f || ny1 - ny0 < 0.004f) {
        state.error = "Selection is too small — drag a larger rectangle."
        return
    }
    val lang = state.language
    val page = state.pageIndex
    state.error = null
    state.areaText = null
    state.busy = true
    state.status = "OCR on selected area…"
    state.cancelFlag.set(false)
    scope.launch {
        try {
            val text = withContext(Dispatchers.IO) {
                val rendered = PdfBoxOps.open(f).use { doc -> PdfBoxOps.renderPage(doc, page, dpi = 300, maxSidePx = 3600) }
                val img = rendered.image
                val x = (nx0 * img.width).roundToInt().coerceIn(0, img.width - 1)
                val y = (ny0 * img.height).roundToInt().coerceIn(0, img.height - 1)
                val w = ((nx1 - nx0) * img.width).roundToInt().coerceIn(1, img.width - x)
                val h = ((ny1 - ny0) * img.height).roundToInt().coerceIn(1, img.height - y)
                val crop = ImageOps.crop(img, x, y, w, h)
                SolutModels.fromDir(ModelLocator.resolve())
                val res = Converter.ocrImage(crop, models, lang)
                TextFormat.formatPage(res.lines, lang.id)
            }
            state.areaText = text.ifBlank { "" }
            state.status = "Area OCR done"
        } catch (e: Exception) {
            state.error = "Area OCR failed: ${e.message ?: e.javaClass.simpleName}"
            state.status = ""
        } finally {
            state.busy = false
        }
    }
}

private fun openInDesktop(f: File) {
    runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(f) }
}

private fun copyToClipboard(text: String) {
    runCatching {
        val sel = java.awt.datatransfer.StringSelection(text)
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, sel)
    }
}

private fun RgbImage.toBufferedImage(): BufferedImage {
    val bi = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    bi.setRGB(0, 0, width, height, argb, 0, width)
    return bi
}

