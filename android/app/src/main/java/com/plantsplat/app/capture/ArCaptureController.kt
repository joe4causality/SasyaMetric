package com.plantsplat.app.capture

import android.app.Activity
import android.hardware.display.DisplayManager
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.plantsplat.app.BuildConfig
import com.plantsplat.app.core.DatasetWriter
import com.plantsplat.app.core.Intrinsics
import com.plantsplat.app.core.Mat4
import com.plantsplat.app.core.RecorderConfig
import com.plantsplat.app.core.ScanRecorder
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread

enum class CapturePhase { INITIALIZING, READY, RECORDING, FINALIZING, DONE, ERROR }

data class ScreenPoint(val x: Float, val y: Float)

data class CaptureUiState(
    val phase: CapturePhase = CapturePhase.INITIALIZING,
    val tracking: Boolean = false,
    val hint: String = "Starting camera…",
    val centerSet: Boolean = false,
    val centerScreen: ScreenPoint? = null,
    val elapsedMs: Long = 0,
    val maxDurationMs: Long = 120_000,
    val keyframes: Int = 0,
    val savedFrames: Int = 0,
    val points: Int = 0,
    val blurRejected: Int = 0,
    val coverageGrid: List<List<Boolean>> = List(3) { List(24) { false } },
    val coverage: List<Double> = listOf(0.0, 0.0, 0.0, 0.0),
    val cameraInfo: String = "",
    val autofocus: Boolean = true,
    val scanId: String? = null,
    val error: String? = null,
)

/**
 * Owns the ARCore session and the capture loop. All ARCore frame work happens on the GLSurfaceView thread;
 * lifecycle calls (onResume/onPause/close) come from the main thread.
 */
class ArCaptureController(
    private val activity: Activity,
    private val repository: ScanRepository,
    private val recorderConfig: RecorderConfig = RecorderConfig(),
) : GLSurfaceView.Renderer {

    private val _state = MutableStateFlow(CaptureUiState(maxDurationMs = recorderConfig.maxDurationMs))
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    val surfaceView: GLSurfaceView = GLSurfaceView(activity).apply {
        preserveEGLContextOnPause = true
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(this@ArCaptureController)
        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        setWillNotDraw(false)
        keepScreenOn = true
    }

    // ---- session (main thread owns creation / pause / close) ----
    @Volatile private var session: Session? = null
    private var installRequested = false
    private var resumed = false
    private var cameraConfigDesc = ""
    @Volatile private var autofocus = true
    private var depthEnabled = false

    // ---- GL-thread state ----
    private val background = BackgroundRenderer()
    private var textureBoundTo: Session? = null
    @Volatile private var displayGeometryDirty = true
    @Volatile private var displayRotation = 0
    private var viewWidth = 1
    private var viewHeight = 1
    private val taps = ConcurrentLinkedQueue<FloatArray>()
    private var center: FloatArray? = null
    private var centerSource = "none"
    private val viewMtx = FloatArray(16)
    private val projMtx = FloatArray(16)
    private val vpMtx = FloatArray(16)
    private val clip = FloatArray(4)
    private var lastPublishNs = 0L
    private var idsBuf = IntArray(4096)
    private var xyzcBuf = FloatArray(4096 * 4)

    // ---- recording ----
    @Volatile private var startRequested = false
    @Volatile private var stopRequested = false
    private var recording = false
    private var finalizeStarted = false
    private var recorder: ScanRecorder? = null
    private var writer: KeyframeWriter? = null
    private var scanDir: File? = null
    private var startedAt: Date? = null
    private var backpressureSkips = 0

    private val gestureDetector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            taps.offer(floatArrayOf(e.x, e.y))
            return true
        }
    })

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            displayRotation = activity.display?.rotation ?: 0
            displayGeometryDirty = true
        }
    }

    init {
        @Suppress("ClickableViewAccessibility")
        surfaceView.setOnTouchListener { _, ev -> gestureDetector.onTouchEvent(ev) }
    }

    // =====================================================================================  lifecycle (main thread)

    fun onResume() {
        if (resumed) return
        if (session == null && !createSession()) return
        try {
            session!!.resume()
        } catch (e: CameraNotAvailableException) {
            fail("Camera not available. Close other camera apps and try again.")
            session = null
            return
        }
        surfaceView.onResume()
        activity.getSystemService(DisplayManager::class.java)?.registerDisplayListener(displayListener, null)
        displayRotation = activity.display?.rotation ?: 0
        displayGeometryDirty = true
        resumed = true
    }

    fun onPause() {
        if (!resumed) return
        resumed = false
        activity.getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displayListener)
        surfaceView.onPause() // blocks until the GL thread has paused -> safe to touch recording state below
        session?.pause()
        if (recording) {
            // Leaving the app mid-capture: keep what we have.
            recording = false
            startFinalize()
        }
    }

    fun close() {
        session?.close()
        session = null
    }

    private fun createSession(): Boolean {
        try {
            when (ArCoreApk.getInstance().requestInstall(activity, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    _state.update { it.copy(hint = "Installing Google Play Services for AR…") }
                    return false
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
            }
            val s = Session(activity)
            chooseCameraConfig(s)
            configureSession(s)
            session = s
            return true
        } catch (e: UnavailableUserDeclinedInstallationException) {
            fail("Google Play Services for AR is required. Please install it.")
        } catch (e: UnavailableDeviceNotCompatibleException) {
            fail("This device does not support ARCore.")
        } catch (e: UnavailableApkTooOldException) {
            fail("Please update Google Play Services for AR.")
        } catch (e: UnavailableSdkTooOldException) {
            fail("Please update this app (ARCore SDK too old).")
        } catch (e: UnavailableException) {
            fail("ARCore unavailable: ${e.javaClass.simpleName}")
        } catch (e: Exception) {
            fail("Failed to start AR session: ${e.message}")
        }
        return false
    }

    /** Picks the back-camera config with the largest CPU image (<= 1920 px wide) at 30 fps. */
    private fun chooseCameraConfig(s: Session) {
        val filter = CameraConfigFilter(s)
            .setFacingDirection(CameraConfig.FacingDirection.BACK)
            .setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30))
        val configs = s.getSupportedCameraConfigs(filter)
        if (configs.isEmpty()) return
        val best = configs
            .filter { it.imageSize.width <= MAX_CPU_IMAGE_WIDTH }
            .maxByOrNull { it.imageSize.width * it.imageSize.height }
            ?: configs.first()
        s.setCameraConfig(best)
        cameraConfigDesc = "CPU ${best.imageSize.width}x${best.imageSize.height}, " +
            "GPU ${best.textureSize.width}x${best.textureSize.height}, fps ${best.fpsRange.lower}-${best.fpsRange.upper}"
        Log.i(TAG, "Camera config: $cameraConfigDesc (of ${configs.size})")
        _state.update { it.copy(cameraInfo = cameraConfigDesc) }
    }

    private fun configureSession(s: Session) {
        val config = Config(s)
        config.setFocusMode(if (autofocus) Config.FocusMode.AUTO else Config.FocusMode.FIXED)
        config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL)
        config.setLightEstimationMode(Config.LightEstimationMode.DISABLED)
        config.setUpdateMode(Config.UpdateMode.BLOCKING)
        depthEnabled = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
        // Depth improves hit-tests on the pot (and enables depth-based densification later).
        config.setDepthMode(if (depthEnabled) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED)
        s.configure(config)
    }

    // =====================================================================================  UI commands

    fun setAutofocus(enabled: Boolean) {
        if (recording) return
        autofocus = enabled
        _state.update { it.copy(autofocus = enabled) }
        surfaceView.queueEvent { session?.let { runCatching { configureSession(it) } } }
    }

    fun startRecording() {
        if (_state.value.phase == CapturePhase.READY && _state.value.centerSet) startRequested = true
    }

    fun stopRecording() {
        stopRequested = true
    }

    private fun fail(msg: String) {
        Log.e(TAG, msg)
        _state.update { it.copy(phase = CapturePhase.ERROR, error = msg) }
    }

    // =====================================================================================  GL thread

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        textureBoundTo = null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        viewWidth = width
        viewHeight = height
        displayGeometryDirty = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        if (textureBoundTo !== s) {
            s.setCameraTextureName(background.textureId)
            textureBoundTo = s
        }
        if (displayGeometryDirty) {
            s.setDisplayGeometry(displayRotation, viewWidth, viewHeight)
            displayGeometryDirty = false
        }
        val frame = try {
            s.update()
        } catch (e: SessionPausedException) {
            return
        } catch (e: CameraNotAvailableException) {
            fail("Camera became unavailable.")
            return
        } catch (e: Exception) {
            Log.w(TAG, "session.update failed", e)
            return
        }
        background.draw(frame)
        try {
            onFrame(frame)
        } catch (e: Exception) {
            Log.e(TAG, "frame processing failed", e)
        }
    }

    private fun onFrame(frame: Frame) {
        val camera = frame.camera
        val tracking = camera.trackingState == TrackingState.TRACKING
        val t = frame.timestamp

        if (!recording) handleTaps(frame, camera, tracking) else taps.clear()

        if (startRequested && !recording && !finalizeStarted && tracking && center != null) {
            startRequested = false
            beginRecording(t)
        }
        if (recording) {
            val rec = recorder!!
            if (stopRequested || rec.isFull(t)) {
                recording = false
                stopRequested = false
                startFinalize()
            } else if (tracking) {
                captureIfKeyframe(frame, camera, t, rec)
            }
        }
        if (t - lastPublishNs > 100_000_000L) {
            lastPublishNs = t
            publish(camera, tracking, t)
        }
    }

    private fun handleTaps(frame: Frame, camera: Camera, tracking: Boolean) {
        val tap = taps.poll() ?: return
        taps.clear()
        if (!tracking) return
        val hit = frame.hitTest(tap[0], tap[1]).firstOrNull { h ->
            when (val tr = h.trackable) {
                is Plane -> tr.isPoseInPolygon(h.hitPose)
                is DepthPoint, is Point -> true
                else -> false
            }
        }
        if (hit != null) {
            center = hit.hitPose.translation
            centerSource = hit.trackable.javaClass.simpleName
        } else {
            // Nothing hit: assume the plant is ~50 cm in front of the camera.
            center = camera.displayOrientedPose.compose(Pose.makeTranslation(0f, 0f, -0.5f)).translation
            centerSource = "estimated_0.5m"
        }
    }

    private fun beginRecording(t: Long) {
        val dir = repository.newScanDir()
        val rec = ScanRecorder(recorderConfig)
        center?.let { c -> rec.setCenter(doubleArrayOf(c[0].toDouble(), c[1].toDouble(), c[2].toDouble())) }
        rec.start(t)
        scanDir = dir
        recorder = rec
        writer = KeyframeWriter(File(dir, "images"), rec.points)
        startedAt = Date()
        backpressureSkips = 0
        recording = true
        _state.update { it.copy(phase = CapturePhase.RECORDING) }
    }

    private fun captureIfKeyframe(frame: Frame, camera: Camera, t: Long, rec: ScanRecorder) {
        val pose = camera.pose // physical camera, GL axes relative to the CPU image readout
        val c2w = Mat4.fromPose(
            pose.tx().toDouble(), pose.ty().toDouble(), pose.tz().toDouble(),
            pose.qx().toDouble(), pose.qy().toDouble(), pose.qz().toDouble(), pose.qw().toDouble(),
        )
        if (!rec.wantsKeyframe(t, c2w)) return
        val w = writer!!
        if (w.pending.get() >= MAX_PENDING_WRITES) {
            backpressureSkips++
            return
        }
        val yuv = try {
            frame.acquireCameraImage().use { it.toYuvFrame() }
        } catch (e: Exception) { // NotYetAvailable / DeadlineExceeded / ResourceExhausted
            return
        }
        val sharpness = yuv.sharpness()
        if (!rec.acceptSharpness(sharpness)) return

        val k = camera.imageIntrinsics
        val f = k.focalLength
        val pp = k.principalPoint
        val dims = k.imageDimensions
        // Intrinsics are defined for the CPU image; rescale defensively if dimensions ever differ.
        val sx = yuv.width.toDouble() / dims[0]
        val sy = yuv.height.toDouble() / dims[1]
        val intr = Intrinsics(f[0] * sx, f[1] * sy, pp[0] * sx, pp[1] * sy, yuv.width, yuv.height)

        val n = try {
            frame.acquirePointCloud().use { pc ->
                val ids = pc.ids.duplicate().apply { rewind() }
                val pts = pc.points.duplicate().apply { rewind() }
                val count = minOf(ids.remaining(), pts.remaining() / 4)
                if (idsBuf.size < count) { idsBuf = IntArray(count * 2); xyzcBuf = FloatArray(count * 8) }
                ids.get(idsBuf, 0, count)
                pts.get(xyzcBuf, 0, count * 4)
                count
            }
        } catch (e: Exception) { // ResourceExhausted / DeadlineExceeded: keep the keyframe, skip its points
            0
        }
        val poseRaw = doubleArrayOf(
            pose.tx().toDouble(), pose.ty().toDouble(), pose.tz().toDouble(),
            pose.qx().toDouble(), pose.qy().toDouble(), pose.qz().toDouble(), pose.qw().toDouble(),
        )
        val record = rec.addKeyframe(t, poseRaw, intr, sharpness, idsBuf, xyzcBuf, n)
        w.submit(record, yuv)
    }

    private fun publish(camera: Camera, tracking: Boolean, t: Long) {
        val rec = recorder
        val c = center
        val centerScreen = if (c != null && tracking) projectToScreen(camera, c) else null
        val cov = (if (recording) rec?.coverage?.fractions() else null) ?: doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        val grid = (if (recording) rec?.coverage?.grid() else null)?.map { it.toList() }
        _state.update { s ->
            if (s.phase == CapturePhase.ERROR || s.phase == CapturePhase.FINALIZING || s.phase == CapturePhase.DONE) {
                s
            } else {
                s.copy(
                    phase = if (recording) CapturePhase.RECORDING else if (tracking) CapturePhase.READY else CapturePhase.INITIALIZING,
                    tracking = tracking,
                    centerSet = c != null,
                    centerScreen = centerScreen,
                    elapsedMs = if (recording && rec != null) rec.elapsedMs(t) else 0,
                    keyframes = if (recording) rec?.keyframes?.size ?: 0 else 0,
                    savedFrames = if (recording) writer?.written?.get() ?: 0 else 0,
                    points = if (recording) rec?.points?.size ?: 0 else 0,
                    blurRejected = if (recording) rec?.blurRejected ?: 0 else 0,
                    coverage = cov.toList(),
                    coverageGrid = grid ?: s.coverageGrid,
                    hint = hintFor(camera, tracking, c != null, cov),
                )
            }
        }
    }

    private fun hintFor(camera: Camera, tracking: Boolean, hasCenter: Boolean, cov: DoubleArray): String {
        if (!tracking) {
            return when (camera.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark — add light."
                TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast — slow down."
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Not enough texture — put a patterned mat or newspaper under the pot."
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera unavailable — close other camera apps."
                else -> if (recording) "Tracking lost — move back to where you were, slowly." else "Initializing — move the phone slowly side to side."
            }
        }
        if (!recording) {
            return if (!hasCenter) "Tap the plant / pot to set the scan centre."
            else "Ready. Press ● then walk slowly around the plant (3 loops: low, ~30°, from above). Tap to move the centre."
        }
        if ((writer?.pending?.get() ?: 0) >= MAX_PENDING_WRITES - 1) return "Saving frames… slow down a little."
        val names = listOf("low (side) loop", "middle loop (~30°)", "high loop (from above)")
        val weakest = (0..2).minByOrNull { cov[it] } ?: 0
        return if (cov[3] >= 0.9) "Great coverage — press ■ to finish." else "Next: ${names[weakest]} — ${(cov[weakest] * 100).toInt()}% done."
    }

    private fun projectToScreen(camera: Camera, p: FloatArray): ScreenPoint? {
        camera.getViewMatrix(viewMtx, 0)
        camera.getProjectionMatrix(projMtx, 0, 0.05f, 50f)
        Matrix.multiplyMM(vpMtx, 0, projMtx, 0, viewMtx, 0)
        Matrix.multiplyMV(clip, 0, vpMtx, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
        if (clip[3] <= 1e-6f) return null
        val x = (clip[0] / clip[3] + 1f) * 0.5f * viewWidth
        val y = (1f - clip[1] / clip[3]) * 0.5f * viewHeight
        return ScreenPoint(x, y)
    }

    // =====================================================================================  finalize (background)

    private fun startFinalize() {
        if (finalizeStarted) return
        finalizeStarted = true
        val rec = recorder ?: return
        val w = writer ?: return
        val dir = scanDir ?: return
        _state.update { it.copy(phase = CapturePhase.FINALIZING, hint = "Writing dataset…") }
        thread(name = "scan-finalize") {
            try {
                if (!w.drainAndShutdown()) Log.w(TAG, "Image writer did not finish in time")
                val saved = rec.keyframes.count { it.imageOk }
                if (saved < 3) {
                    dir.deleteRecursively()
                    throw IllegalStateException("Only $saved keyframes were captured. Move around the plant while recording.")
                }
                val meta = linkedMapOf<String, Any?>(
                    "scan_id" to dir.name,
                    "created_at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(startedAt ?: Date()),
                    "app_version" to BuildConfig.VERSION_NAME,
                    "device_manufacturer" to Build.MANUFACTURER,
                    "device_model" to Build.MODEL,
                    "android_sdk" to Build.VERSION.SDK_INT,
                    "arcore_camera_config" to cameraConfigDesc,
                    "focus_mode" to if (autofocus) "AUTO" else "FIXED",
                    "depth_mode" to if (depthEnabled) "AUTOMATIC" else "DISABLED",
                    "scan_center_source" to centerSource,
                    "backpressure_skipped_candidates" to backpressureSkips,
                    "writer_error" to w.lastError,
                )
                DatasetWriter.write(dir, rec, meta)
                _state.update { it.copy(phase = CapturePhase.DONE, scanId = dir.name, hint = "Saved ${dir.name}") }
            } catch (e: Exception) {
                Log.e(TAG, "Finalize failed", e)
                _state.update { it.copy(phase = CapturePhase.ERROR, error = e.message ?: e.toString()) }
            }
        }
    }

    companion object {
        private const val TAG = "ArCapture"
        private const val MAX_CPU_IMAGE_WIDTH = 1920
        private const val MAX_PENDING_WRITES = 6
    }
}
