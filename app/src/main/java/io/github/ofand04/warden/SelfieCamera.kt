package io.github.ofand04.warden

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Grabs one JPEG from a camera by opening it, letting auto-exposure settle, shooting and closing. */
class SelfieCamera(context: Context) {
    private val manager = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("warden-camera").apply { start() }
    private val handler = Handler(thread.looper)

    class Plan(val ids: List<String>, val parallel: Boolean)

    fun close() {
        thread.quitSafely()
    }

    fun plan(): Plan {
        var front: String? = null
        var back: String? = null
        for (id in runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())) {
            val facing = runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            }.getOrNull()
            if (facing == CameraCharacteristics.LENS_FACING_FRONT && front == null) front = id
            if (facing == CameraCharacteristics.LENS_FACING_BACK && back == null) back = id
        }
        val ids = listOfNotNull(front, back)
        val parallel = Build.VERSION.SDK_INT >= 30 && ids.size == 2 &&
            runCatching { manager.concurrentCameraIds.any { it.containsAll(ids) } }.getOrDefault(false)
        return Plan(ids, parallel)
    }

    /** Front first, then back. Cameras that fail or are busy are simply left out. */
    suspend fun captureAll(): List<ByteArray> = coroutineScope {
        val p = plan()
        if (p.parallel) {
            p.ids.map { id -> async { capture(id) } }.awaitAll().filterNotNull()
        } else {
            p.ids.mapNotNull { capture(it) }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun capture(id: String): ByteArray? = withTimeoutOrNull(TIMEOUT_MS) {
        suspendCancellableCoroutine<ByteArray?> { cont ->
            var device: CameraDevice? = null
            var session: CameraCaptureSession? = null
            var reader: ImageReader? = null
            var finished = false
            var frames = 0

            fun finish(result: ByteArray?) {
                if (finished) return
                finished = true
                runCatching { session?.close() }
                runCatching { device?.close() }
                runCatching { reader?.close() }
                if (cont.isActive) cont.resume(result)
            }

            cont.invokeOnCancellation { handler.post { finish(null) } }

            try {
                val chars = manager.getCameraCharacteristics(id)
                val size = pickSize(chars)
                val orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                val canAutoFocus = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true
                val r = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
                reader = r

                fun shoot() {
                    try {
                        val d = device ?: return
                        val s = session ?: return
                        val b = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                        b.addTarget(r.surface)
                        b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        if (canAutoFocus) {
                            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }
                        b.set(CaptureRequest.JPEG_ORIENTATION, orientation)
                        b.set(CaptureRequest.JPEG_QUALITY, 80.toByte())
                        s.capture(b.build(), null, handler)
                    } catch (e: Exception) {
                        finish(null)
                    }
                }

                r.setOnImageAvailableListener({ rd ->
                    val img = try {
                        rd.acquireLatestImage()
                    } catch (e: Exception) {
                        null
                    }
                    if (img != null) {
                        frames++
                        var data: ByteArray? = null
                        if (frames >= WARMUP_FRAMES) {
                            val buf = img.planes[0].buffer
                            val bytes = ByteArray(buf.remaining())
                            buf.get(bytes)
                            data = bytes
                        }
                        img.close()
                        if (data != null) finish(data) else shoot()
                    }
                }, handler)

                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (finished) {
                            camera.close()
                            return
                        }
                        device = camera
                        try {
                            @Suppress("DEPRECATION")
                            camera.createCaptureSession(
                                listOf(r.surface),
                                object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(s: CameraCaptureSession) {
                                        if (finished) {
                                            s.close()
                                            return
                                        }
                                        session = s
                                        shoot()
                                    }

                                    override fun onConfigureFailed(s: CameraCaptureSession) {
                                        finish(null)
                                    }
                                },
                                handler,
                            )
                        } catch (e: Exception) {
                            finish(null)
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        device = camera
                        finish(null)
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        device = camera
                        finish(null)
                    }
                }, handler)
            } catch (e: Exception) {
                finish(null)
            }
        }
    }

    private fun pickSize(c: CameraCharacteristics): Size {
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG)
            ?: return Size(640, 480)
        return sizes.filter { it.width <= MAX_WIDTH }.maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height }
            ?: Size(640, 480)
    }

    companion object {
        private const val TIMEOUT_MS = 6000L
        private const val WARMUP_FRAMES = 3
        private const val MAX_WIDTH = 1600
    }
}
