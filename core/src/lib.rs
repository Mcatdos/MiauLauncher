//! MiauLauncher core.
//!
//! Todo lo que no depende de las APIs Java de Android vive aquí:
//! - `model`    : páginas, carpetas, widgets, cajones, grupos, personalización por app
//! - `launcher` : estado global y operaciones de edición (con persistencia)
//! - `search`   : buscador difuso con acentos, iniciales, tolerancia a errores y frecencia
//! - `physics`  : pager continuo con resortes + efectos de transición (scroll infinito)
//! - `lock`     : contraseña con Argon2id y bloqueo progresivo por intentos fallidos
//! - `apk`      : lector de APK / XAPK / APKS (AndroidManifest binario) para el instalador
//! - `jni_api`  : puente JNI que usa la capa Kotlin

pub mod apk;
pub mod jni_api;
pub mod launcher;
pub mod lock;
pub mod model;
pub mod physics;
pub mod search;
pub mod shape;
pub mod store;
