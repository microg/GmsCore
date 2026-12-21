/**
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.vision.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.PointF
import android.graphics.Rect
import android.media.Image
import android.util.Log
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.face.aidls.ContourParcel
import com.google.mlkit.vision.face.aidls.FaceParcel
import com.google.mlkit.vision.face.aidls.LandmarkParcel
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import kotlin.math.hypot
import kotlin.math.roundToInt

const val TAG = "FaceDetection"

class FaceDetectorHelper(context: Context) {

    private var faceDetectorYN: FaceDetectorYN? = null
    private var inputSize = Size(320.0, 320.0)

    init {
        try {
            val buffer: ByteArray
            context.assets.open("face_detection_yunet_2023mar.onnx").use {
                val size = it.available()
                buffer = ByteArray(size)
                it.read(buffer)
            }
            faceDetectorYN = FaceDetectorYN.create("onnx", MatOfByte(*buffer), MatOfByte(), inputSize, 0.7f, 0.3f, 5000)
        } catch (e: Exception) {
            throw RuntimeException("faceDetectorYN initialization failed")
        }
    }

    fun detectFaces(bitmap: Bitmap, rotation: Int): List<FaceParcel> {
        Log.d(TAG, "detectFaces: source is bitmap")
        val rootMat = bitmapToMat(bitmap) ?: return emptyList()
        return try {
            processMat(rootMat, rotation)
        } finally {
            rootMat.release()
        }
    }

    fun detectFaces(nv21ByteArray: ByteArray, width: Int, height: Int, rotation: Int): List<FaceParcel> {
        Log.d(TAG, "detectFaces: source is nv21Buffer")
        val rootMat = nv21ToMat(nv21ByteArray, width, height) ?: return emptyList()
        return try {
            processMat(rootMat, rotation)
        } finally {
            rootMat.release()
        }
    }

    fun detectFaces(image: Image, rotation: Int): List<FaceParcel> {
        Log.d(TAG, "detectFaces: source is image")
        val rootMat = imageToMat(image) ?: return emptyList()
        return try {
            processMat(rootMat, rotation)
        } finally {
            rootMat.release()
        }
    }

    fun release() {
        try {
            faceDetectorYN = null
        } catch (e: Exception) {
            Log.d(TAG, "release failed", e)
        }
    }

    private fun processMat(mat: Mat, rotation: Int): List<FaceParcel> {
        val faceDetector = faceDetectorYN ?: return emptyList()
        if (mat.cols() <= 0 || mat.rows() <= 0) return emptyList()
        val facesMat = Mat()
        val detectMat = Mat()
        val result = Mat()
        try {
            val degree = degree(rotation)
            when (degree) {
                2 -> Core.rotate(mat, facesMat, Core.ROTATE_90_COUNTERCLOCKWISE)
                3 -> Core.rotate(mat, facesMat, Core.ROTATE_180)
                4 -> Core.rotate(mat, facesMat, Core.ROTATE_90_CLOCKWISE)
                else -> mat.copyTo(facesMat)
            }
            val srcW = facesMat.cols()
            val srcH = facesMat.rows()
            val maxDim = maxOf(srcW, srcH)
            val scale = if (maxDim > 640) 640.0 / maxDim else 1.0
            val targetW = maxOf(32, ((srcW * scale / 32.0).roundToInt()) * 32)
            val targetH = maxOf(32, ((srcH * scale / 32.0).roundToInt()) * 32)
            val target = Size(targetW.toDouble(), targetH.toDouble())
            if (targetW != srcW || targetH != srcH) {
                Imgproc.resize(facesMat, detectMat, target, 0.0, 0.0, Imgproc.INTER_AREA)
            } else {
                facesMat.copyTo(detectMat)
            }
            if (inputSize != target) {
                inputSize = target
                faceDetector.inputSize = target
            }
            val status = faceDetector.detect(detectMat, result)
            Log.d(TAG, "processMat: detect: $status facesMat: ${result.size()}")
            return parseDetections(result, detectMat.cols(), detectMat.rows(), srcW, srcH)
        } catch (e: Exception) {
            Log.w(TAG, "processMat: failed", e)
            return emptyList()
        } finally {
            facesMat.release()
            detectMat.release()
            result.release()
        }
    }

    /**
     * faces: detection results stored in a 2D cv::Mat of shape [num_faces, 15]
     * 0-1: x, y of bbox top left corner
     * 2-3: width, height of bbox
     * 4-5: x, y of right eye (blue point in the example image)
     * 6-7: x, y of left eye (red point in the example image)
     * 8-9: x, y of nose tip (green point in the example image)
     * 10-11: x, y of right corner of mouth (pink point in the example image)
     * 12-13: x, y of left corner of mouth (yellow point in the example image)
     * 14: face score
     */
    private fun parseDetections(
        detections: Mat,
        detectWidth: Int,
        detectHeight: Int,
        frameWidth: Int = detectWidth,
        frameHeight: Int = detectHeight,
    ): List<FaceParcel> {
        val faces = mutableListOf<FaceParcel>()
        if (detections.rows() <= 0 || detections.cols() < 15) {
            Log.d(TAG, "parseDetections: faces->0")
            return faces
        }
        val scaleX = frameWidth.toFloat() / detectWidth
        val scaleY = frameHeight.toFloat() / detectHeight
        val faceData = FloatArray(detections.cols() * detections.channels())
        for (i in 0 until detections.rows()) {
            detections.get(i, 0, faceData)
            val confidence = faceData[14]
            val boundingBox = Rect(
                (faceData[0] * scaleX).toInt(),
                (faceData[1] * scaleY).toInt(),
                ((faceData[0] + faceData[2]) * scaleX).toInt(),
                ((faceData[1] + faceData[3]) * scaleY).toInt(),
            )
            boundingBox.left = boundingBox.left.coerceIn(0, frameWidth)
            boundingBox.top = boundingBox.top.coerceIn(0, frameHeight)
            boundingBox.right = boundingBox.right.coerceIn(boundingBox.left, frameWidth)
            boundingBox.bottom = boundingBox.bottom.coerceIn(boundingBox.top, frameHeight)

            val rawLeftEye = PointF(faceData[4], faceData[5])
            val rawRightEye = PointF(faceData[6], faceData[7])
            val rawMouthLeft = PointF(faceData[10], faceData[11])
            val rawMouthRight = PointF(faceData[12], faceData[13])
            val smilingProbability = (distance(rawMouthLeft, rawMouthRight) / 100f).coerceIn(0f, 1f)
            val leftEyeOpenProbability = (distance(rawRightEye, rawMouthRight) / 50f).coerceIn(0f, 1f)
            val rightEyeOpenProbability = (distance(rawLeftEye, rawMouthLeft) / 50f).coerceIn(0f, 1f)

            val leftEyeMark = LandmarkParcel(FaceLandmark.LEFT_EYE, PointF(faceData[4] * scaleX, faceData[5] * scaleY))
            val mouthLeftMark = LandmarkParcel(FaceLandmark.MOUTH_LEFT, PointF(faceData[10] * scaleX, faceData[11] * scaleY))
            val noseBaseMark = LandmarkParcel(FaceLandmark.NOSE_BASE, PointF(faceData[8] * scaleX, faceData[9] * scaleY))
            val rightEyeMark = LandmarkParcel(FaceLandmark.RIGHT_EYE, PointF(faceData[6] * scaleX, faceData[7] * scaleY))
            val mouthRightMark = LandmarkParcel(FaceLandmark.MOUTH_RIGHT, PointF(faceData[12] * scaleX, faceData[13] * scaleY))

            // These are calculated for better compatibility, the model doesn't actually provide proper values here
            val mouthBottomMark = LandmarkParcel(FaceLandmark.MOUTH_BOTTOM, calculateMidPoint(mouthLeftMark, mouthRightMark))
            val leftCheekMark = LandmarkParcel(FaceLandmark.LEFT_CHEEK, calculateMidPoint(leftEyeMark, mouthLeftMark))
            val leftEarMark = LandmarkParcel(FaceLandmark.LEFT_EAR, PointF(boundingBox.right.toFloat(), noseBaseMark.position.y))
            val rightCheekMark = LandmarkParcel(FaceLandmark.RIGHT_CHEEK, calculateMidPoint(rightEyeMark, mouthRightMark))
            val rightEarMark = LandmarkParcel(FaceLandmark.RIGHT_EAR, PointF(boundingBox.left.toFloat(), noseBaseMark.position.y))

            val faceContour = ContourParcel(FaceContour.FACE, arrayListOf(
                PointF(boundingBox.left.toFloat(), boundingBox.top.toFloat()),
                PointF(boundingBox.left.toFloat(), boundingBox.bottom.toFloat()),
                PointF(boundingBox.right.toFloat(), boundingBox.bottom.toFloat()),
                PointF(boundingBox.right.toFloat(), boundingBox.top.toFloat()),
            ))
            val leftEyebrowTopContour = ContourParcel(FaceContour.LEFT_EYEBROW_TOP, arrayListOf(leftEyeMark.position))
            val leftEyebrowBottomContour = ContourParcel(FaceContour.LEFT_EYEBROW_BOTTOM, arrayListOf(leftEyeMark.position))
            val rightEyebrowTopContour = ContourParcel(FaceContour.RIGHT_EYEBROW_TOP, arrayListOf(rightEyeMark.position))
            val rightEyebrowBottomContour = ContourParcel(FaceContour.RIGHT_EYEBROW_BOTTOM, arrayListOf(rightEyeMark.position))
            val leftEyeContour = ContourParcel(FaceContour.LEFT_EYE, arrayListOf(leftEyeMark.position))
            val rightEyeContour = ContourParcel(FaceContour.RIGHT_EYE, arrayListOf(rightEyeMark.position))
            val upperLipTopContour = ContourParcel(FaceContour.UPPER_LIP_TOP, arrayListOf(mouthLeftMark.position, mouthBottomMark.position, mouthRightMark.position, mouthBottomMark.position))
            val upperLipBottomContour = ContourParcel(FaceContour.UPPER_LIP_BOTTOM, arrayListOf(mouthLeftMark.position, mouthBottomMark.position, mouthRightMark.position, mouthBottomMark.position))
            val lowerLipTopContour = ContourParcel(FaceContour.LOWER_LIP_TOP, arrayListOf(mouthLeftMark.position, mouthBottomMark.position, mouthRightMark.position, mouthBottomMark.position))
            val lowerLipBottomContour = ContourParcel(FaceContour.LOWER_LIP_BOTTOM, arrayListOf(mouthLeftMark.position, mouthBottomMark.position, mouthRightMark.position, mouthBottomMark.position))
            val noseBridgeContour = ContourParcel(FaceContour.NOSE_BRIDGE, arrayListOf(noseBaseMark.position))
            val noseBottomContour = ContourParcel(FaceContour.NOSE_BOTTOM, arrayListOf(noseBaseMark.position))
            val leftCheekContour = ContourParcel(FaceContour.LEFT_CHEEK, arrayListOf(leftCheekMark.position))
            val rightCheekContour = ContourParcel(FaceContour.RIGHT_CHEEK, arrayListOf(rightCheekMark.position))

            faces.add(FaceParcel(
                i,
                boundingBox,
                0f,
                0f,
                0f,
                leftEyeOpenProbability,
                rightEyeOpenProbability,
                smilingProbability,
                confidence,
                arrayListOf(mouthBottomMark, leftCheekMark, leftEarMark, leftEyeMark, mouthLeftMark, noseBaseMark, rightCheekMark, rightEarMark, rightEyeMark, mouthRightMark),
                arrayListOf(faceContour, leftEyebrowTopContour, leftEyebrowBottomContour, rightEyebrowTopContour, rightEyebrowBottomContour, leftEyeContour, rightEyeContour, upperLipTopContour, upperLipBottomContour, lowerLipTopContour, lowerLipBottomContour, noseBridgeContour, noseBottomContour, leftCheekContour, rightCheekContour)
            ))
        }
        Log.d(TAG, "parseDetections: faces->${faces.size}")
        return faces
    }

    private fun distance(a: PointF, b: PointF): Float =
        hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()

    private fun calculateMidPoint(eye: LandmarkParcel, mouth: LandmarkParcel): PointF {
        return PointF((eye.position.x + mouth.position.x) / 2, (eye.position.y + mouth.position.y) / 2)
    }

    private fun yuv420ToMat(image: Image): Mat? {
        return try {
            val width = image.width
            val height = image.height
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer
            val yRowStride = yPlane.rowStride
            val uRowStride = uPlane.rowStride
            val vRowStride = vPlane.rowStride
            val yPixelStride = yPlane.pixelStride
            val uPixelStride = uPlane.pixelStride
            val vPixelStride = vPlane.pixelStride
            // Build a tightly packed NV21 image respecting rowStride/pixelStride. Absolute
            // reads leave the caller's plane buffers untouched (the app may read the same
            // frame again after detection).
            val nv21 = ByteArray(width * height * 3 / 2)
            var offset = 0
            for (row in 0 until height) {
                val rowStart = row * yRowStride
                if (yPixelStride == 1) {
                    for (col in 0 until width) nv21[offset++] = yBuffer.get(rowStart + col)
                } else {
                    for (col in 0 until width) nv21[offset++] = yBuffer.get(rowStart + col * yPixelStride)
                }
            }
            val uvHeight = height / 2
            val uvWidth = width / 2
            for (row in 0 until uvHeight) {
                val uRowStart = row * uRowStride
                val vRowStart = row * vRowStride
                for (col in 0 until uvWidth) {
                    nv21[offset++] = vBuffer.get(vRowStart + col * vPixelStride)
                    nv21[offset++] = uBuffer.get(uRowStart + col * uPixelStride)
                }
            }
            nv21ToMat(nv21, width, height)
        } catch (e: Exception) {
            Log.w(TAG, "yuv420ToMat: failed", e)
            null
        }
    }

    private fun bitmapToMat(bitmap: Bitmap): Mat? {
        try {
            val mat = Mat(bitmap.height, bitmap.width, CvType.CV_8UC4)
            Utils.bitmapToMat(bitmap, mat)
            Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGBA2BGR)
            return mat
        } catch (e: Exception) {
            Log.w(TAG, "bitmapToMat: failed", e)
            return null
        }
    }

    private fun imageToMat(image: Image): Mat? {
        return when (image.format) {
            ImageFormat.JPEG -> {
                val buffer = image.planes[0].buffer
                val position = buffer.position()
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                buffer.position(position)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                bitmap?.let { bitmapToMat(it) }
            }

            ImageFormat.YUV_420_888 -> {
                yuv420ToMat(image)
            }

            else -> {
                null
            }
        }
    }

    private fun nv21ToMat(nv21ByteArray: ByteArray, width: Int, height: Int): Mat? {
        return try {
            val yuv = Mat(height + height / 2, width, CvType.CV_8UC1)
            yuv.put(0, 0, nv21ByteArray)
            val bgr = Mat()
            Imgproc.cvtColor(yuv, bgr, Imgproc.COLOR_YUV2BGR_NV21)
            yuv.release()
            bgr
        } catch (e: Exception) {
            Log.w(TAG, "nv21ToMat: failed", e)
            null
        }
    }

    private fun degree(rotation: Int): Int {
        if (rotation == 0) return 1
        if (rotation == 1) return 4
        if (rotation == 2) return 3
        if (rotation == 3) return 2
        return 1
    }

}

