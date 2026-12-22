package solutpdf.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val Ink = Color(0xFF1B2430)
private val Muted = Color(0xFF5B6B7C)
private val Accent = Color(0xFF0F6E5C)
private val Paper = Color(0xFFF6F4EF)
private val Panel = Color(0xFFFFFFFF)
private val Stage = Color(0xFFE9E5DC)
private val ErrorRed = Color(0xFFB3261E)
private val Warn = Color(0xFF8A5A00)

private val SolutColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    surface = Panel,
    background = Paper,
    onSurface = Ink,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        val initial = shareIntentUri(intent)
        setContent {
            MaterialTheme(colorScheme = SolutColors) {
                SolutPdfApp(initial)
            }
        }
    }

    private fun shareIntentUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }
    }
}

private class AppState {
    var models by mutableStateOf<OcrModels?>(null)
    var modelsError by mutableStateOf<String?>(null)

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
    val cancelFlag = AtomicBoolean(false)
}

private val mainHandler = Handler(Looper.getMainLooper())
private fun onMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
}

@Composable
private fun SolutPdfApp(initialUri: Uri?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { AppState() }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) state.importUri(context, uri, scope)
    }
    val createTxt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) state.startConvert(context, OutputKind.TXT, uri, scope)
    }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) state.startConvert(context, OutputKind.SEARCHABLE_PDF, uri, scope)
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { AndroidModels.load(context) }
                .onSuccess { m -> onMain { state.models = m; state.language = OcrLanguage.entries.first { m.supports(it) } } }
                .onFailure { e -> onMain { state.modelsError = e.message ?: "models unavailable" } }
        }
        if (initialUri != null && state.file == null) state.importUri(context, initialUri, scope)
    }

    Surface(Modifier.fillMaxSize(), color = Paper) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SolutPDF", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Text("Local OCR · 100% offline", fontSize = 12.sp, color = Muted)
                }
                OutlinedButton(onClick = { openLauncher.launch(arrayOf("application/pdf")) }, enabled = !state.busy) {
                    Text("Open PDF")
                }
            }

            state.modelsError?.let { msg ->
                PanelCard { Text("OCR models unavailable: $msg", color = ErrorRed, fontSize = 13.sp) }
            }

            val f = state.file
            if (f == null) {
                PanelCard {
                    Text("Turn scanned PDFs into text", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = Ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• Whole PDF → plain text (.txt)\n• Whole PDF → searchable PDF\n• Drag an area on a page → copy its text",
                        fontSize = 13.sp, color = Muted, lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Pages are rendered and OCR'd on the phone. Everything works offline.", fontSize = 12.sp, color = Muted)
                }
            } else {
                // File + preview card
                PanelCard {
                    Text(f.name, fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { state.goTo(state.pageIndex - 1, scope) }, enabled = state.pageIndex > 0 && !state.busy) { Text("‹") }
                        Text("  Page ${state.pageIndex + 1} / ${state.pageCount}  ", color = Ink, fontSize = 14.sp)
                        OutlinedButton(onClick = { state.goTo(state.pageIndex + 1, scope) }, enabled = state.pageIndex < state.pageCount - 1 && !state.busy) { Text("›") }
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = { state.selectionMode = !state.selectionMode; state.selStart = null; state.selEnd = null },
                            enabled = !state.busy,
                        ) { Text(if (state.selectionMode) "Cancel" else "Select area", fontSize = 13.sp) }
                    }
                    val kindText = when (state.pageKinds.getOrNull(state.pageIndex)) {
                        PageKind.DIGITAL -> "Already has a text layer — kept as-is."
                        PageKind.SCANNED -> "Scanned page — OCR will run on it."
                        PageKind.BROKEN -> "Embedded text looks broken — OCR will replace it."
                        null -> ""
                    }
                    Text(kindText, color = Muted, fontSize = 12.sp)

                    Box(
                        Modifier.fillMaxWidth().height(400.dp).background(Stage, RoundedCornerShape(10.dp))
                            .border(1.dp, if (state.selectionMode) Accent else Color(0xFFD8D2C6), RoundedCornerShape(10.dp)),
                    ) {
                        val bmp = state.preview
                        if (bmp == null || state.previewLoading) {
                            Text(if (state.previewLoading) "Rendering page…" else "No preview", Modifier.align(Alignment.Center), color = Muted)
                        } else {
                            PreviewCanvas(state, bmp)
                        }
                        if (state.selectionMode) {
                            Text(
                                "Drag a rectangle around the text you want.",
                                Modifier.align(Alignment.TopCenter).padding(6.dp).background(Color(0xE6FFFFFF), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 11.sp, color = Ink,
                            )
                        }
                    }
                    if (state.selectionMode) {
                        Button(
                            onClick = { state.runAreaOcr(context, scope) },
                            enabled = !state.busy && state.selStart != null && state.selEnd != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("OCR selected area → text") }
                    }
                }

                // Area result
                state.areaText?.let { text ->
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Selected area", fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                            TextButton(onClick = { copyText(context, text) }) { Text("Copy") }
                            TextButton(onClick = {
                                val out = File(File(context.cacheDir, "out").apply { mkdirs() }, "area.txt").apply { writeText(text + "\n") }
                                shareOrOpen(context, out, "text/plain", share = true)
                            }) { Text("Share") }
                        }
                        SelectionContainer {
                            Text(text.ifBlank { "(no text recognized)" }, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ink)
                        }
                    }
                }

                // Actions
                PanelCard {
                    Text("Convert", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Language", color = Ink, fontSize = 14.sp)
                        Spacer(Modifier.weight(1f))
                        LanguageMenu(state)
                    }
                    val ready = state.models != null && !state.busy
                    Button(
                        onClick = { createTxt.launch(f.nameWithoutExtension + ".txt") },
                        enabled = ready, modifier = Modifier.fillMaxWidth(),
                    ) { Text("Whole PDF → TXT") }
                    Button(
                        onClick = { createPdf.launch(f.nameWithoutExtension + "-searchable.pdf") },
                        enabled = ready, modifier = Modifier.fillMaxWidth(),
                    ) { Text("Whole PDF → searchable PDF") }
                    Text("The searchable PDF keeps the original pages and adds an invisible text layer.", fontSize = 11.sp, color = Muted)
                }

                // Progress
                if (state.busy || state.status.isNotEmpty()) {
                    PanelCard {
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
                }

                state.error?.let { err ->
                    PanelCard { Text(err, color = ErrorRed, fontSize = 13.sp) }
                }

                state.report?.let { rep ->
                    PanelCard {
                        Text("Result", fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 16.sp)
                        val ocr = rep.ocrPages.size
                        Text("${rep.pages.size} page(s) · $ocr OCR'd · ${rep.pages.size - ocr} native text · ${"%.1f".format(rep.totalMs / 1000.0)} s", fontSize = 13.sp, color = Ink)
                        if (ocr > 0) Text("Mean OCR confidence ${"%.2f".format(rep.avgConfidence)}", fontSize = 13.sp, color = Ink)
                        if (rep.reviewPages.isEmpty()) {
                            Text("No pages flagged for review.", fontSize = 13.sp, color = Accent)
                        } else {
                            Text("Review: " + rep.reviewPages.joinToString(", ") { "p${it.pageNumber} (${it.notes.joinToString("; ")})" }, fontSize = 12.sp, color = Warn)
                        }
                        val out = state.lastOutput
                        if (out != null) {
                            val mime = if (out.extension.equals("pdf", true)) "application/pdf" else "text/plain"
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { shareOrOpen(context, out, mime, share = false) }) { Text("Open") }
                                OutlinedButton(onClick = { shareOrOpen(context, out, mime, share = true) }) { Text("Share") }
                            }
                            Text("A copy is kept in the app cache while SolutPDF is open.", fontSize = 11.sp, color = Muted)
                        }
                    }
                }

                // TXT preview
                state.txtPreview?.let { text ->
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Text preview", fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                            TextButton(onClick = { copyText(context, text) }) { Text("Copy") }
                        }
                        SelectionContainer {
                            Text(text.take(6000), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ink)
                        }
                    }
                }
            }

            Text("100% offline · no Internet permission · models bundled in the app", fontSize = 11.sp, color = Muted)
        }
    }
}

@Composable
private fun PanelCard(content: @Composable () -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun LanguageMenu(state: AppState) {
    var open by remember { mutableStateOf(false) }
    val models = state.models
    val available = OcrLanguage.entries.filter { models?.supports(it) == true }.ifEmpty { listOf(OcrLanguage.LATIN) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = !state.busy) { Text("${state.language.label} ▾", fontSize = 13.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (lang in available) {
                DropdownMenuItem(text = { Text(lang.label) }, onClick = { state.language = lang; open = false })
            }
        }
    }
}

@Composable
private fun PreviewCanvas(state: AppState, bmp: ImageBitmap) {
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
                onDrag = { change, _ ->
                    state.selEnd = norm(change.position)
                    change.consume()
                },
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
            val w = abs(a.x - b.x) * dw
            val h = abs(a.y - b.y) * dh
            if (w > 2 && h > 2) {
                drawRect(color = Accent.copy(alpha = 0.18f), topLeft = Offset(x0, y0), size = Size(w, h))
                drawRect(color = Accent, topLeft = Offset(x0, y0), size = Size(w, h), style = Stroke(width = 3f))
            }
        }
    }
}

// ---------------- helpers ----------------

private fun AppState.importUri(context: Context, uri: Uri, scope: CoroutineScope) {
    error = null
    busy = true
    status = "Importing PDF…"
    scope.launch {
        try {
            val file = withContext(Dispatchers.IO) {
                val raw = queryDisplayName(context, uri) ?: "document.pdf"
                val safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "document.pdf" }
                val name = if (safe.endsWith(".pdf", true)) safe else "$safe.pdf"
                val dir = File(context.cacheDir, "inbox").apply { mkdirs() }
                val out = File(dir, name)
                context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                    ?: error("Cannot read the selected file")
                out
            }
            openPdf(file, scope)
        } catch (e: Exception) {
            error = "Could not open PDF: ${e.message ?: e.javaClass.simpleName}"
            status = ""
            busy = false
        }
    }
}

private fun AppState.openPdf(file: File, scope: CoroutineScope) {
    report = null
    txtPreview = null
    areaText = null
    lastOutput = null
    selStart = null
    selEnd = null
    selectionMode = false
    busy = true
    previewLoading = true
    status = "Opening ${file.name}…"
    scope.launch {
        try {
            val (count, kinds, previewPair) = withContext(Dispatchers.IO) {
                val doc = AndroidPdfOps.open(file)
                val (kinds, count) = try {
                    val texts = AndroidPdfOps.extractNativeTexts(doc)
                    texts.map { PageAudit.inspect(it).kind } to doc.numberOfPages
                } finally {
                    runCatching { doc.close() }
                }
                val rp = AndroidPdfRenderer(file).use { it.renderPage(0, dpi = 110, maxSidePx = 1100) }
                Triple(count, kinds, rp.image to IntSize(rp.image.width, rp.image.height))
            }
            this@openPdf.file = file
            this@openPdf.pageCount = count
            this@openPdf.pageKinds = kinds
            this@openPdf.pageIndex = 0
            preview = previewPair.first.toBitmap().asImageBitmap()
            previewDims = previewPair.second
            status = ""
        } catch (e: Exception) {
            error = "Could not open PDF: ${e.message ?: e.javaClass.simpleName}"
            status = ""
        } finally {
            busy = false
            previewLoading = false
        }
    }
}

private fun AppState.goTo(index: Int, scope: CoroutineScope) {
    val f = file ?: return
    if (index < 0 || index >= pageCount) return
    pageIndex = index
    selStart = null
    selEnd = null
    selectionMode = false
    areaText = null
    previewLoading = true
    scope.launch {
        try {
            val pair = withContext(Dispatchers.IO) {
                val rp = AndroidPdfRenderer(f).use { it.renderPage(index, dpi = 110, maxSidePx = 1100) }
                rp.image to IntSize(rp.image.width, rp.image.height)
            }
            preview = pair.first.toBitmap().asImageBitmap()
            previewDims = pair.second
        } catch (e: Exception) {
            error = "Preview failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            previewLoading = false
        }
    }
}

private fun AppState.startConvert(context: Context, kind: OutputKind, uri: Uri, scope: CoroutineScope) {
    val f = file ?: return
    val models = models ?: return
    error = null
    report = null
    txtPreview = null
    areaText = null
    lastOutput = null
    busy = true
    progress = 0f
    status = "Starting…"
    cancelFlag.set(false)
    val lang = language
    scope.launch {
        try {
            val outName = if (kind == OutputKind.TXT) f.nameWithoutExtension + ".txt" else f.nameWithoutExtension + "-searchable.pdf"
            val tmp = File(File(context.cacheDir, "out").apply { mkdirs() }, outName)
            val rep = withContext(Dispatchers.IO) {
                val r = AndroidConverter.convert(
                    source = f, output = tmp,
                    opts = ConvertOptions(kind, lang), models = models,
                    onProgress = { done, total, msg ->
                        onMain {
                            progress = if (total == 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
                            status = msg
                        }
                    },
                    isCancelled = { cancelFlag.get() },
                )
                context.contentResolver.openOutputStream(uri)?.use { os -> tmp.inputStream().use { it.copyTo(os) } }
                    ?: error("Cannot write to the chosen location")
                r
            }
            report = rep
            lastOutput = tmp
            status = "Saved"
            if (kind == OutputKind.TXT) txtPreview = runCatching { tmp.readText(Charsets.UTF_8) }.getOrNull()
        } catch (e: CancellationException) {
            status = "Cancelled"
        } catch (e: Exception) {
            error = "Conversion failed: ${e.message ?: e.javaClass.simpleName}"
            status = ""
        } finally {
            busy = false
        }
    }
}

private fun AppState.runAreaOcr(context: Context, scope: CoroutineScope) {
    val f = file ?: return
    val models = models ?: return
    val a = selStart ?: return
    val b = selEnd ?: return
    val nx0 = min(a.x, b.x)
    val nx1 = max(a.x, b.x)
    val ny0 = min(a.y, b.y)
    val ny1 = max(a.y, b.y)
    if (nx1 - nx0 < 0.006f || ny1 - ny0 < 0.006f) {
        error = "Selection is too small — drag a larger rectangle."
        return
    }
    val lang = language
    val page = pageIndex
    error = null
    areaText = null
    busy = true
    status = "OCR on selected area…"
    scope.launch {
        try {
            val text = withContext(Dispatchers.IO) {
                val img = AndroidPdfRenderer(f).use { it.renderPage(page, dpi = 300, maxSidePx = 3200).image }
                val x = (nx0 * img.width).roundToInt().coerceIn(0, img.width - 1)
                val y = (ny0 * img.height).roundToInt().coerceIn(0, img.height - 1)
                val w = ((nx1 - nx0) * img.width).roundToInt().coerceIn(1, img.width - x)
                val h = ((ny1 - ny0) * img.height).roundToInt().coerceIn(1, img.height - y)
                val crop = ImageOps.crop(img, x, y, w, h)
                val res = AndroidConverter.ocrImage(crop, models, lang)
                TextFormat.formatPage(res.lines, lang.id)
            }
            areaText = text.ifBlank { "" }
            status = ""
        } catch (e: Exception) {
            error = "Area OCR failed: ${e.message ?: e.javaClass.simpleName}"
            status = ""
        } finally {
            busy = false
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
    }
    return name
}

private fun RgbImage.toBitmap(): Bitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bmp.setPixels(argb, 0, width, 0, 0, width, height)
    return bmp
}

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("SolutPDF", text))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

private fun shareOrOpen(context: Context, file: File, mime: String, share: Boolean) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = if (share) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(if (share) Intent.createChooser(intent, "Share with") else intent)
    }.onFailure {
        Toast.makeText(context, "No app available for this action", Toast.LENGTH_SHORT).show()
    }
}
