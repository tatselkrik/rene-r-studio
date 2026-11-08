package com.idphoto.printing.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.TransformExperimental
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.idphoto.printing.core.CaptureGuideMapper
import com.idphoto.printing.core.ImageSize
import com.idphoto.printing.image.BitmapLoader
import com.idphoto.printing.core.FloatRect
import com.idphoto.printing.print.PrinterConnectionState
import java.io.File
import java.util.Locale
import java.util.UUID

data class CapturedPhoto(
    val file: File,
    val cameraCrop: FloatRect?,
    val framingError: String? = null,
    val allowLowResolution: Boolean = false,
)

@androidx.annotation.OptIn(markerClass = [TransformExperimental::class])
@Composable
fun CaptureScreen(
    printerState: PrinterConnectionState,
    onCaptured: (CapturedPhoto) -> Unit,
    onPrinterSetup: () -> Unit,
    onChoosePhoto: () -> Unit,
    landscape: Boolean = false,
    asa: Boolean = false,
    asaPerson: Int? = null,
    onAsa: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var isCapturing by remember { mutableStateOf(false) }
    val fullFrame = landscape || asa
    val guideAspect = if (asa) if (asaPerson == null) 3f / 2f else 3f / 4f else 1f
    val guideFraction = if (asa) {
        if (asaPerson == null) CaptureGuideMapper.ASA_TOGETHER_FRACTION else CaptureGuideMapper.ASA_PERSON_FRACTION
    } else CaptureGuideMapper.SINGLE_FRACTION
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    DisposableEffect(hasPermission, lifecycleOwner, previewView) {
        val view = previewView
        var disposed = false
        var provider: ProcessCameraProvider? = null
        var boundPreview: Preview? = null
        fun bindPreview() {
            if (disposed || !hasPermission || view == null || !view.isAttachedToWindow ||
                view.width <= 0 || view.height <= 0 || !cameraProviderFuture.isDone) return
            val viewport = view.viewPort ?: return
            val rotation = view.display?.rotation ?: return
            try {
                val activeProvider = cameraProviderFuture.get().also { provider = it }
                boundPreview?.let { activeProvider.unbind(it, imageCapture) }
                // This portrait UI is the source of truth. CameraController's motion-sensor
                // auto-rotation can otherwise turn a sideways/flat-phone shot into a different
                // orientation from the still-portrait preview.
                imageCapture.targetRotation = rotation
                val preview = Preview.Builder().setTargetRotation(rotation).build()
                preview.setSurfaceProvider(view.surfaceProvider)
                val camera = activeProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA,
                    UseCaseGroup.Builder().setViewPort(viewport).addUseCase(preview).addUseCase(imageCapture).build())
                val taps = GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(event: MotionEvent) = true
                    override fun onSingleTapUp(event: MotionEvent): Boolean {
                        camera.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(
                            view.meteringPointFactory.createPoint(event.x, event.y)).build())
                        return true
                    }
                })
                val scaling = ScaleGestureDetector(view.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(detector: ScaleGestureDetector): Boolean {
                        camera.cameraInfo.zoomState.value?.let { zoom ->
                            camera.cameraControl.setZoomRatio((zoom.zoomRatio * detector.scaleFactor)
                                .coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio))
                        }
                        return true
                    }
                })
                view.setOnTouchListener { target, event ->
                    val scaleHandled = scaling.onTouchEvent(event)
                    val tapHandled = !scaling.isInProgress && taps.onTouchEvent(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP) target.performClick()
                    scaleHandled || tapHandled
                }
                boundPreview = preview
                errorMessage = null
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "The camera could not start. Reopen it and try again."
            }
        }
        val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (boundPreview == null || right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) bindPreview()
        }
        view?.addOnLayoutChangeListener(layoutListener)
        cameraProviderFuture.addListener({ if (!disposed) bindPreview() }, ContextCompat.getMainExecutor(context))
        view?.post { if (!disposed && boundPreview == null) bindPreview() }
        onDispose {
            disposed = true
            view?.removeOnLayoutChangeListener(layoutListener)
            view?.setOnTouchListener(null)
            boundPreview?.let { provider?.unbind(it, imageCapture) }
        }
    }

    BackHandler(enabled = isCapturing) { }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (hasPermission) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .aspectRatio(if (landscape) 7f / 5f else if (asa && asaPerson == null) 3f / 2f else 3f / 4f)
                    .then(if (fullFrame) Modifier.clipToBounds() else Modifier),
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { viewContext ->
                        PreviewView(viewContext).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            previewView = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!landscape) CaptureGuide(guideAspect, guideFraction, showEyes = !asa || asaPerson != null, modifier = Modifier.fillMaxSize())
            }
        } else {
            PermissionPrompt(onChoosePhoto = onChoosePhoto, onRequest = {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            })
        }

        if (hasPermission) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .background(Color.Black.copy(alpha = 0.54f))
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (landscape) Text("Landscape Photo", color = Color.White, style = MaterialTheme.typography.titleLarge)
                else if (asa) {
                    Text(if (asaPerson == null) "ASA · Together" else "ASA · Photo $asaPerson",
                        color = Color.White, style = MaterialTheme.typography.titleLarge)
                    Text(if (asaPerson == null) "Frame both people just above the chest." else "Frame one person just above the chest.",
                        color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("Single", "ASA").forEach { label ->
                        OutlinedButton(
                            onClick = { if (label == "ASA") onAsa?.invoke() },
                            enabled = !isCapturing,
                            modifier = Modifier.weight(1f).height(56.dp),
                            shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (label == "Single") Color.White else Color.Transparent,
                                contentColor = if (label == "Single") PineDark else Color.White,
                            ),
                        ) { Text(label) }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                errorMessage?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = it,
                            modifier = Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        errorMessage = null
                        val activePreview = previewView
                        val previewTransform = activePreview?.outputTransform
                        if (
                            activePreview == null ||
                            activePreview.width <= 0 ||
                            activePreview.height <= 0 ||
                            previewTransform == null ||
                            activePreview.previewStreamState.value != PreviewView.StreamState.STREAMING
                        ) {
                            errorMessage =
                                "The camera is still starting. Wait a moment, then tap Take Photo again."
                            return@Button
                        }
                        isCapturing = true
                        val previewSize = ImageSize(activePreview.width, activePreview.height)
                        val guide = CaptureGuideMapper.guide(previewSize, guideAspect, guideFraction)
                        val captureDir = File(context.cacheDir, "captures").apply { mkdirs() }
                        val photoFile = File(
                            captureDir,
                            "${if (landscape) "landscape-photo" else if (asa) "asa-photo" else "id-photo"}-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.jpg",
                        )
                        val metadata = ImageCapture.Metadata().apply {
                            setReversedHorizontal(false)
                        }
                        val options = ImageCapture.OutputFileOptions.Builder(photoFile)
                            .setMetadata(metadata)
                            .build()
                        try {
                            imageCapture.targetRotation = activePreview.display.rotation
                            imageCapture.takePicture(
                                options,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                        try {
                                            // Both use cases share the displayed viewport and rotation.
                                            // Saved JPEGs are cropped to it by CameraX; normalize
                                            // in upright coordinates rather than mixing raw buffer rotations.
                                            val mapping = if (landscape) null else runCatching {
                                                val savedSize = BitmapLoader.uprightSize(photoFile)
                                                if (asa) CaptureGuideMapper.mapFrame(previewSize, savedSize, guide)
                                                else CaptureGuideMapper.map(previewSize, savedSize, guide)
                                            }
                                            isCapturing = false
                                            onCaptured(
                                                CapturedPhoto(
                                                    file = photoFile,
                                                    cameraCrop = mapping?.getOrNull(),
                                                    framingError = mapping?.exceptionOrNull()?.message,
                                                ),
                                            )
                                        } catch (error: Exception) {
                                            photoFile.delete()
                                            isCapturing = false
                                            errorMessage = error.message
                                                ?: "The square guide could not be matched to the saved photo."
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        photoFile.delete()
                                        isCapturing = false
                                        errorMessage = exception.message ?: "The camera could not save the photo."
                                    }
                                },
                            )
                        } catch (error: Exception) {
                            photoFile.delete()
                            isCapturing = false
                            errorMessage = error.message ?: "The camera could not take the photo. Try again."
                        }
                    },
                    enabled = !isCapturing,
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = PineDark,
                    ),
                ) {
                    if (isCapturing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = Pine,
                        )
                    } else {
                        Text("Take Photo", fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = onChoosePhoto,
                    enabled = !isCapturing,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color.White),
                ) { Text("Open Photo") }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = printerState.message,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onPrinterSetup,
                    enabled = !isCapturing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.78f)),
                ) {
                    Text(if (fullFrame) "Back" else "Printer Setup", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CaptureGuide(aspect: Float, fraction: Float, showEyes: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val source = CaptureGuideMapper.guide(ImageSize(size.width.toInt(), size.height.toInt()), aspect, fraction)
        val guide = Rect(source.left, source.top, source.right, source.bottom)
        val shade = Color.Black.copy(alpha = 0.34f)
        drawRect(
            color = shade,
            size = androidx.compose.ui.geometry.Size(size.width, guide.top),
        )
        drawRect(
            color = shade,
            topLeft = Offset(0f, guide.bottom),
            size = androidx.compose.ui.geometry.Size(size.width, size.height - guide.bottom),
        )
        drawRect(
            color = shade,
            topLeft = Offset(0f, guide.top),
            size = androidx.compose.ui.geometry.Size(guide.left, guide.height),
        )
        drawRect(
            color = shade,
            topLeft = Offset(guide.right, guide.top),
            size = androidx.compose.ui.geometry.Size(size.width - guide.right, guide.height),
        )
        drawRect(
            color = Color.White.copy(alpha = 0.92f),
            topLeft = guide.topLeft,
            size = guide.size,
            style = Stroke(width = 4.dp.toPx()),
        )
        if (showEyes) {
            val eyeY = guide.top + guide.height * 0.40f
            drawLine(
            color = Color.White.copy(alpha = 0.65f),
            start = Offset(guide.left + guide.width * 0.18f, eyeY),
            end = Offset(guide.right - guide.width * 0.18f, eyeY),
            strokeWidth = 2.dp.toPx(),
            )
        }
    }
}

@Composable
private fun PermissionPrompt(onRequest: () -> Unit, onChoosePhoto: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Camera access is needed to take an ID photo.",
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRequest) { Text("Allow Camera") }
        OutlinedButton(onClick = onChoosePhoto,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) { Text("Open Photo") }
    }
}
