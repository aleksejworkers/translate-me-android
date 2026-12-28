//! JNI bridge to tinyasr and tinylid. Only converts types; all logic lives in Kotlin.
//!
//! Handles are raw pointers passed as `jlong`. Kotlin guarantees that a handle is used by one
//! thread at a time and never after it was freed.

use std::ffi::{c_char, c_void, CStr, CString};
use std::ptr;

use jni::objects::{JClass, JFloatArray, JString};
use jni::sys::{jfloat, jint, jlong, jstring};
use jni::JNIEnv;

// Pulls the library in, so that its exported C symbols below get linked.
use tinyasr as _;

const ERR_LEN: usize = 512;

extern "C" {
    fn tinyasr_load_file(asr: *const c_char, vad: *const c_char, err: *mut c_char, err_len: usize) -> *mut c_void;
    fn tinyasr_free(m: *mut c_void);
    fn tinyasr_set_threads(m: *mut c_void, threads: u32);
    fn tinyasr_session_new(
        m: *const c_void,
        lang: *const c_char,
        clock: Option<extern "C" fn() -> f64>,
        beam: u32,
        low_cpu: i32,
        err: *mut c_char,
        err_len: usize,
    ) -> *mut c_void;
    fn tinyasr_session_push(s: *mut c_void, pcm: *const f32, n: usize) -> *const c_char;
    fn tinyasr_session_finish(s: *mut c_void) -> *const c_char;
    fn tinyasr_session_free(s: *mut c_void);
    fn tinylid_load(model: *const u8, len: usize) -> *mut c_void;
    fn tinylid_free(m: *mut c_void);
    fn tinylid_set_vad(m: *mut c_void, vad: *const u8, len: usize) -> i32;
    fn tinylid_detect(
        m: *const c_void,
        audio: *const f32,
        n: usize,
        candidates: *const c_char,
        lang_out: *mut c_char,
        lang_len: usize,
        p_out: *mut f32,
    ) -> i32;
}

type Res<T> = Result<T, String>;

/// Turns an error into a Kotlin exception instead of crashing the process.
fn or_throw<T>(env: &mut JNIEnv, r: Res<T>, fallback: T) -> T {
    r.unwrap_or_else(|e| {
        if !env.exception_check().unwrap_or(false) {
            let _ = env.throw_new("java/lang/IllegalStateException", e);
        }
        fallback
    })
}

fn c_string(env: &mut JNIEnv, s: &JString) -> Res<CString> {
    let s: String = env.get_string(s).map_err(|e| e.to_string())?.into();
    CString::new(s).map_err(|e| e.to_string())
}

fn floats(env: &mut JNIEnv, a: &JFloatArray) -> Res<Vec<f32>> {
    let n = env.get_array_length(a).map_err(|e| e.to_string())? as usize;
    let mut v = vec![0f32; n];
    env.get_float_array_region(a, 0, &mut v).map_err(|e| e.to_string())?;
    Ok(v)
}

/// Copies a string owned by tinyasr; NULL means "no events".
fn events(env: &mut JNIEnv, p: *const c_char) -> Res<jstring> {
    let s = if p.is_null() { "[]".into() } else { unsafe { CStr::from_ptr(p) }.to_string_lossy() };
    Ok(env.new_string(s).map_err(|e| e.to_string())?.into_raw())
}

fn message(err: &[c_char]) -> String {
    unsafe { CStr::from_ptr(err.as_ptr()) }.to_string_lossy().into_owned()
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_loadModel(
    mut env: JNIEnv, _: JClass, asr: JString, vad: JString, threads: jint,
) -> jlong {
    let r = (|| {
        let (asr, vad) = (c_string(&mut env, &asr)?, c_string(&mut env, &vad)?);
        let mut err = [0 as c_char; ERR_LEN];
        let m = unsafe { tinyasr_load_file(asr.as_ptr(), vad.as_ptr(), err.as_mut_ptr(), ERR_LEN) };
        if m.is_null() {
            return Err(message(&err));
        }
        unsafe { tinyasr_set_threads(m, threads.max(1) as u32) };
        Ok(m as jlong)
    })();
    or_throw(&mut env, r, 0)
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_freeModel(_: JNIEnv, _: JClass, model: jlong) {
    unsafe { tinyasr_free(model as *mut c_void) }
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_newSession(
    mut env: JNIEnv, _: JClass, model: jlong, lang: JString,
) -> jlong {
    let r = (|| {
        let lang = c_string(&mut env, &lang)?;
        let mut err = [0 as c_char; ERR_LEN];
        let s = unsafe {
            tinyasr_session_new(model as *const c_void, lang.as_ptr(), None, 0, 0, err.as_mut_ptr(), ERR_LEN)
        };
        if s.is_null() { Err(message(&err)) } else { Ok(s as jlong) }
    })();
    or_throw(&mut env, r, 0)
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_push(
    mut env: JNIEnv, _: JClass, session: jlong, pcm: JFloatArray,
) -> jstring {
    let r = floats(&mut env, &pcm).and_then(|v| {
        let p = unsafe { tinyasr_session_push(session as *mut c_void, v.as_ptr(), v.len()) };
        events(&mut env, p)
    });
    or_throw(&mut env, r, ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_finish(
    mut env: JNIEnv, _: JClass, session: jlong,
) -> jstring {
    let p = unsafe { tinyasr_session_finish(session as *mut c_void) };
    let r = events(&mut env, p);
    or_throw(&mut env, r, ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_freeSession(_: JNIEnv, _: JClass, session: jlong) {
    unsafe { tinyasr_session_free(session as *mut c_void) }
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_loadDetector(
    mut env: JNIEnv, _: JClass, lid: JString, vad: JString,
) -> jlong {
    let r = (|| {
        let mut read = |p: &JString| -> Res<Vec<u8>> {
            let path: String = env.get_string(p).map_err(|e| e.to_string())?.into();
            std::fs::read(&path).map_err(|e| format!("{path}: {e}"))
        };
        let (lid, vad) = (read(&lid)?, read(&vad)?);
        let m = unsafe { tinylid_load(lid.as_ptr(), lid.len()) };
        if m.is_null() {
            return Err("not a tinylid model".into());
        }
        if unsafe { tinylid_set_vad(m, vad.as_ptr(), vad.len()) } != 0 {
            unsafe { tinylid_free(m) };
            return Err("not a Silero VAD model".into());
        }
        Ok(m as jlong)
    })();
    or_throw(&mut env, r, 0)
}

#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_freeDetector(_: JNIEnv, _: JClass, detector: jlong) {
    unsafe { tinylid_free(detector as *mut c_void) }
}

/// Returns the detected code and writes its probability to `probability[0]`; null when there is no speech.
#[no_mangle]
pub extern "system" fn Java_app_translateme_engine_AsrNative_detect(
    mut env: JNIEnv, _: JClass, detector: jlong, pcm: JFloatArray, candidates: JString, probability: JFloatArray,
) -> jstring {
    let r = (|| {
        let v = floats(&mut env, &pcm)?;
        let candidates = c_string(&mut env, &candidates)?;
        let mut lang = [0 as c_char; 32];
        let mut p: jfloat = 0.0;
        let found = unsafe {
            tinylid_detect(detector as *const c_void, v.as_ptr(), v.len(), candidates.as_ptr(), lang.as_mut_ptr(), lang.len(), &mut p)
        };
        match found {
            1 => {
                env.set_float_array_region(&probability, 0, &[p]).map_err(|e| e.to_string())?;
                Ok(env.new_string(message(&lang)).map_err(|e| e.to_string())?.into_raw())
            }
            0 => Ok(ptr::null_mut()),
            _ => Err("tinylid_detect: invalid arguments".into()),
        }
    })();
    or_throw(&mut env, r, ptr::null_mut())
}
