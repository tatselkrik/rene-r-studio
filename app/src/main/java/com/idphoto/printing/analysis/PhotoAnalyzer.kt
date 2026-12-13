package com.idphoto.printing.analysis

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.idphoto.printing.core.CropPlan
import com.idphoto.printing.core.CropPlanner
import com.idphoto.printing.core.FloatRect
import com.idphoto.printing.core.ImageSize
import com.idphoto.printing.core.ImagePoint
import com.idphoto.printing.core.FaceCropFit
import com.idphoto.printing.core.SheetCombination
import kotlinx.coroutines.CancellationException
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine

enum class CheckStatus {
    PASS,
    WARNING,
    FAIL,
}

enum class CheckKind(val label: String) {
    PERSON("One person"), EYES("Eyes detected"), OPEN("Eyes open"), HEAD("Head position"),
    FRAME("Framing"), SQUARE("Face inside square"), PASSPORT("Face inside passport crop"),
    RESOLUTION("Print resolution"), BLUR("Blur")
}

data class ReviewCheck(
    val kind: CheckKind,
    val status: CheckStatus,
    val detail: String,
)

data class PhotoReview(
    val imageSize: ImageSize,
    val cropPlan: CropPlan?,
    val checks: List<ReviewCheck>,
    val readyToPrint: Boolean,
    val failureMessage: String? = null,
    val passportFaceFits: Boolean = false,
    val allowLowResolution: Boolean = false,
) {
    fun readyFor(combination: SheetCombination): Boolean =
        readyToPrint && (combination.passportCount == 0 || passportFaceFits)
}

class PhotoAnalyzer : Closeable {
    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build(),
    )

    suspend fun analyze(bitmap: Bitmap, cameraSquare: FloatRect, allowLowResolution: Boolean = false): PhotoReview {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val faces = detector.processAwait(image).filter {
                val box = it.boundingBox
                FaceCropFit.intersects(cameraSquare, FloatRect(box.left.toFloat(), box.top.toFloat(),
                    box.right.toFloat(), box.bottom.toFloat()))
            }
            buildReview(image, faces, cameraSquare, allowLowResolution)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            PhotoReview(
                imageSize = ImageSize(0, 0),
                cropPlan = null,
                checks = emptyList(),
                readyToPrint = false,
                failureMessage = error.message ?: "The photo could not be analyzed.",
            )
        }
    }

    private fun buildReview(
        image: InputImage,
        faces: List<Face>,
        cameraSquare: FloatRect,
        allowLowResolution: Boolean,
    ): PhotoReview {
        val imageSize = ImageSize(image.width, image.height)
        val singleFace = faces.singleOrNull()
        val leftEye = singleFace?.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = singleFace?.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val cropPlan = CropPlanner.plan(imageSize, cameraSquare)

        val exactlyOneFace = faces.size == 1
        val eyesFound = leftEye != null && rightEye != null
        val poseAcceptable = singleFace != null &&
            abs(singleFace.headEulerAngleX) <= 12f &&
            abs(singleFace.headEulerAngleY) <= 12f &&
            abs(singleFace.headEulerAngleZ) <= 8f
        val eyesOpen = singleFace?.let(::eyesAppearOpen) ?: false
        val framingReliable = cropPlan.framingReliable
        val resolutionSufficient = cropPlan.resolutionSufficient
        val faceBounds = singleFace?.boundingBox?.let {
            FloatRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
        }
        val leftPoint = leftEye?.let { ImagePoint(it.x, it.y) }
        val rightPoint = rightEye?.let { ImagePoint(it.x, it.y) }
        val squareFaceFits = FaceCropFit.fits(cropPlan.square, faceBounds, leftPoint, rightPoint)
        val passportFaceFits = FaceCropFit.fits(cropPlan.passport, faceBounds, leftPoint, rightPoint)

        val checks = listOf(
            ReviewCheck(
                kind = CheckKind.PERSON,
                status = passFail(exactlyOneFace),
                detail = when (faces.size) {
                    0 -> "No face found. Reframe or choose a clearer photo with the face inside the square."
                    1 -> "Exactly one face detected."
                    else -> "${faces.size} faces found. Only one person is allowed."
                },
            ),
            ReviewCheck(
                kind = CheckKind.EYES,
                status = passFail(eyesFound),
                detail = if (eyesFound) {
                    "Both eye landmarks are clearly visible."
                } else {
                    "Both eyes must be clearly visible."
                },
            ),
            ReviewCheck(
                kind = CheckKind.OPEN,
                status = passFail(eyesOpen),
                detail = if (eyesOpen) {
                    "No obvious closed-eye result."
                } else {
                    "One or both eyes may be closed or obscured."
                },
            ),
            ReviewCheck(
                kind = CheckKind.HEAD,
                status = passFail(poseAcceptable),
                detail = if (poseAcceptable) {
                    "Head angle is within the accepted limit."
                } else {
                    "Face the camera directly and keep the head level."
                },
            ),
            ReviewCheck(
                kind = CheckKind.FRAME,
                status = passFail(framingReliable),
                detail = if (framingReliable) {
                    "The 2×2 crop matches the selected square. The 35×45 crop trims only left and right."
                } else {
                    "The photo did not contain the complete square. Reframe or retake."
                },
            ),
            ReviewCheck(
                kind = CheckKind.SQUARE,
                status = passFail(squareFaceFits),
                detail = if (squareFaceFits) {
                    "The detected face and both eyes fit inside the square crop."
                } else {
                    "The face is outside or clipped by the square. Reframe with the person centered."
                },
            ),
            ReviewCheck(
                kind = CheckKind.PASSPORT,
                status = passFail(passportFaceFits),
                detail = if (passportFaceFits) {
                    "The detected face and both eyes fit inside the narrower passport crop."
                } else {
                    "Reframe with the person centered for passport photos, or choose a square-only layout."
                },
            ),
            ReviewCheck(
                kind = CheckKind.RESOLUTION,
                status = if (resolutionSufficient) CheckStatus.PASS else if (allowLowResolution) CheckStatus.WARNING else CheckStatus.FAIL,
                detail = if (resolutionSufficient) {
                    "Both guide-based crops have at least 300 dpi source pixels."
                } else {
                    if (allowLowResolution) "Low resolution: prints may look softer. You can still use this crop."
                    else "The usable crop is too small for the 2×2 print."
                },
            ),
            ReviewCheck(
                kind = CheckKind.BLUR,
                status = CheckStatus.FAIL,
                detail = "Sharpness is checked from the full-resolution crop.",
            ),
        )

        return PhotoReview(
            imageSize = imageSize,
            cropPlan = cropPlan,
            checks = checks,
            readyToPrint = exactlyOneFace && eyesFound && eyesOpen && poseAcceptable &&
                framingReliable && (resolutionSufficient || allowLowResolution) && squareFaceFits,
            passportFaceFits = passportFaceFits,
            allowLowResolution = allowLowResolution,
        )
    }

    private fun eyesAppearOpen(face: Face): Boolean {
        val left = face.leftEyeOpenProbability
        val right = face.rightEyeOpenProbability
        return left != null && right != null && left >= 0.5f && right >= 0.5f
    }

    override fun close() {
        detector.close()
    }

    private fun passFail(value: Boolean): CheckStatus =
        if (value) CheckStatus.PASS else CheckStatus.FAIL
}

private suspend fun FaceDetector.processAwait(image: InputImage): List<Face> =
    suspendCancellableCoroutine { continuation ->
        process(image)
            .addOnSuccessListener { faces ->
                if (continuation.isActive) continuation.resume(faces)
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }
