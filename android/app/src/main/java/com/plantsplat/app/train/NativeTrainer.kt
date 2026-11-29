package com.plantsplat.app.train

/**
 * JNI binding to libplantsplat_train.so, built from native/plantsplat-train (src/android_jni.rs) by
 * tools/build_train_native.sh and packaged from app/src/main/jniLibs/arm64-v8a/.
 *
 * Training runs on a native thread; the app polls [nativeStatus] (JSON) about once per second.
 */
object NativeTrainer {

    /** null when the library loaded; otherwise the reason (e.g. the .so was not built/packaged). */
    val loadError: String? = try {
        System.loadLibrary("plantsplat_train")
        null
    } catch (t: Throwable) {
        t.message ?: t.toString()
    }

    /** @return 0 = started, 1 = a run is already active, 2 = bad arguments, 3 = could not start the thread. */
    external fun nativeStart(
        scanDir: String,
        outDir: String,
        steps: Int,
        maxRes: Int,
        sh: Int,
        maxSplats: Int,
        growthStop: Int,
        evalSplitEvery: Int,
    ): Int

    /**
     * JSON: phase (idle|starting|loading|training|done|error|cancelled), iter, total, train_s, steps_per_s, eta_s,
     * splats, psnr, ssim, wall_s, running, message, out.
     */
    external fun nativeStatus(): String

    external fun nativeCancel()
}
