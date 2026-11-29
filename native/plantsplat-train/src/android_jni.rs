//! JNI bridge for the Android app: `com.plantsplat.app.train.NativeTrainer` (Kotlin object).
//!
//!   nativeStart(scanDir, outDir, steps, maxRes, sh, maxSplats, growthStop, evalSplitEvery): Int
//!       0 = started, 1 = a training run is already active, 2 = bad arguments, 3 = could not start thread
//!   nativeStatus(): String   JSON snapshot, polled by the app about once per second
//!   nativeCancel()           request cancellation (checked between Brush progress messages)
//!
//! Design: training runs on its own native thread and never calls back into Java, so the only JNI functions used
//! are the three string helpers below. They are called through the JNI function table using the slot numbers fixed
//! by the JNI specification ("Interface Function Table"); no JNI wrapper crate is needed.

use std::ffi::{CStr, CString, c_char, c_void};
use std::path::Path;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

use crate::{Event, TrainOptions, json_string, train_blocking};

/// `JNIEnv*`: pointer to a pointer to the JNI function table.
type JniEnv = *mut *const *const c_void;
/// Any JNI reference (`jobject`, `jstring`, `jclass`).
type JRef = *mut c_void;

// JNI function table slots (JNI spec: NewStringUTF 167, GetStringUTFChars 169, ReleaseStringUTFChars 170).
const NEW_STRING_UTF: usize = 167;
const GET_STRING_UTF_CHARS: usize = 169;
const RELEASE_STRING_UTF_CHARS: usize = 170;

unsafe fn jni_slot(env: JniEnv, index: usize) -> *const c_void {
    // SAFETY: env is the JNIEnv* the VM passed to a native method; the table has well over 170 slots.
    unsafe { *(*env).add(index) }
}

unsafe fn get_string(env: JniEnv, s: JRef) -> Option<String> {
    if env.is_null() || s.is_null() {
        return None;
    }
    // SAFETY: slots 169/170 are GetStringUTFChars / ReleaseStringUTFChars with these C signatures.
    unsafe {
        let get: unsafe extern "system" fn(JniEnv, JRef, *mut u8) -> *const c_char =
            std::mem::transmute(jni_slot(env, GET_STRING_UTF_CHARS));
        let release: unsafe extern "system" fn(JniEnv, JRef, *const c_char) =
            std::mem::transmute(jni_slot(env, RELEASE_STRING_UTF_CHARS));
        let chars = get(env, s, std::ptr::null_mut());
        if chars.is_null() {
            return None;
        }
        let out = CStr::from_ptr(chars).to_string_lossy().into_owned();
        release(env, s, chars);
        Some(out)
    }
}

unsafe fn new_string(env: JniEnv, s: &str) -> JRef {
    let c = CString::new(s.replace('\0', " ")).unwrap_or_default();
    // SAFETY: slot 167 is NewStringUTF(JNIEnv*, const char*) -> jstring.
    unsafe {
        let new: unsafe extern "system" fn(JniEnv, *const c_char) -> JRef =
            std::mem::transmute(jni_slot(env, NEW_STRING_UTF));
        new(env, c.as_ptr())
    }
}

/// Snapshot of the current (or last) training run.
struct Status {
    /// idle | starting | loading | training | done | error | cancelled
    phase: &'static str,
    iter: u32,
    total: u32,
    train_s: f64,
    steps_per_s: f64,
    eta_s: f64,
    splats: u32,
    psnr: Option<f32>,
    ssim: Option<f32>,
    wall_s: f64,
    message: String,
    out: String,
}

const IDLE: Status = Status {
    phase: "idle",
    iter: 0,
    total: 0,
    train_s: 0.0,
    steps_per_s: 0.0,
    eta_s: 0.0,
    splats: 0,
    psnr: None,
    ssim: None,
    wall_s: 0.0,
    message: String::new(),
    out: String::new(),
};

static STATUS: Mutex<Status> = Mutex::new(IDLE);
static RUNNING: AtomicBool = AtomicBool::new(false);
static CANCEL: AtomicBool = AtomicBool::new(false);

fn status() -> std::sync::MutexGuard<'static, Status> {
    STATUS.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn opt(v: Option<f32>) -> String {
    v.filter(|x| x.is_finite()).map_or("null".to_owned(), |x| format!("{x:.4}"))
}

fn status_json(s: &Status) -> String {
    format!(
        "{{\"phase\":\"{}\",\"iter\":{},\"total\":{},\"train_s\":{:.1},\"steps_per_s\":{:.3},\"eta_s\":{:.0},\
         \"splats\":{},\"psnr\":{},\"ssim\":{},\"wall_s\":{:.1},\"running\":{},\"message\":{},\"out\":{}}}",
        s.phase,
        s.iter,
        s.total,
        s.train_s,
        s.steps_per_s,
        s.eta_s,
        s.splats,
        opt(s.psnr),
        opt(s.ssim),
        s.wall_s,
        RUNNING.load(Ordering::SeqCst),
        json_string(&s.message),
        json_string(&s.out),
    )
}

fn init_logging() {
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info));
}

fn run(scan: String, opts: TrainOptions) {
    let wall = Instant::now();
    let mut rate_iter = 0u32;
    let mut rate_t = 0.0f64;
    let on_event = move |e: Event| {
        let mut s = status();
        match e {
            Event::Loading => s.phase = "loading",
            Event::DatasetLoaded => s.phase = "training",
            Event::Splats { count } => s.splats = count,
            Event::Refine { splats, .. } => s.splats = splats,
            Event::Eval { psnr, ssim, .. } => {
                s.psnr = Some(psnr);
                s.ssim = Some(ssim);
            }
            Event::Warning { message } => {
                log::warn!("{message}");
            }
            Event::Step { iter, total, elapsed_s } => {
                s.phase = "training";
                s.iter = iter;
                s.total = total;
                s.train_s = elapsed_s;
                if elapsed_s - rate_t >= 3.0 && iter > rate_iter {
                    s.steps_per_s = (iter - rate_iter) as f64 / (elapsed_s - rate_t);
                    rate_iter = iter;
                    rate_t = elapsed_s;
                }
                if s.steps_per_s > 0.0 {
                    s.eta_s = total.saturating_sub(iter) as f64 / s.steps_per_s;
                }
            }
            Event::Done { .. } => {}
        }
        s.wall_s = wall.elapsed().as_secs_f64();
    };

    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        train_blocking(Path::new(&scan), &opts, &CANCEL, on_event)
    }));

    {
        let mut s = status();
        s.wall_s = wall.elapsed().as_secs_f64();
        match result {
            Ok(Ok(())) => {
                s.phase = "done";
                s.iter = s.total;
                s.eta_s = 0.0;
            }
            Ok(Err(e)) => {
                if CANCEL.load(Ordering::SeqCst) {
                    s.phase = "cancelled";
                    s.message = "Training cancelled".to_owned();
                } else {
                    s.phase = "error";
                    s.message = format!("{e:#}");
                }
            }
            Err(panic) => {
                s.phase = "error";
                s.message = panic
                    .downcast_ref::<String>()
                    .cloned()
                    .or_else(|| panic.downcast_ref::<&str>().map(|m| (*m).to_owned()))
                    .map_or("training crashed (panic)".to_owned(), |m| format!("training crashed: {m}"));
            }
        }
        log::info!("plantsplat-train finished: {}", status_json(&s));
    }
    RUNNING.store(false, Ordering::SeqCst);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plantsplat_app_train_NativeTrainer_nativeStart(
    env: JniEnv,
    _this: JRef,
    scan_dir: JRef,
    out_dir: JRef,
    steps: i32,
    max_res: i32,
    sh: i32,
    max_splats: i32,
    growth_stop: i32,
    eval_split_every: i32,
) -> i32 {
    init_logging();
    // SAFETY: env and the string references come straight from the VM for this call.
    let (Some(scan), Some(out)) = (unsafe { get_string(env, scan_dir) }, unsafe { get_string(env, out_dir) }) else {
        return 2;
    };
    if steps <= 0 || max_res <= 0 || sh < 0 || max_splats <= 0 {
        return 2;
    }
    if RUNNING.swap(true, Ordering::SeqCst) {
        return 1;
    }
    CANCEL.store(false, Ordering::SeqCst);

    let mut opts = TrainOptions::new(out.clone());
    opts.total_steps = steps as u32;
    opts.max_resolution = max_res as u32;
    opts.sh_degree = sh as u32;
    opts.max_splats = max_splats as u32;
    if growth_stop > 0 {
        opts.growth_stop_iter = Some(growth_stop as u32);
    }
    if eval_split_every > 0 {
        opts.eval_split_every = Some(eval_split_every as usize);
        opts.eval_every = Some((opts.total_steps / 5).max(1));
    }
    {
        let mut s = status();
        *s = IDLE;
        s.phase = "starting";
        s.total = opts.total_steps;
        s.out = out;
    }
    log::info!("plantsplat-train start: scan={scan} {opts:?}");

    let spawned = std::thread::Builder::new()
        .name("plantsplat-train".to_owned())
        .stack_size(32 * 1024 * 1024)
        .spawn(move || run(scan, opts));
    if let Err(e) = spawned {
        let mut s = status();
        s.phase = "error";
        s.message = format!("could not start training thread: {e}");
        RUNNING.store(false, Ordering::SeqCst);
        return 3;
    }
    0
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plantsplat_app_train_NativeTrainer_nativeStatus(env: JniEnv, _this: JRef) -> JRef {
    let json = status_json(&status());
    // SAFETY: env comes straight from the VM for this call.
    unsafe { new_string(env, &json) }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_plantsplat_app_train_NativeTrainer_nativeCancel(_env: JniEnv, _this: JRef) {
    if RUNNING.load(Ordering::SeqCst) {
        CANCEL.store(true, Ordering::SeqCst);
        log::info!("plantsplat-train: cancel requested");
    }
}
