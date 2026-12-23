//! Puente JNI. Contrato con `dev.obed.miaulauncher.Core` (Kotlin `object` con `@JvmStatic external fun`).
//!
//! Los datos estructurados viajan como JSON (pocas llamadas, sin miles de objetos Java);
//! el pager usa tipos primitivos y un FloatArray reutilizado para no generar basura por frame.
//! Cada función atrapa pánicos: un error en Rust nunca tumba el proceso del launcher.

use crate::apk;
use crate::launcher::{now_ms, Edit, Launcher};
use crate::model::{AppInfo, Config, Transition};
use crate::physics::{sheet_transform, Pager, Sheet, SHEET_STRIDE, STRIDE};
use crate::shape;
use jni::objects::{JClass, JFloatArray, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::Mutex;

static STATE: Mutex<Option<Launcher>> = Mutex::new(None);
static PAGER: Mutex<Option<Pager>> = Mutex::new(None);
// Buffer de transformaciones reutilizado entre frames.
static TBUF: Mutex<Vec<f32>> = Mutex::new(Vec::new());
static SHEET: Mutex<Option<Sheet>> = Mutex::new(None);

fn with_sheet<T>(f: impl FnOnce(&mut Sheet) -> T) -> T {
    let mut g = SHEET.lock().unwrap_or_else(|p| p.into_inner());
    f(g.get_or_insert_with(Sheet::default))
}

fn guard<T>(default: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(default)
}

fn with_state<T>(default: T, f: impl FnOnce(&mut Launcher) -> T) -> T {
    let mut g = match STATE.lock() {
        Ok(g) => g,
        Err(p) => p.into_inner(), // un pánico previo no debe bloquear el launcher para siempre
    };
    match g.as_mut() {
        Some(l) => f(l),
        None => default,
    }
}

fn with_pager<T>(_default: T, f: impl FnOnce(&mut Pager) -> T) -> T {
    let mut g = PAGER.lock().unwrap_or_else(|p| p.into_inner());
    let p = g.get_or_insert_with(|| Pager::new(2, true));
    f(p)
}

fn jstr(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(Into::into)
}

fn out(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn to_json<T: serde::Serialize>(v: &T) -> String {
    serde_json::to_string(v).unwrap_or_else(|_| "null".into())
}

fn err_json(msg: impl std::fmt::Display) -> String {
    serde_json::json!({ "ok": false, "error": msg.to_string() }).to_string()
}

fn b(v: bool) -> jboolean {
    if v {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

// ---------------------------------------------------------------- estado

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_init(mut env: JNIEnv, _c: JClass, dir: JString) -> jboolean {
    let Some(dir) = jstr(&mut env, &dir) else { return JNI_FALSE };
    guard(JNI_FALSE, || {
        let mut g = STATE.lock().unwrap_or_else(|p| p.into_inner());
        if g.is_none() {
            *g = Some(Launcher::open(dir));
        }
        JNI_TRUE
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_syncApps(mut env: JNIEnv, _c: JClass, json: JString) {
    let Some(json) = jstr(&mut env, &json) else { return };
    guard((), || {
        if let Ok(apps) = serde_json::from_str::<Vec<AppInfo>>(&json) {
            with_state((), |l| l.sync_apps(apps));
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_homeJson(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = guard("null".into(), || with_state("null".into(), |l| to_json(&l.home_view())));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_drawerJson(mut env: JNIEnv, _c: JClass, tab: jni::sys::jlong) -> jstring {
    let tab = if tab < 0 { None } else { Some(tab as u64) };
    let s = guard("null".into(), || with_state("null".into(), |l| to_json(&l.drawer_view(tab))));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_hiddenJson(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = guard("[]".into(), || with_state("[]".into(), |l| to_json(&l.hidden_apps())));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_allJson(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = guard("[]".into(), || with_state("[]".into(), |l| to_json(&l.all_apps())));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_searchJson(mut env: JNIEnv, _c: JClass, q: JString, limit: jint) -> jstring {
    let q = jstr(&mut env, &q).unwrap_or_default();
    let s = guard("[]".into(), || with_state("[]".into(), |l| to_json(&l.search(&q, limit.max(1) as usize))));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_suggestedJson(mut env: JNIEnv, _c: JClass, limit: jint) -> jstring {
    let s = guard("[]".into(), || with_state("[]".into(), |l| to_json(&l.suggested(limit.max(1) as usize))));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_recentJson(mut env: JNIEnv, _c: JClass, limit: jint) -> jstring {
    let s = guard("[]".into(), || with_state("[]".into(), |l| to_json(&l.recent_installs(limit.max(1) as usize))));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_recordLaunch(mut env: JNIEnv, _c: JClass, key: JString) {
    if let Some(key) = jstr(&mut env, &key) {
        guard((), || with_state((), |l| l.record_launch(&key)));
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_isLocked(mut env: JNIEnv, _c: JClass, key: JString) -> jboolean {
    let Some(key) = jstr(&mut env, &key) else { return JNI_FALSE };
    guard(JNI_FALSE, || with_state(JNI_FALSE, |l| b(l.is_locked(&key))))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_isPackageLocked(mut env: JNIEnv, _c: JClass, pkg: JString) -> jboolean {
    let Some(pkg) = jstr(&mut env, &pkg) else { return JNI_FALSE };
    guard(JNI_FALSE, || with_state(JNI_FALSE, |l| b(l.is_package_locked(&pkg))))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_edit(mut env: JNIEnv, _c: JClass, json: JString) -> jstring {
    let json = jstr(&mut env, &json).unwrap_or_default();
    let s = guard(err_json("pánico en edit"), || match serde_json::from_str::<Edit>(&json) {
        Ok(e) => with_state(err_json("no inicializado"), |l| to_json(&l.apply(e))),
        Err(e) => err_json(format!("Edición inválida: {e}")),
    });
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_configJson(mut env: JNIEnv, _c: JClass) -> jstring {
    let s = guard("{}".into(), || with_state(to_json(&Config::default()), |l| to_json(&l.config)));
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_setConfig(mut env: JNIEnv, _c: JClass, json: JString) -> jstring {
    let json = jstr(&mut env, &json).unwrap_or_default();
    let s = guard(err_json("pánico"), || match serde_json::from_str::<Config>(&json) {
        Ok(mut c) => {
            c.grid_cols = c.grid_cols.clamp(2, 10);
            c.grid_rows = c.grid_rows.clamp(2, 12);
            c.drawer_cols = c.drawer_cols.clamp(3, 8);
            c.dock_slots = c.dock_slots.clamp(0, 7);
            c.icon_size_pct = c.icon_size_pct.clamp(50, 150);
            with_state(err_json("no inicializado"), |l| {
                l.config = c;
                l.save_config();
                r#"{"ok":true}"#.to_string()
            })
        }
        Err(e) => err_json(format!("Configuración inválida: {e}")),
    });
    out(&mut env, s)
}

// ---------------------------------------------------------------- contraseña

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_hasPassword(_env: JNIEnv, _c: JClass) -> jboolean {
    guard(JNI_FALSE, || with_state(JNI_FALSE, |l| b(l.lock.has_password())))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_setPassword(mut env: JNIEnv, _c: JClass, current: JString, new: JString) -> jstring {
    let current = jstr(&mut env, &current);
    let new = jstr(&mut env, &new).unwrap_or_default();
    let s = guard(err_json("pánico"), || {
        with_state(err_json("no inicializado"), |l| {
            let r = l.lock.set_password(current.as_deref(), &new, now_ms());
            l.save_lock();
            match r {
                Ok(()) => r#"{"ok":true}"#.into(),
                Err(e) => err_json(e),
            }
        })
    });
    out(&mut env, s)
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_verifyPassword(mut env: JNIEnv, _c: JClass, pw: JString) -> jstring {
    let pw = jstr(&mut env, &pw).unwrap_or_default();
    let s = guard(err_json("pánico"), || {
        with_state(err_json("no inicializado"), |l| {
            let r = l.lock.verify(&pw, now_ms());
            l.save_lock();
            to_json(&r)
        })
    });
    out(&mut env, s)
}

// ---------------------------------------------------------------- APKs

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_inspectApk(mut env: JNIEnv, _c: JClass, path: JString) -> jstring {
    let path = jstr(&mut env, &path).unwrap_or_default();
    let s = guard(err_json("pánico al leer el APK"), || match apk::inspect(Path::new(&path)) {
        Ok(info) => serde_json::json!({ "ok": true, "info": info }).to_string(),
        Err(e) => err_json(e),
    });
    out(&mut env, s)
}

// ---------------------------------------------------------------- pager

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerConfigure(
    _env: JNIEnv, _c: JClass, count: jint, wrap: jboolean, effect: jint, stiffness: jfloat, damping: jfloat,
) {
    guard((), || {
        with_pager((), |p| p.configure(count.max(1) as usize, wrap != 0, Transition::from_i32(effect), stiffness, damping))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerDragBegin(_env: JNIEnv, _c: JClass) {
    guard((), || with_pager((), |p| p.drag_begin()))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerDragBy(_env: JNIEnv, _c: JClass, delta_pages: jfloat) {
    guard((), || with_pager((), |p| p.drag_by(delta_pages)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerRelease(_env: JNIEnv, _c: JClass, velocity: jfloat) {
    guard((), || with_pager((), |p| p.release(velocity)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerSnapTo(_env: JNIEnv, _c: JClass, page: jint, animate: jboolean) {
    guard((), || with_pager((), |p| p.snap_to(page.max(0) as usize, animate != 0)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerStep(_env: JNIEnv, _c: JClass, dt: jfloat) -> jboolean {
    guard(JNI_FALSE, || with_pager(JNI_FALSE, |p| b(p.step(dt))))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerPosition(_env: JNIEnv, _c: JClass) -> jfloat {
    guard(0.0, || with_pager(0.0, |p| p.position()))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerCurrentPage(_env: JNIEnv, _c: JClass) -> jint {
    guard(0, || with_pager(0, |p| p.current_page() as jint))
}

/// Llena `out` (tamaño >= páginas * 9) con [tx, ty, scale, alpha, rotY, rot, pivotX, pivotY, visible] por página.
#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_pagerTransforms(
    env: JNIEnv, _c: JClass, width: jfloat, height: jfloat, out_arr: JFloatArray,
) {
    guard((), || {
        let mut buf = TBUF.lock().unwrap_or_else(|p| p.into_inner());
        let n = with_pager(0, |p| {
            let n = p.count() * STRIDE;
            buf.resize(n, 0.0);
            p.transforms(width, height, &mut buf);
            n
        });
        let len = env.get_array_length(&out_arr).unwrap_or(0) as usize;
        let n = n.min(len);
        let _ = env.set_float_array_region(&out_arr, 0, &buf[..n]);
    })
}

// ---------------------------------------------------------------- cajón superpuesto

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetConfigure(_env: JNIEnv, _c: JClass, stiffness: jfloat, damping: jfloat) {
    guard((), || with_sheet(|s| s.configure(stiffness, damping)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetDragBegin(_env: JNIEnv, _c: JClass) {
    guard((), || with_sheet(|s| s.drag_begin()))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetDragBy(_env: JNIEnv, _c: JClass, delta: jfloat) {
    guard((), || with_sheet(|s| s.drag_by(delta)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetRelease(_env: JNIEnv, _c: JClass, velocity: jfloat) {
    guard((), || with_sheet(|s| s.release(velocity)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetSnap(_env: JNIEnv, _c: JClass, open: jboolean, animate: jboolean) {
    guard((), || with_sheet(|s| s.snap(open != 0, animate != 0)))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetStep(_env: JNIEnv, _c: JClass, dt: jfloat) -> jboolean {
    guard(JNI_FALSE, || with_sheet(|s| b(s.step(dt))))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetPosition(_env: JNIEnv, _c: JClass) -> jfloat {
    guard(0.0, || with_sheet(|s| s.position()))
}

#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetIsOpen(_env: JNIEnv, _c: JClass) -> jboolean {
    guard(JNI_FALSE, || with_sheet(|s| b(s.is_open())))
}

/// Llena `out` (>= 9 floats) con la transformación del cajón para la posición actual.
#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_sheetTransform(
    env: JNIEnv, _c: JClass, style: jint, dir: jint, width: jfloat, height: jfloat, out_arr: JFloatArray,
) {
    guard((), || {
        let p = with_sheet(|s| s.position());
        let t = sheet_transform(style, dir, p, width, height);
        let len = env.get_array_length(&out_arr).unwrap_or(0) as usize;
        let _ = env.set_float_array_region(&out_arr, 0, &t[..SHEET_STRIDE.min(len)]);
    })
}

// ---------------------------------------------------------------- formas procedurales

/// Contorno de la forma de ícono. Devuelve cuántos floats (x, y) escribió en `out`.
#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_shapeOutline(
    env: JNIEnv, _c: JClass, size: jfloat, tl: jfloat, tr: jfloat, br: jfloat, bl: jfloat, exponent: jfloat, segs: jint, out_arr: JFloatArray,
) -> jint {
    guard(0, || {
        let mut v = Vec::with_capacity(4 * (segs.max(2) as usize + 1) * 2);
        shape::outline(size, [tl, tr, br, bl], exponent, segs.max(2) as usize, &mut v);
        let len = env.get_array_length(&out_arr).unwrap_or(0) as usize;
        let n = v.len().min(len);
        let _ = env.set_float_array_region(&out_arr, 0, &v[..n]);
        n as jint
    })
}

/// Escribe al disco lo pendiente (Kotlin lo llama al pasar a segundo plano).
#[no_mangle]
pub extern "system" fn Java_dev_obed_miaulauncher_Core_flush(_env: JNIEnv, _c: JClass) {
    guard((), crate::store::flush);
}
