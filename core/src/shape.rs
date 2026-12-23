//! Formas procedurales para íconos, carpetas y paneles.
//!
//! Cada esquina es un cuarto de superelipse con su propio radio. El exponente controla la curvatura:
//!   0.5 → esquina cóncava (tipo boleto) · 1 → bisel recto · 2 → arco circular
//!   4 → squircle suave (estilo iOS) · 8+ → casi cuadrada
//! Con radio 0.5 en las cuatro esquinas: exponente 2 = círculo, 4 = squircle completo.
//! Se genera un polígono fino que Kotlin convierte en Path y guarda en caché por tamaño.

use std::f32::consts::{FRAC_PI_2, PI};

/// Escribe en `out` los puntos (x, y) del contorno, en sentido horario, para un cuadrado de lado `size`.
/// `radii` = [sup-izq, sup-der, inf-der, inf-izq] como fracción del lado (0..0.5).
pub fn outline(size: f32, radii: [f32; 4], exponent: f32, segs: usize, out: &mut Vec<f32>) {
    out.clear();
    let n = exponent.clamp(0.3, 16.0);
    let segs = segs.clamp(2, 64);
    let p = 2.0 / n;
    let r: Vec<f32> = radii.iter().map(|v| v.clamp(0.0, 0.5) * size).collect();
    // (centro x, centro y, ángulo inicial) de cada esquina, con y hacia abajo.
    let corners = [
        (r[0], r[0], PI),                     // superior izquierda: de izquierda a arriba
        (size - r[1], r[1], 1.5 * PI),        // superior derecha
        (size - r[2], size - r[2], 0.0),      // inferior derecha
        (r[3], size - r[3], FRAC_PI_2),       // inferior izquierda
    ];
    for (i, &(cx, cy, start)) in corners.iter().enumerate() {
        let rad = r[i];
        if rad <= 0.01 {
            out.push(cx);
            out.push(cy);
            continue;
        }
        for k in 0..=segs {
            let t = start + FRAC_PI_2 * k as f32 / segs as f32;
            let (s, c) = t.sin_cos();
            out.push(cx + rad * c.signum() * c.abs().powf(p));
            out.push(cy + rad * s.signum() * s.abs().powf(p));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn circle_and_square() {
        let mut v = Vec::new();
        outline(100.0, [0.5; 4], 2.0, 16, &mut v);
        for pt in v.chunks(2) {
            let d = ((pt[0] - 50.0).powi(2) + (pt[1] - 50.0).powi(2)).sqrt();
            assert!((d - 50.0).abs() < 0.01, "punto fuera del círculo: {d}");
        }
        outline(100.0, [0.0; 4], 2.0, 16, &mut v);
        assert_eq!(v, vec![0.0, 0.0, 100.0, 0.0, 100.0, 100.0, 0.0, 100.0]);
    }

    #[test]
    fn concave_corner_bows_inward() {
        let mut v = Vec::new();
        outline(100.0, [0.25; 4], 0.6, 16, &mut v);
        // El punto medio de la esquina sup-izq queda más hacia la esquina interior que en un bisel.
        let mid = &v[16..18]; // k = 8 de 16
        assert!(mid[0] > 12.5 && mid[1] > 12.5, "{mid:?}");
        assert!(v.iter().all(|c| (0.0..=100.0).contains(c)));
    }
}
