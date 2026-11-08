package com.idphoto.printing.core

import kotlin.math.abs
import kotlin.math.min

/** Maps the shared CameraX viewport into the upright JPEG, independent of sensor rotation. */
object CaptureGuideMapper {
    const val SINGLE_FRACTION = 0.72f
    const val ASA_TOGETHER_FRACTION = 0.9f
    const val ASA_PERSON_FRACTION = 0.65f

    /** Shared by the overlay and shutter, so both describe exactly the same source area. */
    fun guide(preview: ImageSize, aspect: Float = 1f, fraction: Float = SINGLE_FRACTION): FloatRect {
        require(preview.width > 0 && preview.height > 0)
        require(aspect.isFinite() && aspect > 0f && fraction.isFinite() && fraction > 0f && fraction <= 1f)
        val width = min(preview.width * fraction, preview.height * fraction * aspect)
        val height = width / aspect
        val left = (preview.width - width) / 2f
        val top = (preview.height - height) / 2f
        return FloatRect(left, top, left + width, top + height)
    }

    fun uprightSize(encoded: ImageSize, rotationDegrees: Int): ImageSize {
        require(encoded.width > 0 && encoded.height > 0)
        require(rotationDegrees in listOf(0, 90, 180, 270))
        return if (rotationDegrees == 90 || rotationDegrees == 270)
            ImageSize(encoded.height, encoded.width) else encoded
    }

    fun map(preview: ImageSize, upright: ImageSize, guide: FloatRect): FloatRect {
        require(abs(guide.width - guide.height) < 1f)
        val mapped = mapFrame(preview, upright, guide)
        val side = mapped.width
        return FloatRect(mapped.centerX - side / 2f, mapped.centerY - side / 2f,
            mapped.centerX + side / 2f, mapped.centerY + side / 2f)
    }

    /** ASA keeps its visible horizontal frame, or one portrait half, rather than the full camera image. */
    fun mapFrame(preview: ImageSize, upright: ImageSize, guide: FloatRect): FloatRect {
        require(preview.width > 0 && preview.height > 0 && upright.width > 0 && upright.height > 0)
        val sx = upright.width.toFloat() / preview.width
        val sy = upright.height.toFloat() / preview.height
        // Permit only pixel-rounding differences, never turn an aspect mismatch into a tighter crop.
        require(abs(sx / sy - 1f) < 0.005f) {
            "The camera preview and photo proportions differ. Reopen the camera and try again."
        }
        require(listOf(guide.left, guide.top, guide.right, guide.bottom).all { it.isFinite() })
        require(guide.width > 0f && guide.height > 0f)
        require(guide.left >= 0 && guide.top >= 0 && guide.right <= preview.width && guide.bottom <= preview.height)
        return FloatRect(guide.left * sx, guide.top * sy, guide.right * sx, guide.bottom * sy)
    }
}
