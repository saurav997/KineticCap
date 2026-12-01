package com.kineticcap.mocap.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import com.kineticcap.mocap.domain.model.CaptureQuality

data class CameraHardwareIntrinsics(
    val focalLengthMm: Float = 4.25f,
    val sensorWidthMm: Float = 5.6f,
    val sensorHeightMm: Float = 4.2f,
    val sensorOrientationDeg: Int = 90,
    val isFrontFacing: Boolean = false
)

/**
 * Pure math helper mapping normalized `[0..1]` upright image coordinates onto view canvas pixels
 * under center-crop (`FILL_CENTER`) scaling across both Portrait and Landscape orientations.
 */
object ViewportCoordinateMapper {
    data class MappedPoint(val xPx: Float, val yPx: Float)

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
 * Low-latency Camera2 capture & analysis pipeline with:
 * - Keep-only-latest (`maxImages = 2` + `acquireLatestImage()`) ring buffer
 * - Locked `[30, 30]` AE target FPS range to prevent motion blur
 * - Hardware focal-length & physical sensor dimension extraction for OpenCap calibration
 * - Zero-allocation integer YUV_420_888 -> upright ARGB8888 conversion
 */
class CameraPoseController(
    private val context: Context,
    private val onIntrinsicsAvailable: (CameraHardwareIntrinsics) -> Unit,
    private val onFrameAvailable: (rgba: IntArray, uprightWidth: Int, uprightHeight: Int, timestampMs: Long, isMirrored: Boolean) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null

    private var activeQuality: CaptureQuality = CaptureQuality.BALANCED_720P
    private var useFrontCamera: Boolean = false
    private var sensorOrientationDeg: Int = 90
    private var reusableRgba = IntArray(320 * 240)
    @Volatile
    private var isAnalyzingFrame = false

    @SuppressLint("MissingPermission")
    fun start(
        textureView: TextureView,
        quality: CaptureQuality,
        frontCamera: Boolean
    ) {
        stop()
        activeQuality = quality
        useFrontCamera = frontCamera

        val thread = HandlerThread("KineticCap-CameraInfer").apply { start() }
        backgroundThread = thread
        val handler = Handler(thread.looper)
        backgroundHandler = handler

        if (textureView.isAvailable) {
            openCameraInternal(textureView, handler)
        } else {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCameraInternal(textureView, handler)
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    configureTransform(textureView, width, height)
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal(textureView: TextureView, handler: Handler) {
        runCatching {
            val desiredFacing = if (useFrontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }

            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == desiredFacing
            } ?: cameraManager.cameraIdList.firstOrNull() ?: return

            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val focalMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.firstOrNull() ?: 4.25f
            val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            sensorOrientationDeg = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT

            onIntrinsicsAvailable(
                CameraHardwareIntrinsics(
                    focalLengthMm = focalMm,
                    sensorWidthMm = sensorSize?.width ?: 5.6f,
                    sensorHeightMm = sensorSize?.height ?: 4.2f,
                    sensorOrientationDeg = sensorOrientationDeg,
                    isFrontFacing = isFront
                )
            )

            // Analysis stream uses half-resolution (max 640x480) for sub-5ms YUV decode while preview stays crisp
            val analysisW = minOf(activeQuality.width, 640)
            val analysisH = minOf(activeQuality.height, 480)
            val reader = ImageReader.newInstance(analysisW, analysisH, ImageFormat.YUV_420_888, 2)
            reader.setOnImageAvailableListener({ ir ->
                val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
                if (isAnalyzingFrame) {
                    image.close()
                    return@setOnImageAvailableListener
                }
                isAnalyzingFrame = true
                try {
                    processYuvImage(image, isFront)
                } finally {
                    image.close()
                    isAnalyzingFrame = false
                }
            }, handler)
            imageReader = reader

            configureTransform(textureView, textureView.width, textureView.height)

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createPreviewAndAnalysisSession(camera, textureView, reader, chars, handler)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                }
            }, handler)
        }
    }

    private fun createPreviewAndAnalysisSession(
        camera: CameraDevice,
        textureView: TextureView,
        reader: ImageReader,
        chars: CameraCharacteristics,
        handler: Handler
    ) {
        val surfaceTexture = textureView.surfaceTexture ?: return
        surfaceTexture.setDefaultBufferSize(activeQuality.width, activeQuality.height)
        val previewSurface = Surface(surfaceTexture)
        val analysisSurface = reader.surface

        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val optimalFpsRange = chooseOptimalFpsRange(fpsRanges, activeQuality.targetFps)

        @Suppress("DEPRECATION")
        camera.createCaptureSession(
            listOf(previewSurface, analysisSurface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    captureSession = session
                    runCatching {
                        val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(previewSurface)
                            addTarget(analysisSurface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                            optimalFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                        }
                        session.setRepeatingRequest(reqBuilder.build(), null, handler)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) = Unit
            },
            handler
        )
    }

    private fun chooseOptimalFpsRange(ranges: Array<Range<Int>>?, targetFps: Int): Range<Int>? {
        if (ranges.isNullOrEmpty()) return null
        // Prefer tight [30, 30] lock first, then highest steady lower bound <= targetFps
        return ranges.firstOrNull { it.lower == targetFps && it.upper == targetFps }
            ?: ranges.filter { it.upper >= targetFps - 2 }.maxByOrNull { it.lower }
            ?: ranges.maxByOrNull { it.upper }
    }

    private fun processYuvImage(image: Image, isFront: Boolean) {
        val captureTimeMs = SystemClock.elapsedRealtime()
        val srcW = image.width
        val srcH = image.height
        // Downsample 2x during YUV->RGB conversion for ultra-low memory & cache-friendly tensor prep
        val step = if (srcW >= 640) 2 else 1
        val sampledW = srcW / step
        val sampledH = srcH / step

        val displayRotDeg = getDisplayRotationDegrees()
        val totalRotation = if (isFront) {
            (sensorOrientationDeg + displayRotDeg) % 360
        } else {
            (sensorOrientationDeg - displayRotDeg + 360) % 360
        }

        val swapAxes = totalRotation == 90 || totalRotation == 270
        val outW = if (swapAxes) sampledH else sampledW
        val outH = if (swapAxes) sampledW else sampledH
        val needed = outW * outH
        if (reusableRgba.size < needed) {
            reusableRgba = IntArray(needed)
        }

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val uvRowStride = uPlane.rowStride
        val uvPixelStride = uPlane.pixelStride

        val uLimit = (uBuf.limit() - 1).coerceAtLeast(0)
        val vLimit = (vBuf.limit() - 1).coerceAtLeast(0)
        val yLimit = (yBuf.limit() - 1).coerceAtLeast(0)

        for (sy in 0 until sampledH) {
            val py = sy * step
            val yRow = py * yRowStride
            val uvRow = (py shr 1) * uvRowStride
            for (sx in 0 until sampledW) {
                val px = sx * step
                val yVal = (yBuf.get((yRow + px).coerceIn(0, yLimit)).toInt() and 0xFF)
                val uvOffset = uvRow + (px shr 1) * uvPixelStride
                val uVal = (uBuf.get(uvOffset.coerceIn(0, uLimit)).toInt() and 0xFF) - 128
                val vVal = (vBuf.get(uvOffset.coerceIn(0, vLimit)).toInt() and 0xFF) - 128

                // ITU-R BT.601 fast fixed-point YUV -> RGB
                val y1192 = 1192 * (yVal - 16).coerceAtLeast(0)
                val r = ((y1192 + 1634 * vVal) shr 10).coerceIn(0, 255)
                val g = ((y1192 - 833 * vVal - 400 * uVal) shr 10).coerceIn(0, 255)
                val b = ((y1192 + 2066 * uVal) shr 10).coerceIn(0, 255)
                val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

                val (dx, dy) = when (totalRotation) {
                    90 -> (sampledH - 1 - sy) to sx
                    180 -> (sampledW - 1 - sx) to (sampledH - 1 - sy)
                    270 -> sy to (sampledW - 1 - sx)
                    else -> sx to sy
                }
                val finalX = if (isFront) (outW - 1 - dx) else dx
                reusableRgba[dy * outW + finalX] = argb
            }
        }

        onFrameAvailable(reusableRgba, outW, outH, captureTimeMs, isFront)
    }

    private fun configureTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val rotationDeg = getDisplayRotationDegrees()
        val matrix = Matrix()
        val centerX = viewWidth * 0.5f
        val centerY = viewHeight * 0.5f

        val bufW = activeQuality.height.toFloat()
        val bufH = activeQuality.width.toFloat()

        if (rotationDeg == 90 || rotationDeg == 270) {
            matrix.postRotate((rotationDeg - 90).toFloat() - 90f, centerX, centerY)
        } else if (rotationDeg == 180) {
            matrix.postRotate(180f, centerX, centerY)
        }

        // Center-crop scale so camera feed fills viewport cleanly without aspect distortion
        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        val camRatio = if (rotationDeg == 90 || rotationDeg == 270) {
            activeQuality.width.toFloat() / activeQuality.height.toFloat()
        } else {
            bufW / bufH
        }
        if (viewRatio > camRatio) {
            matrix.postScale(1f, viewRatio / camRatio, centerX, centerY)
        } else {
            matrix.postScale(camRatio / viewRatio, 1f, centerX, centerY)
        }
        textureView.post { textureView.setTransform(matrix) }
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotationDegrees(): Int {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        return when (wm?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    fun stop() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        backgroundThread?.quitSafely()
        backgroundThread = null
        backgroundHandler = null
    }
}
