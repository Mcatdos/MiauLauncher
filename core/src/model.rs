//! Modelo de datos del launcher. Todo se serializa a JSON tal cual
//! (lo lee Kotlin y lo guarda `store`).

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Identificador estable de una app: "paquete/actividad".
pub type AppKey = String;

/// App instalada, tal como la reporta LauncherApps desde Kotlin.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct AppInfo {
    pub key: AppKey,
    pub package: String,
    pub label: String,
    #[serde(default)]
    pub install_time: i64,
}

/// Personalización visual por app (no toca la app real).
#[derive(Clone, Debug, Default, Serialize, Deserialize, PartialEq)]
pub struct AppCustom {
    #[serde(default)]
    pub label: Option<String>,
    #[serde(default)]
    pub icon_path: Option<String>,
    #[serde(default)]
    pub hidden: bool,
    #[serde(default)]
    pub locked: bool,
}

impl AppCustom {
    pub fn is_empty(&self) -> bool {
        *self == AppCustom::default()
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum WidgetKind {
    /// Widget real de Android (AppWidgetHost).
    Android { app_widget_id: i32, provider: String },
    /// Widgets propios, por si una app no ofrece widget o se quiere algo ligero.
    Clock {
        #[serde(default = "default_clock_style")]
        style: String,
    },
    Notifications,
    Messages,
    /// Un dispositivo de Google Home (luz, enchufe…).
    HomeDevice { device_id: String, name: String },
    /// Panel con todos los dispositivos de Google Home.
    HomeDevices,
}

fn default_clock_style() -> String {
    "digital".into()
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Item {
    App {
        key: AppKey,
    },
    Folder {
        id: u64,
        name: String,
        apps: Vec<AppKey>,
        #[serde(default)]
        color: Option<u32>,
    },
    Widget {
        id: u64,
        kind: WidgetKind,
    },
    /// Acceso directo a un archivo (content:// con permiso persistente).
    File {
        id: u64,
        uri: String,
        name: String,
        mime: String,
        #[serde(default)]
        icon_path: Option<String>,
    },
}

impl Item {
    pub fn id(&self) -> Option<u64> {
        match self {
            Item::Folder { id, .. } | Item::Widget { id, .. } | Item::File { id, .. } => Some(*id),
            Item::App { .. } => None,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct Placed {
    pub item: Item,
    pub x: u8,
    pub y: u8,
    #[serde(default = "one")]
    pub w: u8,
    #[serde(default = "one")]
    pub h: u8,
}

fn one() -> u8 {
    1
}

impl Placed {
    pub fn overlaps(&self, x: u8, y: u8, w: u8, h: u8) -> bool {
        self.x < x + w && x < self.x + self.w && self.y < y + h && y < self.y + self.h
    }
    pub fn contains(&self, x: u8, y: u8) -> bool {
        self.overlaps(x, y, 1, 1)
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, PartialEq)]
pub struct Page {
    pub items: Vec<Placed>,
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum SortMode {
    #[default]
    Alphabetical,
    Custom,
    MostUsed,
    Recent,
}

/// Grupo dentro de un cajón (sección/carpeta del cajón).
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct DrawerGroup {
    pub id: u64,
    pub name: String,
    pub apps: Vec<AppKey>,
    #[serde(default)]
    pub color: Option<u32>,
    #[serde(default)]
    pub collapsed: bool,
}

/// Un cajón (pestaña del cajón de apps). `include = None` => todas las apps.
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct DrawerTab {
    pub id: u64,
    pub name: String,
    #[serde(default)]
    pub sort: SortMode,
    #[serde(default)]
    pub include: Option<Vec<AppKey>>,
    /// Orden manual (usado cuando sort == Custom).
    #[serde(default)]
    pub order: Vec<AppKey>,
    #[serde(default)]
    pub groups: Vec<DrawerGroup>,
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct Layout {
    pub pages: Vec<Page>,
    pub dock: Vec<Item>,
    pub tabs: Vec<DrawerTab>,
    #[serde(default)]
    pub custom: HashMap<AppKey, AppCustom>,
    #[serde(default)]
    pub home_page: usize,
    #[serde(default = "first_id")]
    pub next_id: u64,
    /// Apps ya vistas, para detectar instalaciones nuevas.
    #[serde(default)]
    pub known: std::collections::BTreeSet<AppKey>,
}

fn first_id() -> u64 {
    100
}

impl Default for Layout {
    fn default() -> Self {
        Layout {
            pages: vec![Page {
                items: vec![Placed {
                    item: Item::Widget {
                        id: 1,
                        kind: WidgetKind::Clock {
                            style: default_clock_style(),
                        },
                    },
                    x: 0,
                    y: 0,
                    w: 4,
                    h: 2,
                }],
            }],
            dock: vec![],
            tabs: vec![DrawerTab {
                id: 2,
                name: "Todas".into(),
                sort: SortMode::Alphabetical,
                include: None,
                order: vec![],
                groups: vec![],
            }],
            custom: HashMap::new(),
            home_page: 0,
            next_id: first_id(),
            known: Default::default(),
        }
    }
}

impl Layout {
    pub fn alloc_id(&mut self) -> u64 {
        let id = self.next_id;
        self.next_id += 1;
        id
    }
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Transition {
    #[default]
    Slide,
    Cube,
    Depth,
    Fade,
    Stack,
    Rotate,
    Flip,
}

impl Transition {
    pub fn from_i32(v: i32) -> Self {
        match v {
            1 => Transition::Cube,
            2 => Transition::Depth,
            3 => Transition::Fade,
            4 => Transition::Stack,
            5 => Transition::Rotate,
            6 => Transition::Flip,
            _ => Transition::Slide,
        }
    }
    pub fn as_i32(self) -> i32 {
        self as i32
    }
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum IconShape {
    #[default]
    System,
    Circle,
    Squircle,
    RoundedSquare,
    Square,
    Teardrop,
}

/// Configuración visual y de comportamiento (muchísima personalización).
/// Los colores son ARGB (u32). Las medidas en dp salvo que se indique.
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Config {
    // ---- Escritorio
    pub grid_cols: u8,
    pub grid_rows: u8,
    pub dock_slots: u8,
    pub show_dock: bool,
    pub dock_bg: u32,
    pub dock_radius: f32,
    pub page_indicator: String, // "dots" | "line" | "none"
    pub status_bar_visible: bool,
    pub wallpaper_dim: f32,
    pub show_badges: bool,
    pub badge_color: u32,
    // ---- Íconos
    pub icon_size_pct: u8,
    pub drawer_icon_size_pct: u8,
    /// "system" usa la forma del sistema; cualquier otro valor usa la forma procedural.
    pub icon_shape: String,
    pub shape_tl: f32, // radios por esquina, fracción del tamaño (0..0.5)
    pub shape_tr: f32,
    pub shape_br: f32,
    pub shape_bl: f32,
    /// Curvatura de las esquinas (superelipse): <1 cóncava, 1 bisel, 2 redonda, 4 squircle, 8+ casi recta.
    pub shape_exponent: f32,
    pub icon_inner_scale: f32,
    pub icon_force_shape: bool,
    pub icon_bg_color: u32,
    pub icon_outline_width: f32,
    pub icon_outline_color: u32,
    pub icon_shadow: bool,
    // ---- Texto
    pub show_labels_home: bool,
    pub label_size_sp: f32,
    pub label_color: u32,
    pub label_shadow: bool,
    pub label_font: String,
    pub label_font_path: Option<String>,
    pub label_bold: bool,
    pub label_italic: bool,
    pub label_spacing: f32,
    pub ui_font: String,
    pub ui_font_path: Option<String>,
    pub ui_bold: bool,
    // ---- Cajón
    /// "pager" (página lateral con scroll infinito) | "bottom" | "top" | "left" | "right"
    pub drawer_mode: String,
    /// "slide" | "zoom" | "reveal" | "fade" | "pop"
    pub drawer_open_anim: String,
    pub drawer_cols: u8,
    pub show_labels_drawer: bool,
    pub drawer_bg: u32,
    pub drawer_label_color: u32,
    pub drawer_text_color: u32,
    pub drawer_corner_radius: f32,
    pub drawer_row_spacing: f32,
    pub drawer_padding: f32,
    pub drawer_blur: bool,
    pub drawer_depth: bool,
    pub drawer_stagger: bool,
    pub show_search_bar: bool,
    pub search_position: String, // "top" | "bottom"
    pub search_bg: u32,
    pub show_tabs: bool,
    pub tab_style: String, // "pill" | "underline" | "text"
    pub tab_active_color: u32,
    pub tab_inactive_color: u32,
    pub accent: u32,
    // ---- Carpetas y grupos
    pub folder_bg: u32,
    pub folder_corner_radius: f32,
    pub folder_columns: u8,
    // ---- Animación
    pub transition: Transition,
    pub infinite_scroll: bool,
    pub spring_stiffness: f32,
    pub spring_damping: f32,
    pub open_anim_ms: u16,
    /// "system" | "zoom" | "reveal" | "slide_up" | "fade" | "pop" | "none"
    pub app_open_anim: String,
    pub haptics: bool,
    pub page_haptics: bool,
    // ---- Gestos
    pub swipe_down: String,
    pub swipe_up: String,
    pub double_tap: String,
    // ---- Bloqueo
    pub lock_grace_seconds: u32,
    pub prefer_biometric: bool,
    // ---- Automatismos
    pub auto_add_new_apps_to_home: bool,
    // ---- Apariencia espacial (v0.3)
    /// "light" | "dark" | "glass" | "tinted"
    pub icon_theme: String,
    /// Color del tintado dinámico (ARGB).
    pub icon_tint: u32,
    /// Opacidad del velo de los paneles de cristal (0.4..1.6, 1 = estándar).
    pub glass_intensity: f32,
    /// Versión del aspecto aplicada; al subir se aplican los valores nuevos una sola vez.
    pub look_version: u32,
    // ---- Estilo (v0.4)
    /// "ios" (espacial) | "classic" (estilo Nova de la 0.2)
    pub ui_style: String,
    /// Clásico: paneles de cristal (dock, carpetas, cajón, menús).
    pub classic_glass: bool,
    /// Clásico: interacción iOS (menú Haptic Touch, modo edición, Spotlight al deslizar abajo).
    pub classic_ios_motion: bool,
    /// Desenfocar los íconos de detrás al abrir menús (lo más costoso para la GPU).
    pub blur_content: bool,
    /// Cómo se escribe el secreto del bloqueo de apps: "password", "pin" o "pattern".
    pub lock_type: String,
    /// Natsuki paseando detrás de los íconos del escritorio.
    pub pet_enabled: bool,
}

impl Default for Config {
    fn default() -> Self {
        // Valores pensados para la pantalla 720x1600 del Galaxy A06 5G.
        Config {
            grid_cols: 4,
            grid_rows: 6,
            dock_slots: 5,
            show_dock: true,
            dock_bg: 0x00000000,
            dock_radius: 28.0,
            page_indicator: "dots".into(),
            status_bar_visible: true,
            wallpaper_dim: 0.0,
            show_badges: true,
            badge_color: 0xFFFF8A3D,
            icon_size_pct: 100,
            drawer_icon_size_pct: 92,
            icon_shape: "system".into(),
            shape_tl: 0.32,
            shape_tr: 0.32,
            shape_br: 0.32,
            shape_bl: 0.32,
            shape_exponent: 3.2,
            icon_inner_scale: 1.0,
            icon_force_shape: false,
            icon_bg_color: 0xFFFFFFFF,
            icon_outline_width: 0.0,
            icon_outline_color: 0x55FFFFFF,
            icon_shadow: false,
            show_labels_home: true,
            label_size_sp: 12.0,
            label_color: 0xFFFFFFFF,
            label_shadow: true,
            label_font: "sans-serif".into(),
            label_font_path: None,
            label_bold: false,
            label_italic: false,
            label_spacing: 0.0,
            ui_font: "sans-serif-medium".into(),
            ui_font_path: None,
            ui_bold: false,
            drawer_mode: "bottom".into(),
            drawer_open_anim: "slide".into(),
            drawer_cols: 5,
            show_labels_drawer: true,
            drawer_bg: 0xEB121216,
            drawer_label_color: 0xFFFFFFFF,
            drawer_text_color: 0xFFFFFFFF,
            drawer_corner_radius: 28.0,
            drawer_row_spacing: 6.0,
            drawer_padding: 8.0,
            drawer_blur: false,
            drawer_depth: true,
            drawer_stagger: true,
            show_search_bar: true,
            search_position: "top".into(),
            search_bg: 0x26FFFFFF,
            show_tabs: true,
            tab_style: "pill".into(),
            tab_active_color: 0xFFFF8A3D,
            tab_inactive_color: 0x26FFFFFF,
            accent: 0xFFFF8A3D,
            folder_bg: 0xEE1C1C22,
            folder_corner_radius: 28.0,
            folder_columns: 4,
            transition: Transition::Slide,
            infinite_scroll: true,
            spring_stiffness: 420.0,
            spring_damping: 0.86,
            open_anim_ms: 260,
            app_open_anim: "zoom".into(),
            haptics: true,
            page_haptics: true,
            swipe_down: "notifications".into(),
            swipe_up: "drawer".into(),
            double_tap: "lock_screen".into(),
            lock_grace_seconds: 30,
            prefer_biometric: true,
            auto_add_new_apps_to_home: false,
            icon_theme: "light".into(),
            icon_tint: 0xFF6FA8FF,
            glass_intensity: 1.0,
            look_version: 0,
            ui_style: "ios".into(),
            classic_glass: false,
            classic_ios_motion: false,
            blur_content: true,
            lock_type: "password".into(),
            pet_enabled: true,
        }
    }
}

/// Vistas "resueltas" que se envían a Kotlin (etiquetas e iconos ya aplicados).
#[derive(Clone, Debug, Serialize)]
pub struct AppView {
    pub key: AppKey,
    pub package: String,
    pub label: String,
    pub original_label: String,
    pub icon_path: Option<String>,
    pub locked: bool,
    pub hidden: bool,
}

#[derive(Clone, Debug, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ItemView {
    App(AppView),
    Folder {
        id: u64,
        name: String,
        apps: Vec<AppView>,
        color: Option<u32>,
    },
    Widget {
        id: u64,
        kind: WidgetKind,
    },
    File {
        id: u64,
        uri: String,
        name: String,
        mime: String,
        icon_path: Option<String>,
    },
}

#[derive(Clone, Debug, Serialize)]
pub struct PlacedView {
    pub item: ItemView,
    pub x: u8,
    pub y: u8,
    pub w: u8,
    pub h: u8,
}

#[derive(Clone, Debug, Serialize)]
pub struct HomeView {
    pub pages: Vec<Vec<PlacedView>>,
    pub dock: Vec<ItemView>,
    pub home_page: usize,
    pub cols: u8,
    pub rows: u8,
}

#[derive(Clone, Debug, Serialize)]
pub struct GroupView {
    pub id: u64,
    pub name: String,
    pub color: Option<u32>,
    pub apps: Vec<AppView>,
}

/// Elemento del cajón: una app suelta o un grupo (se ve como carpeta en la rejilla).
#[derive(Clone, Debug, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum DrawerEntry {
    App(AppView),
    Group(GroupView),
}

impl DrawerEntry {
    pub fn token(&self) -> String {
        match self {
            DrawerEntry::App(a) => a.key.clone(),
            DrawerEntry::Group(g) => group_token(g.id),
        }
    }
}

/// Los grupos ocupan un lugar en el orden manual con el token "g:<id>".
pub fn group_token(id: u64) -> String {
    format!("g:{id}")
}

#[derive(Clone, Debug, Serialize)]
pub struct TabView {
    pub id: u64,
    pub name: String,
    /// true = cajón personalizado (lista propia de apps); false = muestra todas.
    pub custom: bool,
}

#[derive(Clone, Debug, Serialize)]
pub struct DrawerView {
    pub tabs: Vec<TabView>,
    pub tab: u64,
    pub custom: bool,
    pub sort: SortMode,
    pub entries: Vec<DrawerEntry>,
}
