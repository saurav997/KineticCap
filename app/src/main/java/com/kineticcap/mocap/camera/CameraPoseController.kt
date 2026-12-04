package com.kineticcap.mocap.camera

import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.ZoomState
import androidx.lifecycle.Observer
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.kineticcap.mocap.domain.model.CaptureQuality
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.sin

data class CameraHardwareIntrinsics(
    val focalLengthMm: Float = 4.25f,
    val sensorWidthMm: Float = 5.6f,
    val sensorHeightMm: Float = 4.2f,
    val sensorOrientationDeg: Int = 90,
    val isFrontFacing: Boolean = false
)

/**
 * Pure math helper mapping normalized `[0..1]` upright image coordinates onto view canvas pixels
 * AND computing the exact matching `FILL_CENTER` center-crop affine transform across all 4 display
 * rotations (`0°/90°/180°/270°`) and phone/tablet sensor mountings (`0°/90°/180°/270°`).
 */
object ViewportCoordinateMapper {
    data class MappedPoint(val xPx: Float, val yPx: Float)

    data class TextureViewTransformSpec(
        val preScaleX: Float,
        val preScaleY: Float,
        val postRotateDeg: Float,
        val centerX: Float,
        val centerY: Float,
        val uprightWidth: Int,
        val uprightHeight: Int
    ) {
        fun transformNaturalBufferPoint(u0: Float, v0: Float, viewWidth: Float, viewHeight: Float): MappedPoint {
            val x0 = u0 * viewWidth
            val y0 = v0 * viewHeight
            val sx = (x0 - centerX) * preScaleX
            val sy = (y0 - centerY) * preScaleY
            val rad = Math.toRadians(postRotateDeg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val rx = sx * c - sy * s
            val ry = sx * s + sy * c
            return MappedPoint(centerX + rx, centerY + ry)
        }
    }

    fun computeUprightDimensions(
        rawSensorWidth: Int,
        rawSensorHeight: Int,
        sensorOrientationDeg: Int,
        displayRotationDeg: Int,
        isFrontFacing: Boolean
    ): Pair<Int, Int> {
        val rot = computeUprightRotationDegrees(sensorOrientationDeg, displayRotationDeg, isFrontFacing)
        return if (rot == 90 || rot == 270) {
            rawSensorHeight to rawSensorWidth
        } else {
            rawSensorWidth to rawSensorHeight
        }
    }

    fun computeUprightRotationDegrees(
        sensorOrientationDeg: Int,
        displayRotationDeg: Int,
        isFrontFacing: Boolean
    ): Int {
        val normDisp = ((displayRotationDeg % 360) + 360) % 360
        val normSens = ((sensorOrientationDeg % 360) + 360) % 360
        return if (isFrontFacing) {
            (normSens + normDisp) % 360
        } else {
            (normSens - normDisp + 360) % 360
        }
    }

    fun computeTextureViewTransform(
        rawBufferWidth: Int,
        rawBufferHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        sensorOrientationDeg: Int,
        displayRotationDeg: Int,
        isFrontFacing: Boolean = false
    ): TextureViewTransformSpec {
        val (uprightW, uprightH) = computeUprightDimensions(
            rawBufferWidth,
            rawBufferHeight,
            sensorOrientationDeg,
            displayRotationDeg,
            isFrontFacing
        )
        val safeViewW = viewWidth.coerceAtLeast(1f)
        val safeViewH = viewHeight.coerceAtLeast(1f)
        val centerX = safeViewW * 0.5f
        val centerY = safeViewH * 0.5f

        val fillScale = maxOf(
            safeViewW / uprightW.coerceAtLeast(1).toFloat(),
            safeViewH / uprightH.coerceAtLeast(1).toFloat()
        )
        val targetW = uprightW * fillScale
        val targetH = uprightH * fillScale

        val normDisp = ((displayRotationDeg % 360) + 360) % 360
        return when (normDisp) {
            90 -> TextureViewTransformSpec(
                preScaleX = targetH / safeViewW,
                preScaleY = targetW / safeViewH,
                postRotateDeg = -90f,
                centerX = centerX,
                centerY = centerY,
                uprightWidth = uprightW,
                uprightHeight = uprightH
            )
            270 -> TextureViewTransformSpec(
                preScaleX = targetH / safeViewW,
                preScaleY = targetW / safeViewH,
                postRotateDeg = 90f,
                centerX = centerX,
                centerY = centerY,
                uprightWidth = uprightW,
                uprightHeight = uprightH
            )
            180 -> TextureViewTransformSpec(
                preScaleX = targetW / safeViewW,
                preScaleY = targetH / safeViewH,
                postRotateDeg = 180f,
                centerX = centerX,
                centerY = centerY,
                uprightWidth = uprightW,
                uprightHeight = uprightH
            )
            else -> TextureViewTransformSpec(
                preScaleX = targetW / safeViewW,
                preScaleY = targetH / safeViewH,
                postRotateDeg = 0f,
                centerX = centerX,
                centerY = centerY,
                uprightWidth = uprightW,
                uprightHeight = uprightH
            )
        }
    }

    fun mapNormalizedToCanvas(
        normX: Float,
        normY: Float,
        frameWidth: Int,
        frameHeight: Int,
        canvasWidth: Float,
        canvasHeight: Float,
        mirrorHorizontally: Boolean = false
    ): MappedPoint {
        if (canvasWidth <= 1f || canvasHeight <= 1f || frameWidth <= 0 || frameHeight <= 0) {
            return MappedPoint(0f, 0f)
        }
        val effectiveNormX = if (mirrorHorizontally) 1f - normX else normX
        val scale = maxOf(canvasWidth / frameWidth.toFloat(), canvasHeight / frameHeight.toFloat())
        val scaledW = frameWidth * scale
        val scaledH = frameHeight * scale
        val offsetX = (canvasWidth - scaledW) * 0.5f
        val offsetY = (canvasHeight - scaledH) * 0.5f

        return MappedPoint(
            xPx = offsetX + effectiveNormX * scaledW,
            yPx = offsetY + normY * scaledH
        )
    }
}

/**
 * Low-latency Jetpack CameraX + `Camera2Interop` capture & pose analysis controller:
 * - `ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST` zero-backlog ring buffer
 * - Native NEON/libyuv `OUTPUT_IMAGE_FORMAT_RGBA_8888` with `setOutputImageRotationEnabled(true)`
 * - Locked `[30, 30]` AE target FPS range via `Camera2Interop` to suppress motion blur
 * - Hardware focal-length & physical sensor dimension extraction via `Camera2CameraInfo`
 * - One native copy per frame into a reused ARGB_8888 bitmap, preserving true Left/Right chirality
 * - [shouldAnalyze] lets the thermal guard drop a frame before any pixel is copied
 */
class CameraPoseController(
    private val context: Context,
    private val onIntrinsicsAvailable: (CameraHardwareIntrinsics) -> Unit,
    private val onZoomChanged: (CameraZoom) -> Unit,
    private val shouldAnalyze: () -> Boolean = { true },
    /** The frame bitmap is reused for the next frame; consumers must finish with it before returning. */
    private val onFrameAvailable: (frame: Bitmap, timestampMs: Long, isMirrored: Boolean) -> Unit
) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var boundCamera: Camera? = null
    private var analysisExecutor: ExecutorService? = null
    private val zoomObserver = Observer<ZoomState> { state ->
        onZoomChanged(
            CameraZoom(
                ratio = state.zoomRatio,
                minRatio = state.minZoomRatio,
                maxRatio = state.maxZoomRatio,
                linear = state.linearZoom
            )
        )
    }

    private var frameBitmap: Bitmap? = null
    private var packedRows: ByteBuffer? = null
    private val bindGeneration = AtomicLong(0L)
    @Volatile
    private var isFrontSensor: Boolean = false

    @OptIn(ExperimentalCamera2Interop::class)
    fun start(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        quality: CaptureQuality,
        frontCamera: Boolean
    ) {
        stop()
        val token = bindGeneration.incrementAndGet()

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (bindGeneration.get() != token) {
                return@addListener
            }

            val provider = runCatching { providerFuture.get() }.getOrElse { err ->
                Log.e(TAG, "Failed to obtain ProcessCameraProvider", err)
                return@addListener
            }
            cameraProvider = provider
            runCatching { provider.unbindAll() }

            val primaryDefault = if (frontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            val secondaryDefault = if (frontCamera) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else {
                CameraSelector.DEFAULT_FRONT_CAMERA
            }

            val candidateSelectors = listOf(
                "widest" to widestFacingSelector(frontCamera),
                "primaryDefault" to primaryDefault,
                "secondaryDefault" to secondaryDefault
            ).filter { (_, sel) ->
                runCatching { provider.hasCamera(sel) }.getOrDefault(false)
            }

            if (candidateSelectors.isEmpty()) {
                Log.e(TAG, "No usable cameras reported by ProcessCameraProvider (requested front=$frontCamera)")
                return@addListener
            }

            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "KineticCap-CameraXInfer").apply { priority = Thread.NORM_PRIORITY + 1 }
            }
            analysisExecutor = executor

            val aspectStrategy = if (quality == CaptureQuality.FAST_480P) {
                AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            } else {
                AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            }

            val previewResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(aspectStrategy)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(quality.width, quality.height),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()

            val analysisTargetW = minOf(quality.width, 640)
            val analysisTargetH = if (quality == CaptureQuality.FAST_480P) 480 else 360
            val analysisResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(aspectStrategy)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(analysisTargetW, analysisTargetH),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()

            var bound: Camera? = null
            var boundLabel = ""

            for ((selectorLabel, selector) in candidateSelectors) {
                if (bound != null) break
                val matchedInfo = runCatching {
                    selector.filter(provider.availableCameraInfos).firstOrNull()
                }.getOrNull()

                // Tier 1: tuned resolution + hardware-validated AF/FPS interop
                bound = runCatching {
                    provider.unbindAll()
                    val previewBuilder = Preview.Builder()
                        .setResolutionSelector(previewResSelector)
                    applyValidatedCamera2Options(previewBuilder, matchedInfo, quality.targetFps)
                    val preview = previewBuilder.build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(analysisResSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setOutputImageRotationEnabled(true)
                        .build()
                        .also { attachAnalyzer(it, executor) }

                    provider.bindToLifecycle(lifecycleOwner, selector, preview, imageAnalysis)
                }.onSuccess {
                    boundLabel = "$selectorLabel/tier1"
                }.onFailure { err ->
                    Log.w(TAG, "Camera bind failed on $selectorLabel/tier1 (front=$frontCamera): ${err.message}", err)
                }.getOrNull()

                if (bound != null) break

                // Tier 2: default CameraX resolution selectors (guaranteed LIMITED surface compatibility)
                bound = runCatching {
                    provider.unbindAll()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setOutputImageRotationEnabled(true)
                        .build()
                        .also { attachAnalyzer(it, executor) }

                    provider.bindToLifecycle(lifecycleOwner, selector, preview, imageAnalysis)
                }.onSuccess {
                    boundLabel = "$selectorLabel/tier2"
                }.onFailure { err ->
                    Log.w(TAG, "Camera bind failed on $selectorLabel/tier2 (front=$frontCamera): ${err.message}", err)
                }.getOrNull()
            }

            val camera = bound
            if (camera == null) {
                Log.e(TAG, "All camera bind tiers failed (requested front=$frontCamera)")
                executor.shutdownNow()
                if (analysisExecutor === executor) {
                    analysisExecutor = null
                }
                return@addListener
            }

            runCatching {
                val c2Info = Camera2CameraInfo.from(camera.cameraInfo)
                val focalMm = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    ?.firstOrNull() ?: 4.25f
                val sensorSize = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val sensorRot = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                val facing = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
                isFrontSensor = facing == CameraCharacteristics.LENS_FACING_FRONT

                Log.i(
                    TAG,
                    "Bound camera id=${c2Info.cameraId} ($boundLabel) facing=$facing isFront=$isFrontSensor focal=${focalMm}mm"
                )

                onIntrinsicsAvailable(
                    CameraHardwareIntrinsics(
                        focalLengthMm = focalMm,
                        sensorWidthMm = sensorSize?.width ?: 5.6f,
                        sensorHeightMm = sensorSize?.height ?: 4.2f,
                        sensorOrientationDeg = sensorRot,
                        isFrontFacing = isFrontSensor
                    )
                )
            }.onFailure { err ->
                Log.w(TAG, "Could not read Camera2 intrinsics; using fallback defaults", err)
                isFrontSensor = frontCamera
            }

            attachWidestZoom(camera)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun attachAnalyzer(imageAnalysis: ImageAnalysis, executor: ExecutorService) {
        imageAnalysis.setAnalyzer(executor) { imageProxy ->
            try {
                if (shouldAnalyze()) processRgbaImageProxy(imageProxy, isFrontSensor)
            } finally {
                imageProxy.close()
            }
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyValidatedCamera2Options(
        previewBuilder: Preview.Builder,
        cameraInfo: CameraInfo?,
        targetFps: Int
    ) {
        if (cameraInfo == null) return
        runCatching {
            val c2 = Camera2CameraInfo.from(cameraInfo)
            val afModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            val aeRanges = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val extender = Camera2Interop.Extender(previewBuilder)

            if (afModes != null && afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                )
            }

            val bestRange = aeRanges
                ?.filter { it.upper == targetFps }
                ?.maxByOrNull { it.lower }
                ?: aeRanges?.filter { it.upper >= targetFps }?.minByOrNull { it.upper }
            if (bestRange != null) {
                extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                    bestRange
                )
            }
        }
    }

    /**
     * Opens the shortest-focal camera of the requested facing, then drives zoom to
     * [ZoomState.minZoomRatio]. That pair is the widest field of view the phone can show.
     */
    private fun widestFacingSelector(frontCamera: Boolean): CameraSelector {
        val facing = if (frontCamera) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        return CameraSelector.Builder()
            .requireLensFacing(facing)
            .addCameraFilter { infos ->
                if (infos.size <= 1) {
                    infos
                } else {
                    listOf(infos.minBy { shortestFocalMm(it) })
                }
            }
            .build()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun shortestFocalMm(info: CameraInfo): Float {
        val focals = runCatching {
            Camera2CameraInfo.from(info)
                .getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        }.getOrNull()
        return focals?.minOrNull() ?: Float.MAX_VALUE
    }

    private fun attachWidestZoom(camera: Camera) {
        boundCamera?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
        boundCamera = camera
        camera.cameraInfo.zoomState.observeForever(zoomObserver)
        camera.cameraControl.setLinearZoom(0f)
    }

    fun setLinearZoom(linear: Float) {
        val clamped = linear.coerceIn(0f, 1f)
        boundCamera?.cameraControl?.setLinearZoom(clamped)
    }

    fun pinchBy(scaleFactor: Float) {
        val camera = boundCamera ?: return
        val state = camera.cameraInfo.zoomState.value ?: return
        val next = CameraZoomMath.pinch(
            currentRatio = state.zoomRatio,
            scaleFactor = scaleFactor,
            minRatio = state.minZoomRatio,
            maxRatio = state.maxZoomRatio
        )
        camera.cameraControl.setZoomRatio(next)
    }

    private fun processRgbaImageProxy(image: ImageProxy, isFront: Boolean) {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0 || image.planes.isEmpty()) return
        val plane = image.planes[0]
        val source = plane.buffer
        source.rewind()
        val rowBytes = width * 4
        if (source.remaining() < rowBytes) return

        val bitmap = frameBitmap?.takeIf { it.width == width && it.height == height && !it.isRecycled }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { frameBitmap = it }
        // An ARGB_8888 bitmap stores RGBA bytes, the same layout as CameraX RGBA_8888, so this is one memcpy.
        if (plane.rowStride == rowBytes && plane.pixelStride == 4) {
            bitmap.copyPixelsFromBuffer(source)
        } else {
            val packed = packedRows?.takeIf { it.capacity() >= rowBytes * height }
                ?: ByteBuffer.allocateDirect(rowBytes * height).also { packedRows = it }
            packed.clear()
            for (row in 0 until height) {
                source.limit((row * plane.rowStride + rowBytes).coerceAtMost(source.capacity()))
                source.position(row * plane.rowStride)
                packed.put(source)
            }
            packed.flip()
            bitmap.copyPixelsFromBuffer(packed)
        }

        // CameraX ImageAnalysis RGBA_8888 is upright and un-mirrored (preserving true Left/Right chirality),
        // while PreviewView mirrors front camera horizontally for natural selfie feedback.
        onFrameAvailable(bitmap, frameTimestampMs(image), isFront)
    }

    /**
     * Exposure time from the sensor, in the elapsedRealtime base, so smoothing and exported time do not
     * carry analyzer scheduling jitter. A sensor clock in another base falls back to arrival time.
     */
    private fun frameTimestampMs(image: ImageProxy): Long {
        val now = SystemClock.elapsedRealtime()
        val sensorMs = image.imageInfo.timestamp / 1_000_000L
        return if (sensorMs in (now - 1_000L)..now) sensorMs else now
    }

    fun stop() {
        bindGeneration.incrementAndGet()
        val cam = boundCamera
        boundCamera = null
        val detach = Runnable {
            cam?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            detach.run()
        } else {
            ContextCompat.getMainExecutor(context).execute(detach)
        }
        runCatching { cameraProvider?.unbindAll() }
        analysisExecutor?.shutdownNow()
        analysisExecutor = null
    }

    companion object {
        private const val TAG = "CameraPoseController"
    }
}
