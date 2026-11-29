package com.plantsplat.app.train

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.plantsplat.app.MainActivity
import com.plantsplat.app.R
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground service that runs on-device 3DGS training (native, see [NativeTrainer]) so it keeps going with the
 * screen off or the app in the background. One run at a time. Progress is published to [TrainingRepository] and an
 * ongoing notification; the finished model is committed with [ScanRepository.commitModelRun].
 */
class TrainingService : Service() {

    companion object {
        private const val TAG = "TrainingService"
        private const val EXTRA_SCAN_ID = "scan_id"
        private const val EXTRA_PROFILE = "profile"
        private const val ACTION_CANCEL = "com.plantsplat.app.action.CANCEL_TRAINING"
        private const val CHANNEL_PROGRESS = "training_progress"
        private const val CHANNEL_RESULT = "training_result"
        private const val ONGOING_ID = 1001
        private const val RESULT_ID = 1002

        fun start(context: Context, scanId: String, profile: TrainProfile) {
            val intent = Intent(context, TrainingService::class.java)
                .putExtra(EXTRA_SCAN_ID, scanId)
                .putExtra(EXTRA_PROFILE, profile.name)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, TrainingService::class.java).setAction(ACTION_CANCEL))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pollJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var peakBatteryC = Double.NaN
    private var maxThermalStatus = 0
    private lateinit var repository: ScanRepository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = ScanRepository(applicationContext)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            if (pollJob?.isActive == true) NativeTrainer.nativeCancel() else stopSelf()
            return START_NOT_STICKY
        }
        val scanId = intent?.getStringExtra(EXTRA_SCAN_ID)
        val profile = intent?.getStringExtra(EXTRA_PROFILE)
            ?.let { name -> TrainProfile.entries.firstOrNull { it.name == name } }
            ?: TrainProfile.STANDARD

        // startForeground() must follow every startForegroundService() promptly, even if we stop right away.
        if (pollJob?.isActive == true) {
            val cur = TrainingRepository.status.value
            startInForeground(
                ongoing(cur?.scanId ?: "", cur?.let { progressText(it) } ?: "Training…", cur?.total ?: 0, cur?.iter ?: 0, cur == null),
            )
            Log.w(TAG, "Training already running; ignoring start for $scanId")
            return START_NOT_STICKY
        }
        startInForeground(ongoing(scanId ?: "", "Preparing…", 0, 0, indeterminate = true))
        if (scanId == null) {
            stopNow()
            return START_NOT_STICKY
        }
        NativeTrainer.loadError?.let { err ->
            publishFailure(scanId, profile, "Native trainer not available: $err")
            return START_NOT_STICKY
        }

        val scanDir = File(repository.root, scanId)
        val runDir = repository.newModelRunDir(scanId)
        acquireWakeLock()
        val rc = NativeTrainer.nativeStart(
            scanDir.absolutePath, runDir.absolutePath,
            profile.steps, profile.maxRes, profile.shDegree, profile.maxSplats, profile.growthStop, 0,
        )
        if (rc != 0) {
            runDir.deleteRecursively()
            publishFailure(scanId, profile, if (rc == 1) "Another training run is active" else "Could not start training (code $rc)")
            return START_NOT_STICKY
        }

        val startedAt = System.currentTimeMillis()
        Log.i(TAG, "Training $scanId with ${profile.name} -> ${runDir.absolutePath}")
        peakBatteryC = Double.NaN
        maxThermalStatus = 0
        // Durable per-run record (logcat rotates within hours): one row every 10 s, copied to the PC by pull_model.sh.
        val progressCsv = File(runDir, "progress.csv")
        runCatching { progressCsv.writeText("wall_s,phase,iter,total,steps_per_s,splats,battery_c,thermal_status\n") }
        pollJob = scope.launch {
            var lastNotify = 0L
            var lastCsv = 0L
            while (isActive) {
                val js = runCatching { JSONObject(NativeTrainer.nativeStatus()) }.getOrNull()
                if (js != null) {
                    val status = TrainStatus(
                        scanId = scanId,
                        profile = profile,
                        phase = js.optString("phase", "starting"),
                        iter = js.optInt("iter"),
                        total = js.optInt("total", profile.steps),
                        trainSeconds = js.optDouble("train_s", 0.0),
                        stepsPerSecond = js.optDouble("steps_per_s", 0.0),
                        etaSeconds = js.optDouble("eta_s", 0.0),
                        splats = js.optInt("splats"),
                        message = js.optString("message"),
                        startedAtMs = startedAt,
                    )
                    if (!status.active && !js.optBoolean("running", true)) {
                        logProgress(progressCsv, status, System.currentTimeMillis())
                        // Commit first, then publish, so the UI reloads model info only after it is on disk.
                        finishRun(status, runDir, js)
                        TrainingRepository.status.value = status
                        break
                    }
                    TrainingRepository.status.value = status
                    val now = System.currentTimeMillis()
                    if (status.active && now - lastNotify >= 3_000) {
                        notifyOngoing(scanId, progressText(status), status.total, status.iter, status.phase != "training")
                        lastNotify = now
                    }
                    if (now - lastCsv >= 10_000) {
                        logProgress(progressCsv, status, now)
                        lastCsv = now
                    }
                }
                delay(1_000)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (pollJob?.isActive == true) NativeTrainer.nativeCancel()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    // ------------------------------------------------------------------------------------------------ finishing

    private fun finishRun(status: TrainStatus, runDir: File, js: JSONObject) {
        val minutes = (System.currentTimeMillis() - status.startedAtMs) / 60_000.0
        when (status.phase) {
            "done" -> {
                val ply = runDir.listFiles { f -> f.isFile && f.extension == "ply" }?.maxByOrNull { it.lastModified() }
                if (ply == null) {
                    runDir.deleteRecursively()
                    postResult("Training failed", "${status.scanId}: no model file was written")
                } else {
                    val info = JSONObject()
                        .put("profile", status.profile.name)
                        .put("steps", status.total)
                        .put("max_resolution", status.profile.maxRes)
                        .put("sh_degree", status.profile.shDegree)
                        .put("max_splats", status.profile.maxSplats)
                        .put("growth_stop", status.profile.growthStop)
                        .put("splats", status.splats)
                        .put("train_seconds", status.trainSeconds)
                        .put("wall_seconds", js.optDouble("wall_s", minutes * 60))
                        .put("model_file", ply.name)
                        .put("model_dir", runDir.name)
                        .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                        .put("peak_battery_c", if (peakBatteryC.isNaN()) JSONObject.NULL else peakBatteryC)
                        .put("max_thermal_status", maxThermalStatus)
                        .put("finished_at", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                    File(runDir, "train.json").writeText(info.toString(2))
                    repository.commitModelRun(status.scanId, runDir, info)
                    // Default crop: 500 mm cube around the focus point (editable on the scan screen); full model kept.
                    val cropText = try {
                        val crop = repository.cropModel(status.scanId)
                        Log.i(TAG, "Cropped ${status.scanId}: ${crop.keptSplats} of ${crop.totalSplats} splats, ${crop.warnings}")
                        String.format(Locale.US, ", %,d in the 500 mm crop box", crop.keptSplats)
                    } catch (e: Exception) {
                        Log.w(TAG, "Automatic crop failed for ${status.scanId}", e)
                        " (automatic crop failed - see the scan screen)"
                    }
                    postResult(
                        "3D model ready",
                        String.format(Locale.US, "%s: %,d splats in %.0f min", status.scanId, status.splats, minutes) + cropText,
                    )
                }
            }
            "cancelled" -> {
                runDir.deleteRecursively()
                postResult("Training cancelled", status.scanId)
            }
            else -> {
                runDir.deleteRecursively()
                postResult("Training failed", "${status.scanId}: ${status.message}")
            }
        }
        Log.i(TAG, "Training ${status.scanId} finished: ${status.phase} ${status.message}")
        stopNow()
    }

    private fun publishFailure(scanId: String, profile: TrainProfile, message: String) {
        Log.e(TAG, message)
        TrainingRepository.status.value = TrainStatus(
            scanId, profile, "error", 0, profile.steps, 0.0, 0.0, 0.0, 0, message, System.currentTimeMillis(),
        )
        postResult("Training failed", message)
        stopNow()
    }

    private fun stopNow() {
        mainHandler.post {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    // ------------------------------------------------------------------------------------------------ notifications

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "3D model training", NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, "3D model results", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ongoing(scanId: String, text: String, max: Int, progress: Int, indeterminate: Boolean): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, TrainingService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Training 3D model · $scanId")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, indeterminate)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancel", cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun notifyOngoing(scanId: String, text: String, max: Int, progress: Int, indeterminate: Boolean) {
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(scanId, text, max, progress, indeterminate))
    }

    private fun postResult(title: String, text: String) {
        val n = NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(RESULT_ID, n)
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(ONGOING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ONGOING_ID, n)
        }
    }

    private fun progressText(s: TrainStatus): String = when (s.phase) {
        "starting" -> "Starting the GPU…"
        "loading" -> "Loading images…"
        else -> String.format(
            Locale.US, "Step %,d / %,d · %s · %,d splats",
            s.iter, s.total, formatEta(s), s.splats,
        )
    }

    // ------------------------------------------------------------------------------------------------ progress log

    private fun batteryTempC(): Double {
        // Sticky broadcast read (no receiver is registered).
        val tenths = ContextCompat.registerReceiver(
            this, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (tenths == Int.MIN_VALUE) Double.NaN else tenths / 10.0
    }

    private fun logProgress(csv: File, s: TrainStatus, nowMs: Long) {
        val temp = runCatching { batteryTempC() }.getOrDefault(Double.NaN)
        val thermal = runCatching { getSystemService(PowerManager::class.java).currentThermalStatus }.getOrDefault(-1)
        if (!temp.isNaN() && (peakBatteryC.isNaN() || temp > peakBatteryC)) peakBatteryC = temp
        if (thermal > maxThermalStatus) maxThermalStatus = thermal
        val row = String.format(
            Locale.US, "%.1f,%s,%d,%d,%.2f,%d,%s,%d\n",
            (nowMs - s.startedAtMs) / 1000.0, s.phase, s.iter, s.total, s.stepsPerSecond, s.splats,
            if (temp.isNaN()) "" else String.format(Locale.US, "%.1f", temp), thermal,
        )
        runCatching { csv.appendText(row) }
    }

    // ------------------------------------------------------------------------------------------------ wake lock

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SasyaMetric:training")
            .apply {
                setReferenceCounted(false)
                acquire(4L * 60 * 60 * 1000) // safety timeout: 4 h
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }
}

/** "~12 min left" once a speed estimate exists. */
fun formatEta(s: TrainStatus): String {
    if (s.stepsPerSecond <= 0.0 || s.etaSeconds <= 0.0) return "estimating time…"
    val min = s.etaSeconds / 60.0
    return if (min < 1.0) "<1 min left" else String.format(Locale.US, "~%.0f min left", min)
}
