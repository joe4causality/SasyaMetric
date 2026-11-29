package com.sasyaarmetric.quest

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import androidx.compose.ui.platform.ComposeView
import com.meta.spatial.compose.ComposeFeature
import com.meta.spatial.compose.ComposeViewPanelRegistration
import com.meta.spatial.core.Color4
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Query
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.core.SpatialSDKExperimentalAPI
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.splat.SpatialSDKExperimentalSplatAPI
import com.meta.spatial.splat.Splat
import com.meta.spatial.splat.SplatFeature
import com.meta.spatial.splat.SplatLoadEventArgs
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.AvatarAttachment
import com.meta.spatial.toolkit.Box
import com.meta.spatial.toolkit.Controller
import com.meta.spatial.toolkit.DpPerMeterDisplayOptions
import com.meta.spatial.toolkit.Grabbable
import com.meta.spatial.toolkit.GrabbableType
import com.meta.spatial.toolkit.Material
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.PanelStyleOptions
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.toolkit.createPanelEntity
import com.meta.spatial.vr.LocomotionSystem
import com.meta.spatial.vr.VRFeature
import com.plantsplat.app.core.SplatBounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * SasyaARmetric for Meta Quest 3 / 3S, step 1: shows a SasyaMetric plant model (3D Gaussian splats, true size) in
 * the room, standing on a small stand that can be grabbed and moved, enlarged up to 20x, turned, and walked around.
 *
 * Scene: passthrough (the room) + one splat entity (Spatial SDK shows one splat at a time) + the stand (a thin box,
 * grabbable) + one Compose control panel (grabbable). The splat follows the stand every frame (see [syncSplat]); its
 * pose comes from [StandMath.splatPose], which stands the model's base (soil / table surface, from
 * [SplatBounds]) on the stand's top.
 */
@OptIn(SpatialSDKExperimentalSplatAPI::class)
class QuestActivity : AppSystemActivity() {

    private val questScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ui = QuestUi()
    private lateinit var prefs: SharedPreferences

    private lateinit var stand: Entity
    private lateinit var splatEntity: Entity
    private lateinit var panel: Entity

    /** Model shown now, its base point (model frame) and bounds. */
    private var current: ModelEntry? = null
    private var base: DoubleArray? = null
    private var loadingId: String? = null
    private var watchdog: Job? = null

    private var placedOnce = false
    private var frames = 0
    private var dirty = true
    private var lastStandPos = FloatArray(3)
    private var lastStandYaw = 0.0

    private val headQuery =
        Query.where { has(AvatarAttachment.id) }
            .filter { isLocal() and by(AvatarAttachment.typeData).isEqualTo("head") }

    override fun registerFeatures(): List<SpatialFeature> = listOf(
        VRFeature(this),
        SplatFeature(this.spatialContext, systemManager), // Gaussian splats (Quest 3 / 3S only)
        ComposeFeature(), // the control panel
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("quest_view", Context.MODE_PRIVATE)
        ui.scale = prefs.getFloat(KEY_SCALE, 1f).toDouble().coerceIn(MIN_SCALE, MAX_SCALE)
        ui.flip = prefs.getBoolean(KEY_FLIP, DEFAULT_FLIP)
        ui.passthrough = prefs.getBoolean(KEY_PASSTHROUGH, true)

        // Mixed reality: the room is the background; you walk around the model instead of teleporting.
        scene.enablePassthrough(ui.passthrough)
        systemManager.findSystem<LocomotionSystem>().enableLocomotion(false)

        stand = Entity.create(
            listOf(
                Mesh(Box.URI),
                // origin = centre of the top face, so the stand's position is where the model's base goes
                Box(Vector3(-STAND_W / 2, -STAND_H, -STAND_W / 2), Vector3(STAND_W / 2, 0f, STAND_W / 2)),
                Material().apply {
                    baseColor = Color4(0.16f, 0.42f, 0.24f, 1f)
                    unlit = true
                },
                Transform(Pose(Vector3(0f, 1.0f, -0.8f))),
                Grabbable(type = GrabbableType.PIVOT_Y, minHeight = STAND_H, maxHeight = 2.5f),
            ),
        )
        splatEntity = Entity.create(listOf(Transform(Pose(Vector3(0f, -20f, 0f))), Scale(Vector3(1f)), Visible(false)))
        splatEntity.registerEventListener<SplatLoadEventArgs>(SplatLoadEventArgs.EVENT_NAME) { _, _ -> onSplatLoaded() }
        panel = Entity.createPanelEntity(
            R.id.control_panel,
            Transform(Pose(Vector3(-0.45f, 1.35f, -0.6f), Quaternion(0f, 180f, 0f))),
            Grabbable(type = GrabbableType.PIVOT_Y, minHeight = 0.5f, maxHeight = 2.5f),
        )
    }

    override fun onSceneReady() {
        super.onSceneReady()
        systemManager.registerSystem(FrameSystem())
        questScope.launch {
            refreshModels()
            val saved = prefs.getString(KEY_MODEL, ModelLibrary.DEMO_ID)
            val first = ui.models.firstOrNull { it.id == saved } ?: ui.models.firstOrNull()
            if (first != null) select(first) else showError("No model found (the demo asset is missing from the APK).")
        }
    }

    @OptIn(SpatialSDKExperimentalAPI::class)
    override fun registerPanels(): List<PanelRegistration> = listOf(
        ComposeViewPanelRegistration(
            R.id.control_panel,
            composeViewCreator = { _, ctx -> ComposeView(ctx).apply { setContent { ControlPanel(ui, actions) } } },
            settingsCreator = {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = PANEL_W, height = PANEL_H),
                    style = PanelStyleOptions(),
                    display = DpPerMeterDisplayOptions(),
                )
            },
        ),
    )

    // ---------------------------------------------------------------- models

    private suspend fun refreshModels() {
        ui.models = withContext(Dispatchers.IO) { ModelLibrary.list(applicationContext) }
    }

    private fun select(m: ModelEntry) {
        if (loadingId != null) return
        loadingId = m.id
        ui.selectedId = m.id
        ui.loading = true
        ui.error = false
        ui.status = "Loading ${m.title}…"
        splatEntity.setComponent(Visible(false))
        questScope.launch {
            val bounds = m.boundsFile?.let { f ->
                withContext(Dispatchers.IO) {
                    runCatching { SplatBounds.read(f) }.onFailure { Log.w(TAG, "bounds of $f", it) }.getOrNull()
                }
            }
            current = m
            base = bounds?.let { doubleArrayOf(it.baseX, it.min[1], it.baseZ) } ?: doubleArrayOf(0.0, 0.0, 0.0)
            ui.trueHeightM = bounds?.height
            ui.splats = bounds?.count ?: 0
            Log.i(TAG, "model ${m.id}: ${m.splatUri}  $bounds")
            prefs.edit().putString(KEY_MODEL, m.id).apply()
            dirty = true
            val shown = if (splatEntity.hasComponent<Splat>()) splatEntity.getComponent<Splat>().path.toString() else null
            if (shown == m.splatUri.toString()) {
                onSplatLoaded()
            } else {
                // replacing the component unloads the previous splat and loads the new one (one splat at a time)
                splatEntity.setComponent(Splat(m.splatUri))
                watchdog?.cancel()
                watchdog = questScope.launch {
                    delay(LOAD_TIMEOUT_MS)
                    if (loadingId == m.id) {
                        loadingId = null
                        ui.loading = false
                        showError("${m.title}: no 'loaded' signal after ${LOAD_TIMEOUT_MS / 1000} s. The file may be unreadable; see adb logcat.")
                    }
                }
            }
        }
    }

    private fun onSplatLoaded() {
        questScope.launch {
            watchdog?.cancel()
            delay(300) // let the first frame of the new splat settle before showing it
            dirty = true
            syncSplat()
            splatEntity.setComponent(Visible(true))
            val m = current
            loadingId = null
            ui.loading = false
            ui.error = false
            ui.status = if (m == null) "Ready" else buildString {
                append("Showing ${m.title}")
                if (ui.splats > 0) append(String.format(Locale.US, " · %,d splats", ui.splats))
                if (m.boundsFile == null) append(" · base unknown (.spz): use Up / Down")
            }
        }
    }

    private fun showError(msg: String) {
        Log.w(TAG, msg)
        ui.error = true
        ui.status = msg
    }

    // ---------------------------------------------------------------- placement

    /** Puts the splat on the stand. Runs every frame; does nothing unless the stand or a setting changed. */
    private fun syncSplat() {
        val b = base ?: return
        val pose = stand.getComponent<Transform>().transform
        val yaw = StandMath.yawOf(StandMath.Quat(pose.q.w.toDouble(), pose.q.x.toDouble(), pose.q.y.toDouble(), pose.q.z.toDouble()))
        val moved = abs(pose.t.x - lastStandPos[0]) > 1e-4f || abs(pose.t.y - lastStandPos[1]) > 1e-4f ||
            abs(pose.t.z - lastStandPos[2]) > 1e-4f || abs(StandMath.wrapDeg(yaw - lastStandYaw)) > 0.05
        if (!moved && !dirty) return
        lastStandPos = floatArrayOf(pose.t.x, pose.t.y, pose.t.z)
        lastStandYaw = yaw
        dirty = false
        val top = doubleArrayOf(pose.t.x.toDouble(), pose.t.y + 0.001, pose.t.z.toDouble())
        val p = StandMath.splatPose(top, yaw, ui.modelYaw, ui.scale, b, ui.flip)
        splatEntity.setComponent(Transform(Pose(v3(p.position), quat(p.rotation))))
        splatEntity.setComponent(Scale(Vector3(ui.scale.toFloat())))
    }

    private fun headPose(): Pose? {
        val head = headQuery.eval().firstOrNull() ?: return null
        val p = head.getComponent<Transform>().transform
        return if (p.t.x == 0f && p.t.y == 0f && p.t.z == 0f) null else p // not tracked yet
    }

    private fun modelInFront(head: Pose) {
        val f = head.forward()
        val (pos, yaw) = StandMath.standInFront(
            doubleArrayOf(head.t.x.toDouble(), head.t.y.toDouble(), head.t.z.toDouble()),
            doubleArrayOf(f.x.toDouble(), f.y.toDouble(), f.z.toDouble()),
        )
        stand.setComponent(Transform(Pose(v3(pos), quat(StandMath.yaw(yaw)))))
        dirty = true
    }

    private fun panelInFront(head: Pose) {
        val f = head.forward()
        val pos = StandMath.panelInFront(
            doubleArrayOf(head.t.x.toDouble(), head.t.y.toDouble(), head.t.z.toDouble()),
            doubleArrayOf(f.x.toDouble(), f.y.toDouble(), f.z.toDouble()),
        )
        // face the user like Meta's samples do: look along the direction from the head to the panel
        var dir = Vector3(pos[0].toFloat() - head.t.x, 0f, pos[2].toFloat() - head.t.z)
        if (dir.x * dir.x + dir.z * dir.z < 1e-6f) dir = Vector3(0f, 0f, -1f)
        panel.setComponent(Transform(Pose(v3(pos), Quaternion.lookRotation(dir.normalize()))))
    }

    private fun moveStand(dy: Double? = null, y: Double? = null) {
        val pose = stand.getComponent<Transform>().transform
        val ny = (y ?: (pose.t.y + (dy ?: 0.0))).coerceIn(STAND_H.toDouble(), 2.5)
        stand.setComponent(Transform(Pose(Vector3(pose.t.x, ny.toFloat(), pose.t.z), pose.q)))
        dirty = true
    }

    private fun setScale(s: Double, save: Boolean = true) {
        ui.scale = s.coerceIn(MIN_SCALE, MAX_SCALE)
        dirty = true
        if (save) prefs.edit().putFloat(KEY_SCALE, ui.scale.toFloat()).apply()
    }

    private fun turn(deg: Double) {
        ui.modelYaw = StandMath.wrapDeg(ui.modelYaw + deg)
        dirty = true
    }

    // ---------------------------------------------------------------- panel actions

    private val actions = object : QuestActions {
        override fun select(model: ModelEntry) = this@QuestActivity.select(model)
        override fun refreshModels() { questScope.launch { this@QuestActivity.refreshModels() } }
        override fun setScale(s: Double) = this@QuestActivity.setScale(s)
        override fun turn(deg: Double) = this@QuestActivity.turn(deg)
        override fun resetTurn() { ui.modelYaw = 0.0; dirty = true }
        override fun raise(dy: Double) = moveStand(dy = dy)
        override fun onFloor() = moveStand(y = STAND_H.toDouble())
        override fun modelInFront() { headPose()?.let { modelInFront(it) } }
        override fun setFlip(on: Boolean) {
            ui.flip = on; dirty = true
            prefs.edit().putBoolean(KEY_FLIP, on).apply()
        }
        override fun setPassthrough(on: Boolean) {
            ui.passthrough = on
            scene.enablePassthrough(on)
            prefs.edit().putBoolean(KEY_PASSTHROUGH, on).apply()
        }
        override fun setStandVisible(on: Boolean) {
            ui.standVisible = on
            stand.setComponent(Visible(on))
        }
    }

    // ---------------------------------------------------------------- per frame: controllers + follow the stand

    inner class FrameSystem : SystemBase() {
        private var lastNs = 0L
        private var stickScaling = false

        override fun execute() {
            val now = System.nanoTime()
            val dt = if (lastNs == 0L) 0.0 else ((now - lastNs) / 1e9).coerceIn(0.0, 0.1)
            lastNs = now
            frames++
            val head = headPose()
            if (!placedOnce && head != null && frames > 30) {
                modelInFront(head)
                panelInFront(head)
                placedOnce = true
            }
            controllers(dt, head)
            syncSplat()
        }

        private fun controllers(dt: Double, head: Pose?) {
            val list = Query.where { has(Controller.id) }.eval().filter { it.isLocal() }
            for (e in list) {
                val c = e.getComponent<Controller>()
                if (!c.isActive) continue
                val side = e.tryGetComponent<AvatarAttachment>()?.type
                val state = c.buttonState
                val changed = c.changedButtons
                fun pressed(bit: Int) = (changed and bit) != 0 && (state and bit) != 0
                fun held(bit: Int) = (state and bit) != 0
                when (side) {
                    "right_controller" -> {
                        if (pressed(ButtonBits.ButtonA)) head?.let { panelInFront(it) }
                        if (pressed(ButtonBits.ButtonB)) head?.let { modelInFront(it) }
                        // stick up/down: size x2 per second (saved when the stick is let go); left/right: turn 60°/s
                        if (held(ButtonBits.ButtonThumbRU)) setScale(ui.scale * exp(ln(2.0) * dt), save = false)
                        if (held(ButtonBits.ButtonThumbRD)) setScale(ui.scale / exp(ln(2.0) * dt), save = false)
                        val scaling = held(ButtonBits.ButtonThumbRU) || held(ButtonBits.ButtonThumbRD)
                        if (stickScaling && !scaling) setScale(ui.scale)
                        stickScaling = scaling
                        if (held(ButtonBits.ButtonThumbRL)) turn(60.0 * dt)
                        if (held(ButtonBits.ButtonThumbRR)) turn(-60.0 * dt)
                    }
                    "left_controller" -> {
                        if (pressed(ButtonBits.ButtonX)) setScale(1.0)
                        if (held(ButtonBits.ButtonThumbLU)) moveStand(dy = 0.25 * dt)
                        if (held(ButtonBits.ButtonThumbLD)) moveStand(dy = -0.25 * dt)
                    }
                }
            }
        }
    }

    private fun v3(d: DoubleArray) = Vector3(d[0].toFloat(), d[1].toFloat(), d[2].toFloat())

    private fun quat(q: StandMath.Quat) = Quaternion(q.w.toFloat(), q.x.toFloat(), q.y.toFloat(), q.z.toFloat())

    companion object {
        private const val TAG = "SasyaQuest"
        private const val PANEL_W = 0.70f
        private const val PANEL_H = 0.92f
        private const val STAND_W = 0.16f
        private const val STAND_H = 0.012f
        private const val MIN_SCALE = 0.25
        private const val MAX_SCALE = 20.0
        private const val LOAD_TIMEOUT_MS = 45_000L
        /**
         * Whether Spatial SDK reads PLY files y-down (then a y-up SasyaMetric model needs the flip). Unknown until
         * the first test on the headset; the panel's "Upside down? Flip the model" switch sets it per headset.
         */
        private const val DEFAULT_FLIP = false
        private const val KEY_MODEL = "model"
        private const val KEY_SCALE = "scale"
        private const val KEY_FLIP = "flip"
        private const val KEY_PASSTHROUGH = "passthrough"
    }
}
