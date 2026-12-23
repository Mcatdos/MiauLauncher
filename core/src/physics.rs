//! Pager continuo con física de resorte.
//!
//! Las páginas del escritorio y el cajón de apps forman una sola tira:
//! [pág 0][pág 1]…[pág N-1][cajón]. Con `wrap = true` la tira es circular,
//! así que del cajón pasas a la primera página y viceversa (scroll infinito).
//!
//! Kotlin solo manda el arrastre y la velocidad del dedo; Rust integra el
//! resorte y calcula la transformación de cada página para el efecto elegido.
//! Una sola llamada JNI por frame llena un FloatArray reutilizado (cero basura).

use crate::model::Transition;

/// Floats por página en el arreglo de transformaciones.
pub const STRIDE: usize = 9;
// [translationX, translationY, scale, alpha, rotationY, rotation, pivotX, pivotY, visible]

#[derive(Clone, Debug)]
pub struct Pager {
    count: usize,
    wrap: bool,
    pub effect: Transition,
    stiffness: f32,
    damping_ratio: f32,
    pos: f32,
    vel: f32,
    target: f32,
    dragging: bool,
    drag_raw: f32,
    drag_start_page: f32,
    animating: bool,
}

impl Pager {
    pub fn new(count: usize, wrap: bool) -> Self {
        Pager {
            count: count.max(1),
            wrap,
            effect: Transition::Slide,
            stiffness: 420.0,
            damping_ratio: 0.86,
            pos: 0.0,
            vel: 0.0,
            target: 0.0,
            dragging: false,
            drag_raw: 0.0,
            drag_start_page: 0.0,
            animating: false,
        }
    }

    pub fn configure(&mut self, count: usize, wrap: bool, effect: Transition, stiffness: f32, damping_ratio: f32) {
        let page = self.current_page();
        self.count = count.max(1);
        self.wrap = wrap && self.count > 1;
        self.effect = effect;
        self.stiffness = stiffness.clamp(50.0, 3000.0);
        self.damping_ratio = damping_ratio.clamp(0.3, 2.0);
        self.pos = page.min(self.count - 1) as f32;
        self.target = self.pos;
        self.vel = 0.0;
        self.animating = false;
    }

    pub fn count(&self) -> usize {
        self.count
    }

    fn max_pos(&self) -> f32 {
        (self.count - 1) as f32
    }

    /// Posición "visual" en [0, count).
    pub fn position(&self) -> f32 {
        if self.wrap {
            self.pos.rem_euclid(self.count as f32)
        } else {
            self.pos
        }
    }

    pub fn current_page(&self) -> usize {
        let p = self.position().round() as i64;
        p.rem_euclid(self.count as i64) as usize
    }

    pub fn is_animating(&self) -> bool {
        self.animating || self.dragging
    }

    pub fn drag_begin(&mut self) {
        self.dragging = true;
        self.animating = false;
        self.vel = 0.0;
        self.drag_raw = self.pos;
        self.drag_start_page = self.pos.round();
    }

    /// `delta_pages` = desplazamiento del dedo en páginas (positivo => hacia la derecha en la tira).
    pub fn drag_by(&mut self, delta_pages: f32) {
        if !self.dragging {
            self.drag_begin();
        }
        self.drag_raw += delta_pages;
        self.pos = if self.wrap {
            self.drag_raw
        } else {
            rubber_band(self.drag_raw, 0.0, self.max_pos())
        };
    }

    /// Fin del arrastre. `velocity` en páginas/segundo.
    pub fn release(&mut self, velocity: f32) {
        self.dragging = false;
        let start = self.drag_start_page;
        let fling = 0.35; // umbral de "lanzamiento"
        let mut target = if velocity > fling {
            self.pos.ceil()
        } else if velocity < -fling {
            self.pos.floor()
        } else {
            self.pos.round()
        };
        // Como Nova: un lanzamiento mueve como máximo una página.
        target = target.clamp(start - 1.0, start + 1.0);
        if !self.wrap {
            target = target.clamp(0.0, self.max_pos());
        }
        self.vel = velocity;
        self.target = target;
        self.animating = true;
    }

    /// Ir a una página (en modo circular por el camino más corto).
    pub fn snap_to(&mut self, page: usize, animate: bool) {
        let page = page.min(self.count - 1) as f32;
        let target = if self.wrap {
            self.pos + wrapped_delta(page - self.pos, self.count as f32)
        } else {
            page
        };
        self.dragging = false;
        if animate {
            self.target = target;
            self.animating = true;
        } else {
            self.pos = target;
            self.target = target;
            self.vel = 0.0;
            self.animating = false;
        }
    }

    /// Avanza la simulación `dt` segundos. Devuelve true si sigue en movimiento.
    pub fn step(&mut self, dt: f32) -> bool {
        if self.dragging {
            return true;
        }
        if !self.animating {
            return false;
        }
        let dt = dt.clamp(0.0, 0.05); // evita saltos si se perdió un frame
        let k = self.stiffness;
        let c = 2.0 * self.damping_ratio * k.sqrt(); // masa = 1
        // Sub-pasos fijos a 1/480 s: estable a 60, 90 o 120 Hz.
        let mut remaining = dt;
        while remaining > 0.0 {
            let h = remaining.min(1.0 / 480.0);
            let accel = -k * (self.pos - self.target) - c * self.vel;
            self.vel += accel * h; // Euler semi-implícito
            self.pos += self.vel * h;
            remaining -= h;
        }
        if (self.pos - self.target).abs() < 0.0005 && self.vel.abs() < 0.01 {
            self.pos = self.target;
            if self.wrap {
                // Normaliza para que el número no crezca sin fin al dar vueltas.
                let n = self.count as f32;
                self.pos = self.pos.rem_euclid(n);
                self.target = self.pos;
            }
            self.vel = 0.0;
            self.animating = false;
        }
        self.animating
    }

    /// Distancia (en páginas) de la página `i` respecto a la vista actual.
    pub fn offset_of(&self, i: usize) -> f32 {
        let d = i as f32 - self.position();
        if self.wrap {
            wrapped_delta(d, self.count as f32)
        } else {
            d
        }
    }

    /// Llena `out` (len >= count*STRIDE) con la transformación de cada página.
    pub fn transforms(&self, width: f32, height: f32, out: &mut [f32]) {
        for i in 0..self.count {
            let d = self.offset_of(i);
            let t = page_transform(self.effect, d, width, height);
            let base = i * STRIDE;
            if base + STRIDE <= out.len() {
                out[base..base + STRIDE].copy_from_slice(&t);
            }
        }
    }
}

/// Lleva una diferencia al rango [-n/2, n/2).
pub fn wrapped_delta(d: f32, n: f32) -> f32 {
    let mut r = (d + n / 2.0).rem_euclid(n) - n / 2.0;
    if r < -n / 2.0 {
        r += n;
    }
    r
}

fn rubber_band(x: f32, min: f32, max: f32) -> f32 {
    let resist = |over: f32| (1.0 - 1.0 / (over * 0.9 + 1.0)) * 0.35;
    if x < min {
        min - resist(min - x)
    } else if x > max {
        max + resist(x - max)
    } else {
        x
    }
}

/// d = posición relativa de la página (0 = centrada, -1 = a la izquierda, +1 = a la derecha).
pub fn page_transform(effect: Transition, d: f32, w: f32, h: f32) -> [f32; STRIDE] {
    let visible = if d.abs() < 1.0 { 1.0 } else { 0.0 };
    let a = d.abs().min(1.0);
    let (mut tx, mut ty, mut scale, mut alpha, mut rot_y, mut rot, mut px, mut py) =
        (d * w, 0.0, 1.0, 1.0, 0.0, 0.0, w / 2.0, h / 2.0);
    match effect {
        Transition::Slide => {}
        Transition::Cube => {
            rot_y = -d * 90.0;
            px = if d < 0.0 { w } else { 0.0 };
        }
        Transition::Depth => {
            scale = 1.0 - 0.18 * a;
            alpha = 1.0 - 0.6 * a;
        }
        Transition::Fade => {
            tx = d * w * 0.15; // casi no se desplaza, solo se desvanece
            alpha = 1.0 - a;
        }
        Transition::Stack => {
            if d > 0.0 {
                tx = 0.0;
                scale = 1.0 - 0.25 * a;
                alpha = 1.0 - a;
            }
        }
        Transition::Rotate => {
            rot = d * 18.0;
            px = w / 2.0;
            py = h * 1.2;
            ty = a * h * 0.02;
        }
        Transition::Flip => {
            tx = 0.0;
            rot_y = d * 180.0;
            alpha = if a < 0.5 { 1.0 } else { 0.0 };
        }
    }
    [tx, ty, scale, alpha, rot_y, rot, px, py, visible]
}

// ======================================================================
// Cajón superpuesto (sale de abajo, arriba, izquierda o derecha)
// ======================================================================

/// Resorte 1D: 0 = cerrado, 1 = abierto. Sigue al dedo con rebote elástico en los extremos.
#[derive(Clone, Debug)]
pub struct Sheet {
    pos: f32,
    raw: f32,
    vel: f32,
    target: f32,
    stiffness: f32,
    damping_ratio: f32,
    dragging: bool,
    animating: bool,
}

impl Default for Sheet {
    fn default() -> Self {
        Sheet { pos: 0.0, raw: 0.0, vel: 0.0, target: 0.0, stiffness: 380.0, damping_ratio: 0.9, dragging: false, animating: false }
    }
}

impl Sheet {
    pub fn configure(&mut self, stiffness: f32, damping_ratio: f32) {
        self.stiffness = stiffness.clamp(50.0, 3000.0);
        self.damping_ratio = damping_ratio.clamp(0.3, 2.0);
    }
    pub fn position(&self) -> f32 {
        self.pos
    }
    pub fn is_open(&self) -> bool {
        self.target > 0.5
    }
    pub fn drag_begin(&mut self) {
        self.dragging = true;
        self.animating = false;
        self.vel = 0.0;
        self.raw = self.pos;
    }
    /// `delta` en fracción de la pantalla (positivo = abrir).
    pub fn drag_by(&mut self, delta: f32) {
        if !self.dragging {
            self.drag_begin();
        }
        self.raw += delta;
        self.pos = rubber_band(self.raw, 0.0, 1.0);
    }
    /// `velocity` en fracciones de pantalla por segundo (positivo = abrir).
    pub fn release(&mut self, velocity: f32) {
        self.dragging = false;
        self.target = if velocity > 0.6 {
            1.0
        } else if velocity < -0.6 {
            0.0
        } else if self.pos > 0.45 {
            1.0
        } else {
            0.0
        };
        self.vel = velocity;
        self.animating = true;
    }
    pub fn snap(&mut self, open: bool, animate: bool) {
        self.dragging = false;
        self.target = if open { 1.0 } else { 0.0 };
        if animate {
            self.animating = true;
        } else {
            self.pos = self.target;
            self.vel = 0.0;
            self.animating = false;
        }
    }
    pub fn step(&mut self, dt: f32) -> bool {
        if self.dragging {
            return true;
        }
        if !self.animating {
            return false;
        }
        let dt = dt.clamp(0.0, 0.05);
        let k = self.stiffness;
        let c = 2.0 * self.damping_ratio * k.sqrt();
        let mut rem = dt;
        while rem > 0.0 {
            let h = rem.min(1.0 / 480.0);
            self.vel += (-k * (self.pos - self.target) - c * self.vel) * h;
            self.pos += self.vel * h;
            rem -= h;
        }
        if (self.pos - self.target).abs() < 0.0008 && self.vel.abs() < 0.01 {
            self.pos = self.target;
            self.vel = 0.0;
            self.animating = false;
        }
        self.animating
    }
}

pub const SHEET_STRIDE: usize = 9;

/// Transformación del cajón para la posición `p` (puede pasar de 1 con rebote).
/// dir: 0 abajo, 1 arriba, 2 izquierda, 3 derecha. style: 0 slide, 1 zoom, 2 reveal, 3 fade, 4 pop.
/// Devuelve [tx, ty, scale, alpha, reveal(0..1, -1 = sin recorte), homeScale, homeAlpha, blur(0..1), scrim(0..1)].
pub fn sheet_transform(style: i32, dir: i32, p: f32, w: f32, h: f32) -> [f32; SHEET_STRIDE] {
    let q = p.clamp(0.0, 1.0);
    let (ax, ay) = match dir {
        1 => (0.0, -h),
        2 => (-w, 0.0),
        3 => (w, 0.0),
        _ => (0.0, h),
    };
    let off = |f: f32| ((1.0 - p) * ax * f, (1.0 - p) * ay * f);
    let (tx, ty, scale, alpha, reveal) = match style {
        1 => {
            let (x, y) = off(0.18);
            (x, y, 0.86 + 0.14 * p, (q * 1.4).min(1.0), -1.0)
        }
        2 => (0.0, 0.0, 1.0, 1.0, q),
        3 => {
            let (x, y) = off(0.06);
            (x, y, 0.96 + 0.04 * p, q, -1.0)
        }
        4 => {
            let (x, y) = off(0.10);
            (x, y, 0.62 + 0.38 * p, (q * 2.0).min(1.0), -1.0)
        }
        _ => {
            let (x, y) = off(1.0);
            (x, y, 1.0, 1.0, -1.0)
        }
    };
    [tx, ty, scale, alpha, reveal, 1.0 - 0.07 * q, 1.0 - 0.55 * q, q, q]
}

#[cfg(test)]
mod tests {
    use super::*;

    fn settle(p: &mut Pager) {
        for _ in 0..600 {
            if !p.step(1.0 / 120.0) {
                break;
            }
        }
    }

    #[test]
    fn wraps_from_drawer_to_first_page() {
        // 3 páginas + cajón = 4. Estamos en el cajón (3) y deslizamos hacia la "siguiente".
        let mut p = Pager::new(4, true);
        p.snap_to(3, false);
        p.drag_begin();
        p.drag_by(0.6);
        p.release(2.0);
        settle(&mut p);
        assert_eq!(p.current_page(), 0);
        assert!(!p.is_animating());
    }

    #[test]
    fn no_wrap_clamps_and_rubber_bands() {
        let mut p = Pager::new(3, false);
        p.drag_begin();
        p.drag_by(-0.8);
        assert!(p.position() > -0.35 && p.position() < 0.0);
        p.release(-3.0);
        settle(&mut p);
        assert_eq!(p.current_page(), 0);
    }

    #[test]
    fn shortest_path_snap() {
        let mut p = Pager::new(5, true);
        p.snap_to(0, false);
        p.snap_to(4, true); // debe ir hacia atrás (-1), no 4 páginas adelante
        assert!((p.target - -1.0).abs() < 1e-4);
        settle(&mut p);
        assert_eq!(p.current_page(), 4);
    }

    #[test]
    fn sheet_follows_finger_and_settles() {
        let mut s = Sheet::default();
        s.drag_begin();
        s.drag_by(0.3);
        assert!((s.position() - 0.3).abs() < 1e-5);
        s.release(1.5); // lanzamiento hacia arriba: abre aunque vaya en 30 %
        for _ in 0..600 {
            if !s.step(1.0 / 120.0) {
                break;
            }
        }
        assert!(s.is_open() && (s.position() - 1.0).abs() < 1e-3);
        // Pasarse del tope rebota elástico, no se va al infinito.
        s.drag_begin();
        s.drag_by(2.0);
        assert!(s.position() < 1.4);
        let t = sheet_transform(0, 0, 0.0, 720.0, 1600.0);
        assert_eq!(t[1], 1600.0); // cerrado: fuera de pantalla por abajo
    }

    #[test]
    fn transforms_fill_buffer() {
        let mut p = Pager::new(4, true);
        p.effect = Transition::Cube;
        let mut buf = vec![0.0; 4 * STRIDE];
        p.transforms(720.0, 1600.0, &mut buf);
        assert_eq!(buf[8], 1.0); // página 0 visible
        assert_eq!(buf[STRIDE * 2 + 8], 0.0); // página 2 fuera
    }
}
