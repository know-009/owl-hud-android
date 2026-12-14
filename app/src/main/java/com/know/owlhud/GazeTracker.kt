package com.know.owlhud

import android.content.Context
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors

/**
 * 전면 카메라 + ML Kit 얼굴 인식으로 사용자 얼굴 중심을 추적한다.
 * 배터리·발열을 위해 초당 약 7프레임으로 제한하고, 카메라가 없거나 권한이 없으면 조용히 포기한다.
 */
class GazeTracker(
    private val context: Context,
    private val onGaze: (x: Float, y: Float, facePresent: Boolean) -> Unit
) {

    private val executor = Executors.newSingleThreadExecutor()
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.12f)
            .build()
    )

    @Volatile
    private var active = false
    private var provider: ProcessCameraProvider? = null
    private var lastProcessAt = 0L
    private var lastFaceAt = 0L

    val isCameraRunning: Boolean get() = active

    fun start(owner: LifecycleOwner) {
        if (active) return
        active = true
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val bound = runCatching {
                val p = future.get()
                provider = p
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(Size(480, 360))
                    .build()
                analysis.setAnalyzer(executor, FaceAnalyzer())
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                true
            }.getOrElse { false }
            if (!bound) {
                active = false
                onGaze(0f, 0f, false)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        active = false
        runCatching { provider?.unbindAll() }
        onGaze(0f, 0f, false)
    }

    fun release() {
        stop()
        runCatching { detector.close() }
        runCatching { executor.shutdown() }
    }

    private inner class FaceAnalyzer : ImageAnalysis.Analyzer {
        override fun analyze(image: ImageProxy) {
            val media = image.image
            if (media == null || !active) {
                image.close()
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastProcessAt < 140L) {   // ~7fps
                image.close()
                return
            }
            lastProcessAt = now

            val rotation = image.imageInfo.rotationDegrees
            val input = try {
                InputImage.fromMediaImage(media, rotation)
            } catch (t: Throwable) {
                image.close()
                return
            }

            detector.process(input)
                .addOnSuccessListener { faces ->
                    val face = faces.maxByOrNull {
                        it.boundingBox.width().toLong() * it.boundingBox.height().toLong()
                    }
                    if (face != null) {
                        // 회전이 90/270이면 가로·세로가 바뀐 좌표계로 온다.
                        val uprightW = if (rotation == 90 || rotation == 270) image.height.toFloat() else image.width.toFloat()
                        val uprightH = if (rotation == 90 || rotation == 270) image.width.toFloat() else image.height.toFloat()
                        val nx = (face.boundingBox.centerX() / uprightW) * 2f - 1f
                        val ny = (face.boundingBox.centerY() / uprightH) * 2f - 1f
                        lastFaceAt = SystemClock.elapsedRealtime()
                        // 전면 카메라는 좌우가 뒤집혀 들어오므로 사용자 기준으로 되돌린다.
                        onGaze((-nx).coerceIn(-1f, 1f), (ny * 0.85f).coerceIn(-1f, 1f), true)
                    } else {
                        val since = SystemClock.elapsedRealtime() - lastFaceAt
                        onGaze(0f, 0f, since < 1200L)
                    }
                }
                .addOnFailureListener { /* 한 프레임 실패는 무시 */ }
                .addOnCompleteListener { runCatching { image.close() } }
        }
    }
}
