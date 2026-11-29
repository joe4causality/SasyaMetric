package com.plantsplat.app.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.plantsplat.app.core.DepthSorter
import com.plantsplat.app.core.OrbitCamera
import com.plantsplat.app.core.SplatModel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * GL view of a splat model with an orbit camera:
 *  one finger drag = orbit, pinch = zoom, two-finger drag = pan, double tap = reset the view, single tap = [onTap].
 * In [drawMode] one finger draws an outline instead (reported through [onStroke]); a second finger cancels it.
 * The camera lives on the UI thread; every change re-sorts the splats on a background thread (latest view wins)
 * and redraws on demand.
 */
@SuppressLint("ViewConstructor")
class SplatViewerView(context: Context) : GLSurfaceView(context) {
    val camera = OrbitCamera()
    var onTap: ((Float, Float) -> Unit)? = null
    var onCameraChanged: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    /** When true, one finger draws an outline instead of moving the camera. */
    var drawMode = false
        set(value) {
            if (field != value && drawing) cancelStroke()
            field = value
        }

    /** Outline being drawn, view pixels x0 y0 x1 y1 ...; done = finger lifted. Null outline = cancelled. */
    var onStroke: ((FloatArray?, Boolean) -> Unit)? = null

    private val renderer = SplatRenderer { msg -> post { onError?.invoke(msg) } }
    private val sortExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val latestView = AtomicReference<DoubleArray?>(null)
    private val sortPending = AtomicBoolean(false)
    @Volatile private var sorter: DepthSorter? = null
    @Volatile private var modelSize = 0
    private var home: Pair<DoubleArray, Double>? = null
    private var viewSet = false // a saved camera position was restored: do not re-frame on the first layout

    init {
        setEGLContextClientVersion(3)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Shows [model], framed on a sphere of [radius] around [center]. */
    fun setModel(model: SplatModel, center: DoubleArray, radius: Double) {
        sorter = DepthSorter(model.pos, model.n)
        modelSize = model.n
        renderer.setModel(model)
        home = center to radius
        camera.frame(center, radius)
        cameraChanged()
    }

    /** New colours for the same model (segment highlighting); the camera and the depth order stay. */
    fun setColors(model: SplatModel) {
        renderer.setColors(model)
        requestRender()
    }

    /** Puts the camera at a saved position (target, yaw, pitch, distance). */
    fun setView(target: DoubleArray, yawDeg: Double, pitchDeg: Double, distance: Double) {
        camera.target = target.copyOf()
        camera.yawDeg = yawDeg
        camera.pitchDeg = pitchDeg.coerceIn(-89.0, 89.0)
        camera.distance = distance.coerceIn(0.02, 20.0)
        viewSet = true
        cameraChanged()
    }

    fun resetView() {
        home?.let { (c, r) -> camera.frame(c, r); cameraChanged() }
    }

    fun release() {
        sortExecutor.shutdownNow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        camera.width = maxOf(1, w)
        camera.height = maxOf(1, h)
        home?.let { (c, r) -> if ((oldw == 0 || oldh == 0) && !viewSet) camera.frame(c, r) }
        cameraChanged()
    }

    private fun cameraChanged() {
        renderer.setCamera(camera.viewMatrixGl(), camera.projectionMatrixGl(), camera.focalPx().toFloat(), camera.width, camera.height)
        latestView.set(camera.view())
        if (sortPending.compareAndSet(false, true) && !sortExecutor.isShutdown) {
            sortExecutor.execute {
                sortPending.set(false)
                val s = sorter
                val v = latestView.get()
                if (s != null && v != null) {
                    val order = IntArray(modelSize)
                    s.sort(v, order)
                    renderer.setOrder(order)
                    requestRender()
                }
            }
        }
        requestRender()
        onCameraChanged?.invoke()
    }

    // ---------------------------------------------------------------------------------------------- gestures

    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            camera.zoom(detector.scaleFactor.toDouble())
            cameraChanged()
            return true
        }
    })

    private val tapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap?.invoke(e.x, e.y)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            resetView()
            return true
        }
    })

    // ---------------------------------------------------------------------------------------------- drawing

    private val stroke = ArrayList<Float>()
    private var drawing = false
    private var minStepPx = 3f * resources.displayMetrics.density

    private fun addPoint(x: Float, y: Float, force: Boolean = false) {
        val n = stroke.size
        if (!force && n >= 2) {
            val dx = x - stroke[n - 2]; val dy = y - stroke[n - 1]
            if (dx * dx + dy * dy < minStepPx * minStepPx) return
        }
        stroke += x; stroke += y
        if (stroke.size > 2 * MAX_STROKE_POINTS) {
            // too detailed: keep every other point and space new ones further apart
            val kept = ArrayList<Float>(stroke.size / 2 + 2)
            for (k in 0 until stroke.size / 2 step 2) { kept += stroke[2 * k]; kept += stroke[2 * k + 1] }
            stroke.clear(); stroke.addAll(kept)
            minStepPx *= 2
        }
    }

    private fun cancelStroke() {
        drawing = false
        stroke.clear()
        onStroke?.invoke(null, true)
    }

    private fun drawTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stroke.clear()
                minStepPx = 3f * resources.displayMetrics.density
                drawing = true
                addPoint(event.x, event.y, force = true)
                onStroke?.invoke(stroke.toFloatArray(), false)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (drawing) cancelStroke()
            MotionEvent.ACTION_MOVE -> if (drawing) {
                for (h in 0 until event.historySize) addPoint(event.getHistoricalX(0, h), event.getHistoricalY(0, h))
                addPoint(event.x, event.y)
                onStroke?.invoke(stroke.toFloatArray(), false)
            }
            MotionEvent.ACTION_UP -> if (drawing) {
                drawing = false
                addPoint(event.x, event.y)
                val done = stroke.toFloatArray()
                stroke.clear()
                onStroke?.invoke(done, true)
            }
            MotionEvent.ACTION_CANCEL -> if (drawing) cancelStroke()
        }
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawMode) return drawTouch(event)
        scaleDetector.onTouchEvent(event)
        tapDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // restart from the centroid of the fingers that stay down, so the view does not jump
                val skip = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
                centroid(event, skip).let { (x, y) -> lastX = x; lastY = y }
            }
            MotionEvent.ACTION_MOVE -> {
                val (x, y) = centroid(event, -1)
                val dx = (x - lastX).toDouble()
                val dy = (y - lastY).toDouble()
                lastX = x; lastY = y
                if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                    camera.orbit(dx, dy)
                    cameraChanged()
                } else if (event.pointerCount >= 2) {
                    camera.pan(dx, dy)
                    cameraChanged()
                }
            }
        }
        return true
    }

    private companion object {
        const val MAX_STROKE_POINTS = 400
    }

    private fun centroid(e: MotionEvent, skip: Int): Pair<Float, Float> {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in 0 until e.pointerCount) {
            if (i == skip) continue
            sx += e.getX(i); sy += e.getY(i); n++
        }
        return if (n == 0) e.x to e.y else sx / n to sy / n
    }
}
