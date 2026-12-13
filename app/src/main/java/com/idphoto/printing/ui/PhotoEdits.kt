package com.idphoto.printing.ui

import android.graphics.Bitmap
import androidx.compose.runtime.*
import com.idphoto.printing.core.FloatRect
import com.idphoto.printing.core.ImageSize
import com.idphoto.printing.image.PhotoAdjustmentProcessor
import com.idphoto.printing.image.PhotoAdjustments
import kotlinx.coroutines.*

internal data class PhotoEdits(val bitmap: Bitmap?, val settings: PhotoAdjustments,
    val ready: Boolean, val error: String?)

@Composable
internal fun rememberPhotoEdits(sourceBitmap: Bitmap?, adjustments: PhotoAdjustments, auto: Boolean): PhotoEdits {
    var effective by remember { mutableStateOf(PhotoAdjustments.NEUTRAL) }
    var edited by remember { mutableStateOf<Bitmap?>(null) }
    var appliedSource by remember { mutableStateOf<Bitmap?>(null) }
    var appliedSettings by remember { mutableStateOf<PhotoAdjustments?>(null) }
    var appliedAuto by remember { mutableStateOf(false) }
    var adjustmentError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sourceBitmap, adjustments, auto) {
        if (sourceBitmap == null) {
            appliedSource = null
            edited = null
            return@LaunchedEffect
        }
        val source = sourceBitmap
        adjustmentError = null
        val manual = adjustments
        val automatic = auto
        try {
            if (automatic || manual != PhotoAdjustments.NEUTRAL) delay(80)
            val result = withContext(Dispatchers.Default) {
                val settings = if (automatic) PhotoAdjustmentProcessor.automatic(source,
                    FloatRect(0f, 0f, source.width.toFloat(), source.height.toFloat()), ImageSize(source.width, source.height)) else manual
                PhotoAdjustmentProcessor.apply(source, settings) to settings
            }
            edited = result.first
            effective = result.second
            appliedSource = source
            appliedSettings = manual
            appliedAuto = automatic
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { adjustmentError = "Adjustments could not be applied. Switch Auto on and off to reset." }
    }

    val ready = sourceBitmap != null && appliedSource === sourceBitmap &&
        appliedSettings == adjustments && appliedAuto == auto
    return PhotoEdits(if (appliedSource === sourceBitmap) edited else sourceBitmap, effective, ready, adjustmentError)
}
