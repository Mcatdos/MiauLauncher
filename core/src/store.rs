//! Persistencia JSON con escritura atómica (archivo temporal + rename), en segundo plano.
//!
//! En memoria eMMC un `fsync` puede tardar decenas de milisegundos: si se hiciera en el hilo de la
//! interfaz, cada edición o cada app abierta daría un tirón. Por eso `save` solo serializa (rápido)
//! y entrega los bytes a un hilo escritor que agrupa las escrituras: si llegan varias versiones del
//! mismo archivo antes de escribir, solo se escribe la última. Un cierre forzado nunca deja un
//! archivo a medias (tmp + rename).

use serde::{de::DeserializeOwned, Serialize};
use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Condvar, Mutex, OnceLock};
use std::thread;

pub fn load<T: DeserializeOwned + Default>(path: &Path) -> T {
    match fs::read(path) {
        Ok(bytes) => serde_json::from_slice(&bytes).unwrap_or_else(|_| {
            // Archivo dañado: se respalda y se arranca con valores por defecto.
            let _ = fs::rename(path, path.with_extension("json.corrupt"));
            T::default()
        }),
        Err(_) => T::default(),
    }
}

struct Writer {
    pending: Mutex<(HashMap<PathBuf, Vec<u8>>, usize)>, // (cola, escrituras en curso)
    cv: Condvar,
}

fn writer() -> &'static Writer {
    static W: OnceLock<&'static Writer> = OnceLock::new();
    W.get_or_init(|| {
        let w: &'static Writer = Box::leak(Box::new(Writer { pending: Mutex::new((HashMap::new(), 0)), cv: Condvar::new() }));
        thread::Builder::new()
            .name("miau-store".into())
            .spawn(move || loop {
                let batch: Vec<(PathBuf, Vec<u8>)> = {
                    let mut g = w.pending.lock().unwrap_or_else(|p| p.into_inner());
                    while g.0.is_empty() {
                        g = w.cv.wait(g).unwrap_or_else(|p| p.into_inner());
                    }
                    let b: Vec<_> = g.0.drain().collect();
                    g.1 = b.len();
                    b
                };
                for (p, bytes) in batch {
                    let _ = write_atomic(&p, &bytes);
                }
                let mut g = w.pending.lock().unwrap_or_else(|p| p.into_inner());
                g.1 = 0;
                w.cv.notify_all();
            })
            .expect("hilo de guardado");
        w
    })
}

fn write_atomic(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension("json.tmp");
    {
        let mut f = fs::File::create(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()?;
    }
    fs::rename(tmp, path)
}

/// Guarda en segundo plano (no bloquea al que llama).
pub fn save<T: Serialize>(path: &Path, value: &T) -> std::io::Result<()> {
    let bytes = serde_json::to_vec(value)?;
    let w = writer();
    let mut g = w.pending.lock().unwrap_or_else(|p| p.into_inner());
    g.0.insert(path.to_path_buf(), bytes);
    w.cv.notify_all();
    Ok(())
}

/// Guarda ya, esperando a que llegue al disco (datos de seguridad).
pub fn save_now<T: Serialize>(path: &Path, value: &T) -> std::io::Result<()> {
    let bytes = serde_json::to_vec(value)?;
    {
        let w = writer();
        let mut g = w.pending.lock().unwrap_or_else(|p| p.into_inner());
        g.0.remove(path);
    }
    write_atomic(path, &bytes)
}

/// Espera a que se escriba todo lo pendiente (al pasar a segundo plano y en pruebas).
pub fn flush() {
    let w = writer();
    let mut g = w.pending.lock().unwrap_or_else(|p| p.into_inner());
    while !g.0.is_empty() || g.1 > 0 {
        g = w.cv.wait(g).unwrap_or_else(|p| p.into_inner());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn coalesces_and_flushes() {
        let dir = std::env::temp_dir().join(format!("miau-store-{}", std::process::id()));
        let p = dir.join("x.json");
        for i in 0..50u32 {
            save(&p, &i).unwrap();
        }
        flush();
        let v: u32 = load(&p);
        assert_eq!(v, 49);
        let _ = fs::remove_dir_all(dir);
    }
}
