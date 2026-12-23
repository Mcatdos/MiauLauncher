//! Contraseña del launcher para abrir apps bloqueadas.
//! Se guarda solo el hash Argon2id (formato PHC), nunca la contraseña.
//! Tras 5 intentos fallidos se bloquea con espera exponencial (30 s, 60 s… máx. 15 min).

use argon2::password_hash::{rand_core::OsRng, PasswordHash, PasswordHasher, PasswordVerifier, SaltString};
use argon2::Argon2;
use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct LockState {
    pub hash: Option<String>,
    #[serde(default)]
    pub failed: u32,
    #[serde(default)]
    pub locked_until_ms: i64,
}

#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct VerifyResult {
    pub ok: bool,
    pub retry_after_ms: i64,
    pub attempts_left: u32,
}

const FREE_ATTEMPTS: u32 = 5;

impl LockState {
    pub fn has_password(&self) -> bool {
        self.hash.is_some()
    }

    /// Cambia la contraseña. Si ya existe una, hay que dar la actual.
    pub fn set_password(&mut self, current: Option<&str>, new: &str, now_ms: i64) -> Result<(), String> {
        if new.chars().count() < 4 {
            return Err("La contraseña debe tener al menos 4 caracteres".into());
        }
        if self.has_password() {
            let cur = current.ok_or("Falta la contraseña actual")?;
            if !self.verify(cur, now_ms).ok {
                return Err("La contraseña actual no coincide".into());
            }
        }
        let salt = SaltString::generate(&mut OsRng);
        let hash = Argon2::default()
            .hash_password(new.as_bytes(), &salt)
            .map_err(|e| e.to_string())?
            .to_string();
        self.hash = Some(hash);
        self.failed = 0;
        self.locked_until_ms = 0;
        Ok(())
    }

    pub fn clear_password(&mut self, current: &str, now_ms: i64) -> Result<(), String> {
        if !self.verify(current, now_ms).ok {
            return Err("Contraseña incorrecta".into());
        }
        self.hash = None;
        Ok(())
    }

    pub fn verify(&mut self, password: &str, now_ms: i64) -> VerifyResult {
        if now_ms < self.locked_until_ms {
            return VerifyResult { ok: false, retry_after_ms: self.locked_until_ms - now_ms, attempts_left: 0 };
        }
        let Some(stored) = self.hash.as_deref() else {
            // Sin contraseña configurada: se permite (la huella sigue funcionando aparte).
            return VerifyResult { ok: true, retry_after_ms: 0, attempts_left: FREE_ATTEMPTS };
        };
        let ok = PasswordHash::new(stored)
            .map(|h| Argon2::default().verify_password(password.as_bytes(), &h).is_ok())
            .unwrap_or(false);
        if ok {
            self.failed = 0;
            self.locked_until_ms = 0;
            return VerifyResult { ok: true, retry_after_ms: 0, attempts_left: FREE_ATTEMPTS };
        }
        self.failed += 1;
        if self.failed >= FREE_ATTEMPTS {
            let exp = (self.failed - FREE_ATTEMPTS).min(5);
            let wait = (30_000i64 << exp).min(15 * 60_000);
            self.locked_until_ms = now_ms + wait;
            VerifyResult { ok: false, retry_after_ms: wait, attempts_left: 0 }
        } else {
            VerifyResult { ok: false, retry_after_ms: 0, attempts_left: FREE_ATTEMPTS - self.failed }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hash_verify_and_backoff() {
        let mut s = LockState::default();
        s.set_password(None, "miau1234", 0).unwrap();
        assert!(s.hash.as_ref().unwrap().starts_with("$argon2id$"));
        assert!(s.verify("miau1234", 0).ok);
        for _ in 0..4 {
            assert!(!s.verify("nop", 0).ok);
        }
        let r = s.verify("nop", 0);
        assert_eq!(r.retry_after_ms, 30_000);
        // Durante la espera ni la correcta pasa.
        assert!(!s.verify("miau1234", 1_000).ok);
        assert!(s.verify("miau1234", 31_000).ok);
        // Cambiar requiere la actual.
        assert!(s.set_password(Some("mal"), "nueva123", 40_000).is_err());
        assert!(s.set_password(Some("miau1234"), "nueva123", 40_000).is_ok());
    }
}
