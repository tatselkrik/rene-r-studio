package com.idphoto.printing.ui

import android.graphics.Bitmap
import androidx.compose.runtime.saveable.rememberSaveable
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.idphoto.printing.core.FloatRect
import com.idphoto.printing.core.ImageSize
import com.idphoto.printing.core.LandscapeCrop
import com.idphoto.printing.image.PhotoAdjustments
import com.idphoto.printing.image.PhotoAdjustmentProcessor
import com.idphoto.printing.image.ImportedPhoto
import com.idphoto.printing.image.PhotoImporter
import com.idphoto.printing.image.BackgroundWhitener
import com.idphoto.printing.print.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LandscapePhotoScreen(connection: PrinterConnection, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by connection.state.collectAsStateWithLifecycle()
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    var pendingCapture by rememberSaveable { mutableStateOf<CapturedPhoto?>(null) }
    var sourceFile by rememberSaveable { mutableStateOf<File?>(null) }
    var adjusting by rememberSaveable { mutableStateOf(false) }
    var photo by remember { mutableStateOf<ImportedPhoto?>(null) }
    var crop by rememberSaveable { mutableStateOf<FloatRect?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    val backgroundWhitener = remember { BackgroundWhitener() }
    var whiteBackgroundEnabled by rememberSaveable { mutableStateOf(false) }
    var whiteBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var whiteSource by remember { mutableStateOf<Bitmap?>(null) }
    var backgroundBusy by remember { mutableStateOf(false) }
    var backgroundError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(backgroundWhitener) { onDispose { backgroundWhitener.close() } }
    var finalPreview by rememberSaveable { mutableStateOf(false) }
    var adjustments by rememberSaveable { mutableStateOf(PhotoAdjustments.NEUTRAL) }
    var auto by rememberSaveable { mutableStateOf(false) }
    val sourceBitmap = if (whiteBackgroundEnabled && whiteSource === preview) whiteBitmap ?: preview else preview
    val backgroundReady = !whiteBackgroundEnabled || (!backgroundBusy && whiteSource === preview && whiteBitmap != null)
    val edits = rememberPhotoEdits(sourceBitmap, adjustments, auto)
    val activeBitmap = edits.bitmap
    val adjustmentsReady = backgroundReady && edits.ready
    LaunchedEffect(preview, whiteBackgroundEnabled) {
        val source = preview
        if (source == null) {
            whiteSource = null
            whiteBitmap = null
            return@LaunchedEffect
        }
        if (!whiteBackgroundEnabled || (whiteSource === source && whiteBitmap != null)) return@LaunchedEffect
        backgroundBusy = true
        backgroundError = null
        try {
            whiteBitmap = backgroundWhitener.whiten(source)
            whiteSource = source
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { backgroundError = "White background could not be prepared. Turn Background off or reframe and retry." }
        finally { backgroundBusy = false }
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }


    fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            error = null
            message = null
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "The photo could not be processed." }
            finally { busy = false }
        }
    }
    fun openPhoto(uri: Uri) = work {
        val opened = PhotoImporter.open(context, uri)
        sourceFile?.delete()
        sourceFile = opened.file
        adjusting = false
        photo = opened
        crop = LandscapeCrop.fit(opened.size)
        preview = null
        finalPreview = false
    }
    // Re-read the original crop only on export. Preview edits remain cheap and Auto stays identical.
    suspend fun render(output: File, tone: PhotoColorTone = PhotoColorTone.NEUTRAL): File {
        val source = requireNotNull(photo)
        val selection = requireNotNull(crop)
        val bitmap = PhotoImporter.cropBitmap(source, selection, squareOnly = false, targetWidth = 2100)
        try {
            val base = if (whiteBackgroundEnabled) backgroundWhitener.whiten(bitmap) else bitmap
            try {
                val result = withContext(Dispatchers.Default) { PhotoAdjustmentProcessor.apply(base, edits.settings) }
                try { return LandscapeJpegGenerator.generate(output, result, tone) }
                finally { if (result !== base) result.recycle() }
            } finally { if (base !== bitmap) base.recycle() }
        } finally { bitmap.recycle() }
    }

    LaunchedEffect(Unit) {
        val file = sourceFile ?: return@LaunchedEffect
        try {
            val restored = PhotoImporter.reopen(file)
            if (sourceFile != file) return@LaunchedEffect
            photo = restored
            val savedCrop = crop
            if (adjusting && savedCrop != null) {
                val result = PhotoImporter.cropBitmap(restored, savedCrop, false, targetWidth = 800)
                if (sourceFile == file && adjusting) preview = result
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (sourceFile == file) {
                finalPreview = false
                adjusting = false
                error = "Reopen this photo to continue."
            }
        }
    }

    val picker = rememberLauncherForActivityResult(OpenPhotoContract()) { uri ->
        if (uri != null) openPhoto(uri)
    }
    pendingCapture?.let { capture ->
        SaveCaptureScreen(capture, onLater = { pendingCapture = null; onBack() }) { savedUri ->
            pendingCapture = null
            capture.file.delete()
            openPhoto(savedUri)
        }
        return
    }
    if (cameraOpen) {
        BackHandler { cameraOpen = false }
        CaptureScreen(state, onCaptured = {
            cameraOpen = false
            pendingCapture = it
        }, onPrinterSetup = { cameraOpen = false }, onChoosePhoto = {
            cameraOpen = false
            picker.launch(Unit)
        }, landscape = true)
        return
    }
    fun back() {
        if (finalPreview) { finalPreview = false; error = null; message = null }
        else if (preview != null) { adjusting = false; preview = null; error = null; message = null }
        else { sourceFile?.delete(); onBack() }
    }
    BackHandler { if (!busy) back() }

    Column(Modifier.fillMaxSize().background(CanvasCream).safeDrawingPadding().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (preview == null) "Landscape Photo" else if (finalPreview) "7 × 5 Print Preview" else "Adjust Photo", style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text("${if (state.landscapeBorderless) "Borderless" else "Bordered"} • ${state.paperType.label}",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
        val source = photo
        val selection = crop
        Box((if (preview != null && !finalPreview) Modifier.fillMaxWidth().height(200.dp) else Modifier.weight(1f).fillMaxWidth()), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val imageModifier = Modifier.width(minOf(maxWidth, maxHeight * LandscapeCrop.ASPECT)).aspectRatio(LandscapeCrop.ASPECT)
            val ready = activeBitmap
            if (ready != null) {
                if (finalPreview && !state.landscapeBorderless) {
                    BoxWithConstraints(imageModifier.background(Color.White), contentAlignment = Alignment.Center) {
                        Image(ready.asImageBitmap(), contentDescription = "Bordered landscape photo preview",
                            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(
                                horizontal = maxWidth * (LANDSCAPE_BORDER_MM / 177.8f),
                                vertical = maxHeight * (LANDSCAPE_BORDER_MM / 127f)))
                    }
                } else PhotoCrop(ready, LandscapeCrop.fit(ImageSize(ready.width, ready.height)),
                    ImageSize(ready.width, ready.height), imageModifier)
            } else if (source != null && selection != null) {
                var size by remember { mutableStateOf(IntSize.Zero) }
                val current by rememberUpdatedState(selection)
                PhotoCrop(source.preview, selection, source.size,
                    imageModifier.onSizeChanged { size = it }
                        .semantics { contentDescription = "Landscape crop preview" }
                        .pointerInput(source, size, busy) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (!busy && size.width > 0) {
                                    val scale = size.width / current.width
                                    crop = LandscapeCrop.fit(source.size,
                                        current.centerX - pan.x / scale, current.centerY - pan.y / scale,
                                        LandscapeCrop.zoom(source.size, current) * zoom)
                                }
                            }
                        })
            } else Text("Open a photo to print.", color = Muted)
            }
            if (busy) CircularProgressIndicator()
        }
        if (preview == null && source != null && selection != null) {
            Text("Drag and zoom to fill the page.", style = MaterialTheme.typography.bodySmall)
            Slider(LandscapeCrop.zoom(source.size, selection), onValueChange = {
                crop = LandscapeCrop.fit(source.size, selection.centerX, selection.centerY, it)
            }, valueRange = 1f..8f, enabled = !busy,
                modifier = Modifier.semantics { contentDescription = "Landscape zoom" })
            Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.TopCenter) {
                if (selection.width < 2100 || selection.height < 1500)
                    Text("Low resolution: prints may look softer.", color = androidx.compose.ui.graphics.Color(0xFF9A6700),
                        style = MaterialTheme.typography.bodySmall)
            }
        }
        if (preview != null && !finalPreview) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Background", Modifier.clickable(enabled = !busy) { whiteBackgroundEnabled = !whiteBackgroundEnabled }, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.size(6.dp))
                        Switch(whiteBackgroundEnabled, onCheckedChange = { whiteBackgroundEnabled = it },
                            enabled = !busy, modifier = Modifier.semantics { contentDescription = "Background" })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto", Modifier.clickable(enabled = !busy) { adjustments = PhotoAdjustments.NEUTRAL; auto = !auto }, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.size(6.dp))
                        Switch(auto, onCheckedChange = { adjustments = PhotoAdjustments.NEUTRAL; auto = it },
                            enabled = !busy, modifier = Modifier.semantics { contentDescription = "Auto" })
                    }
                }
                if (backgroundBusy && whiteBackgroundEnabled) Text("Preparing white background…", style = MaterialTheme.typography.bodySmall)
                if (whiteBackgroundEnabled) backgroundError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                PhotoAdjustmentControls(adjustments, auto || busy) { adjustments = it }
                edits.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        message?.let { Text(it, color = Pine, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(8.dp))
        if (preview == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button({ cameraOpen = true }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) { Text("Take Photo") }
                OutlinedButton({ picker.launch(Unit) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) {
                    Text("Open Photo")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(::back, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) { Text("Back") }
                Button({ work {
                    preview = PhotoImporter.cropBitmap(requireNotNull(photo), requireNotNull(crop), squareOnly = false, targetWidth = 800)
                    adjusting = true
                    whiteBackgroundEnabled = false
                    whiteBitmap = null
                    whiteSource = null
                    backgroundError = null
                    adjustments = PhotoAdjustments.NEUTRAL
                    auto = false
                    finalPreview = false
                } }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy && source != null) { Text("Adjust") }
            }
        } else if (!finalPreview) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(::back, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) { Text("Reframe") }
                Button({ finalPreview = true }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy && adjustmentsReady) { Text("Print preview") }
            }
        } else {
            Text(state.message, color = Muted, style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ work {
                val jpeg = withContext(Dispatchers.IO) {
                    render(createShareJpeg(File(context.cacheDir, "print"), "landscape-share-"))
                }
                SheetJpegActions.share(context, jpeg, "Share landscape photo")
            } }, Modifier.fillMaxWidth().height(48.dp), enabled = !busy && adjustmentsReady) { Text("Share") }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Print", Modifier.weight(1f))
                listOf(true to "Borderless", false to "Bordered").forEach { (borderless, label) ->
                    FilterChip(selected = state.landscapeBorderless == borderless,
                        onClick = { scope.launch { connection.selectLandscapeBorderless(borderless); error = null; message = null } },
                        label = { Text(if (state.landscapeBorderless == borderless) "✓ $label" else label) }, enabled = !busy && !state.checking,
                        modifier = Modifier.semantics { contentDescription = "Landscape $label" })
                }
            }
            if (!state.landscapeBorderless) Text("White margins surround the print. Share exports only the photo.",
                style = MaterialTheme.typography.bodySmall, color = Muted)
            PaperTypeChoice(state.paperType, !busy && !state.checking) { paper ->
                scope.launch { connection.selectPaper(paper) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(::back, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) { Text("Back") }
                Button({ work {
                    if (connection.state.value.profile == null) connection.refresh()
                    val printer = connection.state.value.profile ?: error(connection.state.value.message)
                    val paper = connection.state.value.paperType
                    val mode = if (connection.state.value.landscapeBorderless) DirectPrintMode.LANDSCAPE_BORDERLESS
                        else DirectPrintMode.LANDSCAPE_BORDERED
                    message = withContext(Dispatchers.IO) {
                        withPrintFile(context.cacheDir) { job ->
                            val jpeg = render(job, PhotoColorTone.DIRECT_PRINT_WARM)
                            DirectIppPrinter.printJpeg(printer, jpeg, "Landscape photo 7x5", paper, mode).message
                        }
                    }
                } }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy && !state.checking && adjustmentsReady) {
                    Text(if (busy) "Working…" else if (state.profile == null) "Retry print" else "Print")
                }
            }
        }
    }
}
