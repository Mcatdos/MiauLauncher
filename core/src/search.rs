//! Buscador de apps: sin acentos, por iniciales ("gm" -> Google Maps),
//! subsecuencias ("wsp" -> WhatsApp), un error de tecleo tolerado y
//! "frecencia" (las apps que más abres y más recientes suben).

use serde::{Deserialize, Serialize};

/// Quita acentos/diacríticos comunes del español y pasa a minúsculas.
pub fn normalize(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars().flat_map(char::to_lowercase) {
        let m = match c {
            'á' | 'à' | 'ä' | 'â' | 'ã' | 'å' => 'a',
            'é' | 'è' | 'ë' | 'ê' => 'e',
            'í' | 'ì' | 'ï' | 'î' => 'i',
            'ó' | 'ò' | 'ö' | 'ô' | 'õ' => 'o',
            'ú' | 'ù' | 'ü' | 'û' => 'u',
            'ñ' => 'n',
            'ç' => 'c',
            c if c.is_alphanumeric() => c,
            _ => ' ',
        };
        out.push(m);
    }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Iniciales de las palabras, separando también CamelCase ("YouTube Music" -> "ytm").
fn initials(raw: &str) -> String {
    let mut out = String::new();
    let mut prev: Option<char> = None;
    for c in raw.chars() {
        let boundary = match prev {
            None => c.is_alphanumeric(),
            Some(p) => (!p.is_alphanumeric() && c.is_alphanumeric()) || (p.is_lowercase() && c.is_uppercase()),
        };
        if boundary {
            out.push_str(&normalize(&c.to_string()));
        }
        prev = Some(c);
    }
    out
}

#[derive(Clone, Debug)]
pub struct Entry {
    pub key: String,
    norm_label: String,
    norm_alt: String, // etiqueta original + paquete
    initials: String,
}

impl Entry {
    pub fn new(key: &str, label: &str, original_label: &str, package: &str) -> Self {
        Entry {
            key: key.to_string(),
            norm_label: normalize(label),
            norm_alt: normalize(&format!("{original_label} {package}")),
            initials: initials(label),
        }
    }
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize)]
pub struct Usage {
    pub count: u32,
    pub last_ms: i64,
}

impl Usage {
    /// Bono de frecencia: log del uso + decaimiento por días sin abrir.
    pub fn boost(&self, now_ms: i64) -> i32 {
        if self.count == 0 {
            return 0;
        }
        let days = ((now_ms - self.last_ms).max(0) as f64) / 86_400_000.0;
        let recency = 1.0 / (1.0 + days / 3.0);
        ((self.count as f64 + 1.0).ln() * 25.0 * (0.5 + recency)) as i32
    }
}

fn is_subsequence(q: &str, text: &str) -> Option<i32> {
    // Devuelve puntuación: más alta cuanto más consecutivos estén los caracteres.
    let mut it = text.chars().enumerate();
    let mut last: Option<usize> = None;
    let mut streak_bonus = 0;
    for qc in q.chars() {
        if qc == ' ' {
            continue;
        }
        loop {
            let (i, tc) = it.next()?;
            if tc == qc {
                if let Some(l) = last {
                    if i == l + 1 {
                        streak_bonus += 8;
                    }
                }
                last = Some(i);
                break;
            }
        }
    }
    Some(100 + streak_bonus)
}

/// Distancia de edición limitada (Damerau con transposiciones) entre `a` y un prefijo de `b`.
fn prefix_edit_distance(a: &str, b: &str) -> usize {
    let a: Vec<char> = a.chars().collect();
    let b: Vec<char> = b.chars().take(a.len() + 1).collect();
    let (n, m) = (a.len(), b.len());
    let mut d = vec![vec![0usize; m + 1]; n + 1];
    for (i, row) in d.iter_mut().enumerate() {
        row[0] = i;
    }
    for j in 0..=m {
        d[0][j] = j;
    }
    for i in 1..=n {
        for j in 1..=m {
            let cost = usize::from(a[i - 1] != b[j - 1]);
            d[i][j] = (d[i - 1][j] + 1).min(d[i][j - 1] + 1).min(d[i - 1][j - 1] + cost);
            if i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1] {
                d[i][j] = d[i][j].min(d[i - 2][j - 2] + 1);
            }
        }
    }
    // Mejor coincidencia contra cualquier prefijo de b (el usuario sigue tecleando).
    (0..=m).map(|j| d[n][j]).min().unwrap_or(n)
}

fn text_score(q: &str, text: &str) -> Option<i32> {
    if text.is_empty() {
        return None;
    }
    if text == q {
        return Some(1000);
    }
    if text.starts_with(q) {
        return Some(850 - (text.len() as i32 - q.len() as i32).min(50));
    }
    if text.split(' ').any(|w| w.starts_with(q)) {
        return Some(650);
    }
    if text.contains(q) {
        return Some(450);
    }
    None
}

pub fn score(q: &str, e: &Entry) -> Option<i32> {
    if q.is_empty() {
        return None;
    }
    let mut best = text_score(q, &e.norm_label);
    if best.is_none() && !q.contains(' ') && e.initials.starts_with(q) && q.len() >= 2 {
        best = Some(550);
    }
    if best.is_none() {
        best = text_score(q, &e.norm_alt).map(|s| s - 150);
    }
    if best.is_none() && q.chars().count() >= 4 {
        let typo = e.norm_label.split(' ').any(|w| prefix_edit_distance(q, w) <= 1);
        if typo {
            best = Some(250);
        }
    }
    if best.is_none() {
        best = is_subsequence(q, &e.norm_label);
    }
    best
}

/// Devuelve las claves ordenadas por relevancia.
pub fn search<'a, F>(query: &str, entries: &'a [Entry], usage: F, now_ms: i64, limit: usize) -> Vec<&'a str>
where
    F: Fn(&str) -> Usage,
{
    let q = normalize(query);
    let mut scored: Vec<(i32, &str)> = entries
        .iter()
        .filter_map(|e| score(&q, e).map(|s| (s + usage(&e.key).boost(now_ms), e.key.as_str())))
        .collect();
    scored.sort_unstable_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(b.1)));
    scored.into_iter().take(limit).map(|(_, k)| k).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn e(label: &str) -> Entry {
        Entry::new(label, label, label, "com.example")
    }

    #[test]
    fn accents_and_initials() {
        let apps = [e("Cámara"), e("Google Maps"), e("WhatsApp"), e("YouTube Music"), e("Calculadora")];
        let none = |_: &str| Usage::default();
        assert_eq!(search("camara", &apps, none, 0, 3)[0], "Cámara");
        assert_eq!(search("gm", &apps, none, 0, 3)[0], "Google Maps");
        assert_eq!(search("ytm", &apps, none, 0, 3)[0], "YouTube Music");
        assert_eq!(search("wsp", &apps, none, 0, 3)[0], "WhatsApp");
        assert_eq!(search("whtasapp", &apps, none, 0, 3)[0], "WhatsApp"); // transposición
        assert_eq!(search("music", &apps, none, 0, 3)[0], "YouTube Music");
    }

    #[test]
    fn frecency_breaks_ties() {
        let apps = [e("Calendario"), e("Calculadora")];
        let usage = |k: &str| if k == "Calendario" { Usage { count: 40, last_ms: 0 } } else { Usage::default() };
        assert_eq!(search("cal", &apps, usage, 0, 2)[0], "Calendario");
    }
}
