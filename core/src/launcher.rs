//! Estado del launcher y todas las operaciones de edición.
//! Kotlin manda ediciones como JSON (`Edit`) y recibe vistas ya resueltas.

use crate::lock::LockState;
use crate::model::*;
use crate::search::{self, Usage};
use crate::store;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::PathBuf;
use std::time::{SystemTime, UNIX_EPOCH};

pub fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum NewItem {
    App { key: AppKey },
    Widget { kind: WidgetKind },
    File { uri: String, name: String, mime: String },
    Folder { name: String, apps: Vec<AppKey> },
}

#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum Edit {
    // --- Escritorio ---
    AddToHome { item: NewItem, page: Option<usize>, x: Option<u8>, y: Option<u8>, #[serde(default = "one")] w: u8, #[serde(default = "one")] h: u8 },
    MoveItem { page: usize, x: u8, y: u8, to_page: usize, to_x: u8, to_y: u8 },
    ResizeItem { page: usize, x: u8, y: u8, w: u8, h: u8 },
    RemoveItem { page: usize, x: u8, y: u8 },
    /// Soltar un ícono encima de otro: crea carpeta o lo mete en la carpeta.
    DropOnto { page: usize, x: u8, y: u8, to_page: usize, to_x: u8, to_y: u8 },
    AddPage { at: Option<usize> },
    RemovePage { index: usize },
    MovePage { from: usize, to: usize },
    SetHomePage { index: usize },
    // --- Carpetas ---
    RenameFolder { id: u64, name: String },
    SetFolderColor { id: u64, color: Option<u32> },
    AddToFolder { id: u64, key: AppKey },
    RemoveFromFolder { id: u64, key: AppKey },
    ReorderFolder { id: u64, apps: Vec<AppKey> },
    // --- Dock ---
    SetDock { keys: Vec<AppKey> },
    // --- Personalización por app (solo visual) ---
    SetAppLabel { key: AppKey, label: Option<String> },
    SetAppIcon { key: AppKey, path: Option<String> },
    SetHidden { key: AppKey, hidden: bool },
    SetLocked { key: AppKey, locked: bool },
    ResetApp { key: AppKey },
    // --- Cajones y grupos ---
    AddTab { name: String, apps: Option<Vec<AppKey>> },
    RemoveTab { id: u64 },
    RenameTab { id: u64, name: String },
    SetTabApps { id: u64, apps: Option<Vec<AppKey>> },
    SetSort { tab: u64, sort: SortMode },
    ReorderDrawer { tab: u64, order: Vec<AppKey> },
    MoveInDrawer { tab: u64, key: AppKey, to_index: usize },
    AddToTab { tab: u64, key: AppKey },
    RemoveFromTab { tab: u64, key: AppKey },
    AddGroup { tab: u64, name: String, apps: Vec<AppKey> },
    AddToGroup { tab: u64, id: u64, key: AppKey },
    RemoveFromGroup { tab: u64, id: u64, key: AppKey },
    SetGroupColor { tab: u64, id: u64, color: Option<u32> },
    RemoveGroup { tab: u64, id: u64 },
    RenameGroup { tab: u64, id: u64, name: String },
    SetGroupApps { tab: u64, id: u64, apps: Vec<AppKey> },
    ToggleGroup { tab: u64, id: u64 },
}

fn one() -> u8 {
    1
}

#[derive(Clone, Debug, Default, Serialize)]
pub struct EditResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub id: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub placed: Option<(usize, u8, u8)>,
    /// IDs de AppWidget que Kotlin debe liberar con deleteAppWidgetId.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub removed_widgets: Vec<i32>,
}

type R<T> = Result<T, String>;

pub struct Launcher {
    dir: PathBuf,
    pub layout: Layout,
    pub config: Config,
    pub lock: LockState,
    usage: HashMap<AppKey, Usage>,
    apps: HashMap<AppKey, AppInfo>,
    index: Vec<search::Entry>,
}

impl Launcher {
    pub fn open(dir: impl Into<PathBuf>) -> Self {
        let dir = dir.into();
        Launcher {
            layout: store::load(&dir.join("layout.json")),
            config: store::load(&dir.join("config.json")),
            lock: store::load(&dir.join("lock.json")),
            usage: store::load(&dir.join("usage.json")),
            apps: HashMap::new(),
            index: Vec::new(),
            dir,
        }
    }

    fn save_layout(&self) {
        let _ = store::save(&self.dir.join("layout.json"), &self.layout);
    }
    pub fn save_config(&self) {
        let _ = store::save(&self.dir.join("config.json"), &self.config);
    }
    pub fn save_lock(&self) {
        let _ = store::save_now(&self.dir.join("lock.json"), &self.lock);
    }
    fn save_usage(&self) {
        let _ = store::save(&self.dir.join("usage.json"), &self.usage);
    }

    // ------------------------------------------------------------------
    // Vistas
    // ------------------------------------------------------------------

    fn label_of(&self, key: &str) -> String {
        let c = self.layout.custom.get(key);
        c.and_then(|c| c.label.clone())
            .or_else(|| self.apps.get(key).map(|a| a.label.clone()))
            .unwrap_or_default()
    }

    pub fn app_view(&self, key: &str) -> Option<AppView> {
        let app = self.apps.get(key)?;
        let c = self.layout.custom.get(key).cloned().unwrap_or_default();
        Some(AppView {
            key: app.key.clone(),
            package: app.package.clone(),
            label: c.label.clone().unwrap_or_else(|| app.label.clone()),
            original_label: app.label.clone(),
            icon_path: c.icon_path,
            locked: c.locked,
            hidden: c.hidden,
        })
    }

    fn item_view(&self, item: &Item) -> Option<ItemView> {
        Some(match item {
            Item::App { key } => ItemView::App(self.app_view(key)?),
            Item::Folder { id, name, apps, color } => ItemView::Folder {
                id: *id,
                name: name.clone(),
                apps: apps.iter().filter_map(|k| self.app_view(k)).collect(),
                color: *color,
            },
            Item::Widget { id, kind } => ItemView::Widget { id: *id, kind: kind.clone() },
            Item::File { id, uri, name, mime, icon_path } => ItemView::File {
                id: *id,
                uri: uri.clone(),
                name: name.clone(),
                mime: mime.clone(),
                icon_path: icon_path.clone(),
            },
        })
    }

    pub fn home_view(&self) -> HomeView {
        HomeView {
            pages: self
                .layout
                .pages
                .iter()
                .map(|p| {
                    p.items
                        .iter()
                        .filter_map(|pl| {
                            Some(PlacedView { item: self.item_view(&pl.item)?, x: pl.x, y: pl.y, w: pl.w, h: pl.h })
                        })
                        .collect()
                })
                .collect(),
            dock: self.layout.dock.iter().filter_map(|i| self.item_view(i)).collect(),
            home_page: self.layout.home_page.min(self.layout.pages.len().saturating_sub(1)),
            cols: self.config.grid_cols,
            rows: self.config.grid_rows,
        }
    }

    fn is_visible(&self, key: &str) -> bool {
        self.apps.contains_key(key) && !self.layout.custom.get(key).map(|c| c.hidden).unwrap_or(false)
    }

    fn group_view(&self, g: &DrawerGroup) -> GroupView {
        GroupView {
            id: g.id,
            name: g.name.clone(),
            color: g.color,
            apps: g.apps.iter().filter(|k| self.is_visible(k)).filter_map(|k| self.app_view(k)).collect(),
        }
    }

    /// Orden en que se ve un cajón, como tokens: claves de apps sueltas y "g:<id>" para grupos.
    fn drawer_tokens(&self, tab: &DrawerTab) -> Vec<String> {
        let in_groups: std::collections::HashSet<&str> =
            tab.groups.iter().flat_map(|g| g.apps.iter().map(|s| s.as_str())).collect();
        let mut keys: Vec<AppKey> = match &tab.include {
            Some(list) => list.iter().filter(|k| self.is_visible(k)).cloned().collect(),
            None => self.apps.keys().filter(|k| self.is_visible(k)).cloned().collect(),
        };
        keys.retain(|k| !in_groups.contains(k.as_str()));
        let groups: Vec<String> = tab
            .groups
            .iter()
            .filter(|g| g.apps.iter().any(|k| self.is_visible(k)))
            .map(|g| group_token(g.id))
            .collect();
        let group_name = |t: &str| -> Option<String> {
            let id: u64 = t.strip_prefix("g:")?.parse().ok()?;
            tab.groups.iter().find(|g| g.id == id).map(|g| search::normalize(&g.name))
        };
        let alpha = |k: &String| group_name(k).unwrap_or_else(|| search::normalize(&self.label_of(k)));
        match tab.sort {
            SortMode::Alphabetical => keys.sort_by_cached_key(alpha),
            SortMode::MostUsed => keys.sort_by_cached_key(|k| {
                (std::cmp::Reverse(self.usage.get(k).map(|u| u.count).unwrap_or(0)), alpha(k))
            }),
            SortMode::Recent => keys.sort_by_cached_key(|k| {
                (std::cmp::Reverse(self.apps.get(k).map(|a| a.install_time).unwrap_or(0)), alpha(k))
            }),
            SortMode::Custom => {
                // Grupos y apps mezclados en el orden que el usuario eligió arrastrando.
                let pos: HashMap<&str, usize> = tab.order.iter().enumerate().map(|(i, k)| (k.as_str(), i)).collect();
                let mut all: Vec<String> = groups;
                all.extend(keys);
                all.sort_by_cached_key(|k| {
                    (pos.get(k.as_str()).copied().unwrap_or(usize::MAX), !k.starts_with("g:"), alpha(k))
                });
                return all;
            }
        }
        let mut all = groups;
        all.extend(keys);
        all
    }

    fn tab_or_first(&self, tab_id: Option<u64>) -> DrawerTab {
        tab_id
            .and_then(|id| self.layout.tabs.iter().find(|t| t.id == id))
            .or_else(|| self.layout.tabs.first())
            .cloned()
            .unwrap_or_else(|| Layout::default().tabs.remove(0))
    }

    pub fn drawer_view(&self, tab_id: Option<u64>) -> DrawerView {
        let tab = self.tab_or_first(tab_id);
        let entries = self
            .drawer_tokens(&tab)
            .iter()
            .filter_map(|t| match t.strip_prefix("g:").and_then(|id| id.parse::<u64>().ok()) {
                Some(id) => tab.groups.iter().find(|g| g.id == id).map(|g| DrawerEntry::Group(self.group_view(g))),
                None => self.app_view(t).map(DrawerEntry::App),
            })
            .collect();
        DrawerView {
            tabs: self
                .layout
                .tabs
                .iter()
                .map(|t| TabView { id: t.id, name: t.name.clone(), custom: t.include.is_some() })
                .collect(),
            tab: tab.id,
            custom: tab.include.is_some(),
            sort: tab.sort,
            entries,
        }
    }

    /// Todas las apps visibles, en orden alfabético.
    pub fn all_apps(&self) -> Vec<AppView> {
        let mut v: Vec<AppView> = self.apps.keys().filter(|k| self.is_visible(k)).filter_map(|k| self.app_view(k)).collect();
        v.sort_by_cached_key(|a| search::normalize(&a.label));
        v
    }

    pub fn hidden_apps(&self) -> Vec<AppView> {
        let mut v: Vec<AppView> = self
            .layout
            .custom
            .iter()
            .filter(|(_, c)| c.hidden)
            .filter_map(|(k, _)| self.app_view(k))
            .collect();
        v.sort_by_key(|a| search::normalize(&a.label));
        v
    }

    pub fn search(&self, query: &str, limit: usize) -> Vec<AppView> {
        let now = now_ms();
        search::search(query, &self.index, |k| self.usage.get(k).copied().unwrap_or_default(), now, limit)
            .into_iter()
            .filter(|k| self.is_visible(k))
            .filter_map(|k| self.app_view(k))
            .collect()
    }

    /// Apps más abiertas (frecencia: uso + días sin abrir). Solo las que se han usado.
    pub fn suggested(&self, limit: usize) -> Vec<AppView> {
        let now = now_ms();
        let mut v: Vec<(i32, String)> = self
            .usage
            .iter()
            .filter(|(k, u)| u.count > 0 && self.apps.contains_key(k.as_str()) && self.is_visible(k))
            .map(|(k, u)| (u.boost(now), k.clone()))
            .collect();
        v.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
        v.into_iter().take(limit).filter_map(|(_, k)| self.app_view(&k)).collect()
    }

    /// Apps instaladas más recientemente.
    pub fn recent_installs(&self, limit: usize) -> Vec<AppView> {
        let mut v: Vec<(&String, i64)> =
            self.apps.iter().filter(|(k, _)| self.is_visible(k)).map(|(k, a)| (k, a.install_time)).collect();
        v.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(b.0)));
        v.into_iter().take(limit).filter_map(|(k, _)| self.app_view(k)).collect()
    }

    pub fn record_launch(&mut self, key: &str) {
        let u = self.usage.entry(key.to_string()).or_default();
        u.count = u.count.saturating_add(1);
        u.last_ms = now_ms();
        self.save_usage();
    }

    pub fn is_locked(&self, key: &str) -> bool {
        self.layout.custom.get(key).map(|c| c.locked).unwrap_or(false)
    }

    /// Para el bloqueo reforzado (servicio de accesibilidad): ¿alguna actividad de este paquete está bloqueada?
    pub fn is_package_locked(&self, package: &str) -> bool {
        self.layout
            .custom
            .iter()
            .any(|(k, c)| c.locked && k.split('/').next() == Some(package))
    }

    // ------------------------------------------------------------------
    // Sincronización con las apps instaladas
    // ------------------------------------------------------------------

    fn rebuild_index(&mut self) {
        self.index = self
            .apps
            .values()
            .map(|a| search::Entry::new(&a.key, &self.label_of(&a.key), &a.label, &a.package))
            .collect();
    }

    pub fn sync_apps(&mut self, list: Vec<AppInfo>) {
        // Protección: una lista vacía es casi siempre un fallo transitorio del sistema
        // (p. ej. justo al arrancar). Nunca se borra el escritorio por eso.
        if list.is_empty() {
            return;
        }
        let first_run = self.layout.known.is_empty();
        self.apps = list.into_iter().map(|a| (a.key.clone(), a)).collect();
        let alive = |k: &AppKey, apps: &HashMap<AppKey, AppInfo>| apps.contains_key(k);

        // 1) Purga apps desinstaladas de todos lados.
        let apps = &self.apps;
        for page in &mut self.layout.pages {
            page.items.retain_mut(|pl| match &mut pl.item {
                Item::App { key } => alive(key, apps),
                Item::Folder { apps: fa, .. } => {
                    fa.retain(|k| alive(k, apps));
                    !fa.is_empty()
                }
                _ => true,
            });
            // Carpeta con una sola app => vuelve a ser ícono suelto.
            for pl in &mut page.items {
                if let Item::Folder { apps: fa, .. } = &pl.item {
                    if fa.len() == 1 {
                        pl.item = Item::App { key: fa[0].clone() };
                    }
                }
            }
        }
        self.layout.dock.retain_mut(|i| match i {
            Item::App { key } => alive(key, apps),
            Item::Folder { apps: fa, .. } => {
                fa.retain(|k| alive(k, apps));
                !fa.is_empty()
            }
            _ => true,
        });
        for tab in &mut self.layout.tabs {
            if let Some(inc) = &mut tab.include {
                inc.retain(|k| alive(k, apps));
            }
            tab.order.retain(|k| k.starts_with("g:") || alive(k, apps));
            for g in &mut tab.groups {
                g.apps.retain(|k| alive(k, apps));
            }
        }

        // 2) Apps nuevas.
        let mut new_keys: Vec<AppKey> =
            self.apps.keys().filter(|k| !self.layout.known.contains(*k)).cloned().collect();
        new_keys.sort();
        if first_run {
            self.seed_dock();
        } else if self.config.auto_add_new_apps_to_home {
            for k in &new_keys {
                let _ = self.place(Item::App { key: k.clone() }, None, None, None, 1, 1);
            }
        }
        self.layout.known.extend(new_keys);
        self.layout.known.retain(|k| self.apps.contains_key(k));
        self.rebuild_index();
        self.save_layout();
    }

    /// Primer arranque: llena el dock con teléfono, mensajes, navegador y cámara si existen.
    fn seed_dock(&mut self) {
        let wanted: [&[&str]; 4] = [
            &["dialer", "phone", "contacts"],
            &["messaging", "mms", "messages"],
            &["brave", "chrome", "firefox", "browser"],
            &["camera"],
        ];
        let mut keys: Vec<&AppInfo> = self.apps.values().collect();
        keys.sort_by(|a, b| a.key.cmp(&b.key));
        let mut dock = Vec::new();
        for pats in wanted {
            if let Some(a) = keys.iter().find(|a| {
                let p = a.package.to_lowercase();
                pats.iter().any(|pat| p.contains(pat)) && !dock.iter().any(|i| matches!(i, Item::App { key } if *key == a.key))
            }) {
                dock.push(Item::App { key: a.key.clone() });
            }
        }
        self.layout.dock = dock;
    }

    // ------------------------------------------------------------------
    // Rejilla
    // ------------------------------------------------------------------

    fn fits(&self, w: u8, h: u8, x: u8, y: u8) -> bool {
        w >= 1 && h >= 1 && x as u16 + w as u16 <= self.config.grid_cols as u16 && y as u16 + h as u16 <= self.config.grid_rows as u16
    }

    fn free(&self, page: usize, x: u8, y: u8, w: u8, h: u8, ignore: Option<usize>) -> bool {
        self.layout.pages.get(page).is_some_and(|p| {
            p.items.iter().enumerate().all(|(i, pl)| Some(i) == ignore || !pl.overlaps(x, y, w, h))
        })
    }

    fn find_free(&self, page: usize, w: u8, h: u8) -> Option<(u8, u8)> {
        for y in 0..self.config.grid_rows {
            for x in 0..self.config.grid_cols {
                if self.fits(w, h, x, y) && self.free(page, x, y, w, h, None) {
                    return Some((x, y));
                }
            }
        }
        None
    }

    fn index_at(&self, page: usize, x: u8, y: u8) -> R<usize> {
        self.layout
            .pages
            .get(page)
            .ok_or("Página inexistente")?
            .items
            .iter()
            .position(|pl| pl.contains(x, y))
            .ok_or_else(|| "No hay nada en esa celda".into())
    }

    /// Coloca un elemento; si no se da posición busca hueco (y crea página si hace falta).
    fn place(&mut self, item: Item, page: Option<usize>, x: Option<u8>, y: Option<u8>, w: u8, h: u8) -> R<(usize, u8, u8)> {
        let (w, h) = (w.clamp(1, self.config.grid_cols), h.clamp(1, self.config.grid_rows));
        if let (Some(p), Some(x), Some(y)) = (page, x, y) {
            if p >= self.layout.pages.len() {
                return Err("Página inexistente".into());
            }
            if !self.fits(w, h, x, y) || !self.free(p, x, y, w, h, None) {
                return Err("No cabe ahí".into());
            }
            self.layout.pages[p].items.push(Placed { item, x, y, w, h });
            return Ok((p, x, y));
        }
        let start = page.unwrap_or(self.layout.home_page).min(self.layout.pages.len().saturating_sub(1));
        let n = self.layout.pages.len();
        for p in (0..n).map(|i| (start + i) % n) {
            if let Some((x, y)) = self.find_free(p, w, h) {
                self.layout.pages[p].items.push(Placed { item, x, y, w, h });
                return Ok((p, x, y));
            }
        }
        self.layout.pages.push(Page::default());
        let p = self.layout.pages.len() - 1;
        self.layout.pages[p].items.push(Placed { item, x: 0, y: 0, w, h });
        Ok((p, 0, 0))
    }

    fn folder_mut(&mut self, id: u64) -> R<&mut Item> {
        self.layout
            .pages
            .iter_mut()
            .flat_map(|p| p.items.iter_mut().map(|pl| &mut pl.item))
            .chain(self.layout.dock.iter_mut())
            .find(|i| matches!(i, Item::Folder { id: fid, .. } if *fid == id))
            .ok_or_else(|| "Carpeta no encontrada".into())
    }

    fn tab_mut(&mut self, id: u64) -> R<&mut DrawerTab> {
        self.layout.tabs.iter_mut().find(|t| t.id == id).ok_or_else(|| "Cajón no encontrado".into())
    }

    fn custom_mut(&mut self, key: &str) -> &mut AppCustom {
        self.layout.custom.entry(key.to_string()).or_default()
    }

    fn widgets_in(items: &[Placed]) -> Vec<i32> {
        items
            .iter()
            .filter_map(|pl| match &pl.item {
                Item::Widget { kind: WidgetKind::Android { app_widget_id, .. }, .. } => Some(*app_widget_id),
                _ => None,
            })
            .collect()
    }

    // ------------------------------------------------------------------
    // Ediciones
    // ------------------------------------------------------------------

    pub fn apply(&mut self, edit: Edit) -> EditResult {
        let relabel = matches!(edit, Edit::SetAppLabel { .. } | Edit::ResetApp { .. });
        let mut res = EditResult::default();
        // Copia en memoria para deshacer si la edición falla (sin leer del disco).
        let before = self.layout.clone();
        match self.apply_inner(edit, &mut res) {
            Ok(()) => {
                res.ok = true;
                self.layout.custom.retain(|_, c| !c.is_empty());
                if relabel {
                    self.rebuild_index();
                }
                self.save_layout();
            }
            Err(e) => {
                // Deshace para no dejar el estado a medias.
                self.layout = before;
                res.error = Some(e);
            }
        }
        res
    }

    fn apply_inner(&mut self, edit: Edit, res: &mut EditResult) -> R<()> {
        match edit {
            Edit::AddToHome { item, page, x, y, w, h } => {
                let item = match item {
                    NewItem::App { key } => {
                        if !self.apps.contains_key(&key) {
                            return Err("App no instalada".into());
                        }
                        Item::App { key }
                    }
                    NewItem::Widget { kind } => {
                        let id = self.layout.alloc_id();
                        res.id = Some(id);
                        Item::Widget { id, kind }
                    }
                    NewItem::File { uri, name, mime } => {
                        let id = self.layout.alloc_id();
                        res.id = Some(id);
                        Item::File { id, uri, name, mime, icon_path: None }
                    }
                    NewItem::Folder { name, apps } => {
                        let id = self.layout.alloc_id();
                        res.id = Some(id);
                        Item::Folder { id, name, apps, color: None }
                    }
                };
                res.placed = Some(self.place(item, page, x, y, w, h)?);
            }
            Edit::MoveItem { page, x, y, to_page, to_x, to_y } => {
                let i = self.index_at(page, x, y)?;
                let (w, h) = { let p = &self.layout.pages[page].items[i]; (p.w, p.h) };
                if to_page >= self.layout.pages.len() || !self.fits(w, h, to_x, to_y) {
                    return Err("No cabe ahí".into());
                }
                if page == to_page && self.free(page, to_x, to_y, w, h, Some(i)) {
                    let pl = &mut self.layout.pages[page].items[i];
                    pl.x = to_x;
                    pl.y = to_y;
                } else if page != to_page && self.free(to_page, to_x, to_y, w, h, None) {
                    let mut pl = self.layout.pages[page].items.remove(i);
                    pl.x = to_x;
                    pl.y = to_y;
                    self.layout.pages[to_page].items.push(pl);
                } else if (w, h) == (1, 1) {
                    // Intercambio de dos íconos 1x1.
                    let j = self.index_at(to_page, to_x, to_y)?;
                    let other = &self.layout.pages[to_page].items[j];
                    if (other.w, other.h) != (1, 1) {
                        return Err("Espacio ocupado".into());
                    }
                    if page == to_page {
                        let items = &mut self.layout.pages[page].items;
                        let (a, b) = (items[i].item.clone(), items[j].item.clone());
                        items[i].item = b;
                        items[j].item = a;
                    } else {
                        let a = self.layout.pages[page].items[i].item.clone();
                        let b = std::mem::replace(&mut self.layout.pages[to_page].items[j].item, a);
                        self.layout.pages[page].items[i].item = b;
                    }
                } else {
                    return Err("Espacio ocupado".into());
                }
            }
            Edit::ResizeItem { page, x, y, w, h } => {
                let i = self.index_at(page, x, y)?;
                let (px, py) = { let p = &self.layout.pages[page].items[i]; (p.x, p.y) };
                if !self.fits(w, h, px, py) || !self.free(page, px, py, w, h, Some(i)) {
                    return Err("No hay espacio para ese tamaño".into());
                }
                let pl = &mut self.layout.pages[page].items[i];
                pl.w = w;
                pl.h = h;
            }
            Edit::RemoveItem { page, x, y } => {
                let i = self.index_at(page, x, y)?;
                let pl = self.layout.pages[page].items.remove(i);
                res.removed_widgets = Self::widgets_in(std::slice::from_ref(&pl));
            }
            Edit::DropOnto { page, x, y, to_page, to_x, to_y } => {
                let i = self.index_at(page, x, y)?;
                let j = self.index_at(to_page, to_x, to_y)?;
                if page == to_page && i == j {
                    return Ok(());
                }
                let Item::App { key: moving } = self.layout.pages[page].items[i].item.clone() else {
                    return Err("Solo se pueden agrupar apps".into());
                };
                let new_id = self.layout.alloc_id();
                match &mut self.layout.pages[to_page].items[j].item {
                    Item::Folder { apps, id, .. } => {
                        if !apps.contains(&moving) {
                            apps.push(moving);
                        }
                        res.id = Some(*id);
                    }
                    target @ Item::App { .. } => {
                        let Item::App { key } = target.clone() else { unreachable!() };
                        *target = Item::Folder { id: new_id, name: "Carpeta".into(), apps: vec![key, moving], color: None };
                        res.id = Some(new_id);
                    }
                    _ => return Err("No se puede soltar ahí".into()),
                }
                self.layout.pages[page].items.remove(i);
            }
            Edit::AddPage { at } => {
                let at = at.unwrap_or(self.layout.pages.len()).min(self.layout.pages.len());
                self.layout.pages.insert(at, Page::default());
                if at <= self.layout.home_page && self.layout.pages.len() > 1 {
                    self.layout.home_page += 1;
                }
            }
            Edit::RemovePage { index } => {
                if self.layout.pages.len() <= 1 {
                    return Err("Debe quedar al menos una página".into());
                }
                if index >= self.layout.pages.len() {
                    return Err("Página inexistente".into());
                }
                let p = self.layout.pages.remove(index);
                res.removed_widgets = Self::widgets_in(&p.items);
                if self.layout.home_page >= index && self.layout.home_page > 0 {
                    self.layout.home_page -= 1;
                }
            }
            Edit::MovePage { from, to } => {
                let n = self.layout.pages.len();
                if from >= n || to >= n {
                    return Err("Página inexistente".into());
                }
                let p = self.layout.pages.remove(from);
                self.layout.pages.insert(to, p);
                if self.layout.home_page == from {
                    self.layout.home_page = to;
                }
            }
            Edit::SetHomePage { index } => {
                if index >= self.layout.pages.len() {
                    return Err("Página inexistente".into());
                }
                self.layout.home_page = index;
            }
            Edit::RenameFolder { id, name } => {
                if let Item::Folder { name: n, .. } = self.folder_mut(id)? {
                    *n = name;
                }
            }
            Edit::SetFolderColor { id, color } => {
                if let Item::Folder { color: c, .. } = self.folder_mut(id)? {
                    *c = color;
                }
            }
            Edit::AddToFolder { id, key } => {
                if !self.apps.contains_key(&key) {
                    return Err("App no instalada".into());
                }
                if let Item::Folder { apps, .. } = self.folder_mut(id)? {
                    if !apps.contains(&key) {
                        apps.push(key);
                    }
                }
            }
            Edit::RemoveFromFolder { id, key } => {
                let item = self.folder_mut(id)?;
                let mut now_empty = false;
                if let Item::Folder { apps, .. } = item {
                    apps.retain(|k| *k != key);
                    if apps.len() == 1 {
                        *item = Item::App { key: apps[0].clone() };
                    } else {
                        now_empty = apps.is_empty();
                    }
                }
                if now_empty {
                    for p in &mut self.layout.pages {
                        p.items.retain(|pl| pl.item.id() != Some(id));
                    }
                    self.layout.dock.retain(|i| i.id() != Some(id));
                }
            }
            Edit::ReorderFolder { id, apps: order } => {
                if let Item::Folder { apps, .. } = self.folder_mut(id)? {
                    let mut set: Vec<AppKey> = apps.clone();
                    set.sort();
                    let mut o = order.clone();
                    o.sort();
                    if set != o {
                        return Err("El nuevo orden no coincide con la carpeta".into());
                    }
                    *apps = order;
                }
            }
            Edit::SetDock { keys } => {
                let slots = self.config.dock_slots as usize;
                self.layout.dock = keys
                    .into_iter()
                    .filter(|k| self.apps.contains_key(k))
                    .take(slots)
                    .map(|key| Item::App { key })
                    .collect();
            }
            Edit::SetAppLabel { key, label } => {
                self.custom_mut(&key).label = label.map(|l| l.trim().to_string()).filter(|l| !l.is_empty());
            }
            Edit::SetAppIcon { key, path } => self.custom_mut(&key).icon_path = path,
            Edit::SetHidden { key, hidden } => self.custom_mut(&key).hidden = hidden,
            Edit::SetLocked { key, locked } => self.custom_mut(&key).locked = locked,
            Edit::ResetApp { key } => {
                self.layout.custom.remove(&key);
            }
            Edit::AddTab { name, apps } => {
                let id = self.layout.alloc_id();
                // Los cajones personalizados empiezan en orden manual: el que el usuario arme.
                let (sort, order) = match &apps {
                    Some(a) => (SortMode::Custom, a.clone()),
                    None => (SortMode::Alphabetical, vec![]),
                };
                self.layout.tabs.push(DrawerTab { id, name, sort, include: apps, order, groups: vec![] });
                res.id = Some(id);
            }
            Edit::RemoveTab { id } => {
                if self.layout.tabs.len() <= 1 {
                    return Err("Debe quedar al menos un cajón".into());
                }
                self.layout.tabs.retain(|t| t.id != id);
            }
            Edit::RenameTab { id, name } => self.tab_mut(id)?.name = name,
            Edit::SetTabApps { id, apps } => self.tab_mut(id)?.include = apps,
            Edit::AddToTab { tab, key } => {
                if !self.apps.contains_key(&key) {
                    return Err("App no instalada".into());
                }
                let t = self.tab_mut(tab)?;
                let Some(inc) = &mut t.include else {
                    return Err("Este cajón ya muestra todas las apps".into());
                };
                if !inc.contains(&key) {
                    inc.push(key.clone());
                    t.order.push(key);
                }
            }
            Edit::RemoveFromTab { tab, key } => {
                let t = self.tab_mut(tab)?;
                let Some(inc) = &mut t.include else {
                    return Err("El cajón principal muestra todas las apps; usa «Ocultar»".into());
                };
                inc.retain(|k| *k != key);
                t.order.retain(|k| *k != key);
                for g in &mut t.groups {
                    g.apps.retain(|k| *k != key);
                }
                t.groups.retain(|g| !g.apps.is_empty());
            }
            Edit::SetSort { tab, sort } => {
                if sort == SortMode::Custom {
                    let t = self.tab_mut(tab)?.clone();
                    let current = self.drawer_tokens(&t);
                    let t = self.tab_mut(tab)?;
                    if t.sort != SortMode::Custom {
                        t.order = current;
                    }
                }
                self.tab_mut(tab)?.sort = sort;
            }
            Edit::ReorderDrawer { tab, order } => {
                let t = self.tab_mut(tab)?;
                t.order = order;
                t.sort = SortMode::Custom;
            }
            Edit::MoveInDrawer { tab, key, to_index } => {
                let t = self.tab_mut(tab)?.clone();
                let mut order = self.drawer_tokens(&t);
                let from = order.iter().position(|k| *k == key).ok_or("No está en este cajón")?;
                let k = order.remove(from);
                order.insert(to_index.min(order.len()), k);
                let t = self.tab_mut(tab)?;
                t.order = order;
                t.sort = SortMode::Custom;
            }
            Edit::AddGroup { tab, name, apps } => {
                if apps.is_empty() {
                    return Err("El grupo necesita al menos una app".into());
                }
                let id = self.layout.alloc_id();
                let snapshot = self.tab_mut(tab)?.clone();
                let tokens = self.drawer_tokens(&snapshot);
                let t = self.tab_mut(tab)?;
                for g in &mut t.groups {
                    g.apps.retain(|k| !apps.contains(k));
                }
                t.groups.retain(|g| !g.apps.is_empty());
                // El grupo nuevo toma el lugar de la primera app (la de destino al soltar).
                if t.sort == SortMode::Custom {
                    let at = tokens.iter().position(|k| *k == apps[0]).unwrap_or(0);
                    let mut order: Vec<String> = tokens.into_iter().filter(|k| !apps.contains(k)).collect();
                    order.insert(at.min(order.len()), group_token(id));
                    t.order = order;
                }
                if let Some(inc) = &mut t.include {
                    for k in &apps {
                        if !inc.contains(k) {
                            inc.push(k.clone());
                        }
                    }
                }
                t.groups.push(DrawerGroup { id, name, apps, color: None, collapsed: false });
                res.id = Some(id);
            }
            Edit::AddToGroup { tab, id, key } => {
                let t = self.tab_mut(tab)?;
                for g in t.groups.iter_mut().filter(|g| g.id != id) {
                    g.apps.retain(|k| *k != key);
                }
                t.groups.retain(|g| !g.apps.is_empty() || g.id == id);
                let g = t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?;
                if !g.apps.contains(&key) {
                    g.apps.push(key.clone());
                }
                if let Some(inc) = &mut t.include {
                    if !inc.contains(&key) {
                        inc.push(key.clone());
                    }
                }
                t.order.retain(|k| *k != key);
            }
            Edit::RemoveFromGroup { tab, id, key } => {
                let t = self.tab_mut(tab)?;
                let g = t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?;
                g.apps.retain(|k| *k != key);
                let token = group_token(id);
                let pos = t.order.iter().position(|k| *k == token);
                let mut insert_at = pos.map(|p| p + 1);
                if g.apps.len() <= 1 {
                    // Un grupo de una sola app se disuelve: la app vuelve a su lugar.
                    let rest = g.apps.clone();
                    t.groups.retain(|g| g.id != id);
                    if let Some(p) = pos {
                        t.order.remove(p);
                        let n = rest.len();
                        for (i, k) in rest.into_iter().enumerate() {
                            t.order.insert(p + i, k);
                        }
                        insert_at = Some(p + n);
                    }
                }
                match insert_at {
                    Some(i) => t.order.insert(i.min(t.order.len()), key),
                    None => t.order.push(key),
                }
            }
            Edit::RemoveGroup { tab, id } => self.tab_mut(tab)?.groups.retain(|g| g.id != id),
            Edit::RenameGroup { tab, id, name } => {
                let t = self.tab_mut(tab)?;
                t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?.name = name;
            }
            Edit::SetGroupColor { tab, id, color } => {
                let t = self.tab_mut(tab)?;
                t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?.color = color;
            }
            Edit::SetGroupApps { tab, id, apps } => {
                let t = self.tab_mut(tab)?;
                for g in t.groups.iter_mut().filter(|g| g.id != id) {
                    g.apps.retain(|k| !apps.contains(k));
                }
                t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?.apps = apps;
            }
            Edit::ToggleGroup { tab, id } => {
                let t = self.tab_mut(tab)?;
                let g = t.groups.iter_mut().find(|g| g.id == id).ok_or("Grupo no encontrado")?;
                g.collapsed = !g.collapsed;
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn app(pkg: &str, label: &str) -> AppInfo {
        AppInfo { key: format!("{pkg}/.Main"), package: pkg.into(), label: label.into(), install_time: 0 }
    }

    fn launcher() -> (Launcher, PathBuf) {
        let dir = std::env::temp_dir().join(format!("miau_l_{}_{}", std::process::id(), now_ms()));
        let mut l = Launcher::open(&dir);
        l.sync_apps(vec![
            app("com.android.dialer", "Teléfono"),
            app("com.brave.browser", "Brave"),
            app("com.whatsapp", "WhatsApp"),
            app("com.sec.android.app.camera", "Cámara"),
            app("com.spotify.music", "Spotify"),
        ]);
        (l, dir)
    }

    fn ed(l: &mut Launcher, json: &str) -> EditResult {
        l.apply(serde_json::from_str(json).unwrap())
    }

    #[test]
    fn first_run_seeds_dock_and_persists() {
        let (l, dir) = launcher();
        assert_eq!(l.home_view().dock.len(), 3); // teléfono, navegador, cámara
        store::flush();
        let again = Launcher::open(&dir);
        assert_eq!(again.layout.dock.len(), 3);
    }

    #[test]
    fn folders_rename_and_hide() {
        let (mut l, _) = launcher();
        assert!(ed(&mut l, r#"{"op":"add_to_home","item":{"type":"app","key":"com.whatsapp/.Main"},"page":0,"x":0,"y":3}"#).ok);
        assert!(ed(&mut l, r#"{"op":"add_to_home","item":{"type":"app","key":"com.spotify.music/.Main"},"page":0,"x":1,"y":3}"#).ok);
        let r = ed(&mut l, r#"{"op":"drop_onto","page":0,"x":1,"y":3,"to_page":0,"to_x":0,"to_y":3}"#);
        assert!(r.ok, "{:?}", r.error);
        let home = l.home_view();
        assert!(home.pages[0].iter().any(|p| matches!(&p.item, ItemView::Folder { apps, .. } if apps.len() == 2)));

        ed(&mut l, r#"{"op":"set_app_label","key":"com.whatsapp/.Main","label":"Wasa"}"#);
        assert_eq!(l.search("wasa", 5)[0].key, "com.whatsapp/.Main");
        ed(&mut l, r#"{"op":"set_hidden","key":"com.spotify.music/.Main","hidden":true}"#);
        assert!(!pkgs(&l.drawer_view(None)).contains(&"com.spotify.music".to_string()));
        assert_eq!(l.hidden_apps().len(), 1);
    }

    #[test]
    fn widget_space_and_swap() {
        let (mut l, _) = launcher();
        // El reloj por defecto ocupa 4x2 arriba: no cabe nada encima.
        let r = ed(&mut l, r#"{"op":"add_to_home","item":{"type":"app","key":"com.whatsapp/.Main"},"page":0,"x":2,"y":1}"#);
        assert!(!r.ok);
        ed(&mut l, r#"{"op":"add_to_home","item":{"type":"app","key":"com.whatsapp/.Main"},"page":0,"x":0,"y":2}"#);
        ed(&mut l, r#"{"op":"add_to_home","item":{"type":"app","key":"com.spotify.music/.Main"},"page":0,"x":1,"y":2}"#);
        assert!(ed(&mut l, r#"{"op":"move_item","page":0,"x":0,"y":2,"to_page":0,"to_x":1,"to_y":2}"#).ok);
        let at = |l: &Launcher, x: u8| l.layout.pages[0].items.iter().find(|p| p.x == x && p.y == 2).unwrap().item.clone();
        assert_eq!(at(&l, 0), Item::App { key: "com.spotify.music/.Main".into() });
        let r = ed(&mut l, r#"{"op":"remove_page","index":0}"#);
        assert!(!r.ok); // única página
    }

    fn pkgs(d: &DrawerView) -> Vec<String> {
        d.entries
            .iter()
            .map(|e| match e {
                DrawerEntry::App(a) => a.package.clone(),
                DrawerEntry::Group(g) => format!("[{}]", g.apps.iter().map(|a| a.package.as_str()).collect::<Vec<_>>().join(",")),
            })
            .collect()
    }

    #[test]
    fn main_tab_sorting_and_manual_order() {
        let (mut l, _) = launcher();
        let tab = l.layout.tabs[0].id;
        ed(&mut l, &format!(r#"{{"op":"move_in_drawer","tab":{tab},"key":"com.spotify.music/.Main","to_index":0}}"#));
        assert_eq!(pkgs(&l.drawer_view(Some(tab)))[0], "com.spotify.music");
        // El principal no admite añadir apps (ya las muestra todas).
        assert!(!ed(&mut l, &format!(r#"{{"op":"add_to_tab","tab":{tab},"key":"com.whatsapp/.Main"}}"#)).ok);
    }

    #[test]
    fn custom_tab_drag_flows() {
        let (mut l, _) = launcher();
        let r = ed(&mut l, r#"{"op":"add_tab","name":"Social","apps":["com.spotify.music/.Main","com.whatsapp/.Main"]}"#);
        let tab = r.id.unwrap();
        assert_eq!(pkgs(&l.drawer_view(Some(tab))), ["com.spotify.music", "com.whatsapp"]);
        // Arrastrar la cámara a la pestaña: se agrega al final.
        assert!(ed(&mut l, &format!(r#"{{"op":"add_to_tab","tab":{tab},"key":"com.sec.android.app.camera/.Main"}}"#)).ok);
        ed(&mut l, &format!(r#"{{"op":"move_in_drawer","tab":{tab},"key":"com.sec.android.app.camera/.Main","to_index":0}}"#));
        assert_eq!(pkgs(&l.drawer_view(Some(tab)))[0], "com.sec.android.app.camera");
        // Soltar Spotify sobre WhatsApp: grupo en el lugar de WhatsApp.
        let g = ed(&mut l, &format!(r#"{{"op":"add_group","tab":{tab},"name":"Grupo","apps":["com.whatsapp/.Main","com.spotify.music/.Main"]}}"#));
        assert!(g.ok, "{:?}", g.error);
        assert_eq!(pkgs(&l.drawer_view(Some(tab))), ["com.sec.android.app.camera", "[com.whatsapp,com.spotify.music]"]);
        // Mover el grupo al inicio (token g:id).
        let gid = g.id.unwrap();
        ed(&mut l, &format!(r#"{{"op":"move_in_drawer","tab":{tab},"key":"g:{gid}","to_index":0}}"#));
        assert!(pkgs(&l.drawer_view(Some(tab)))[0].starts_with('['));
        // Sacar Spotify: queda una sola app y el grupo se disuelve.
        ed(&mut l, &format!(r#"{{"op":"remove_from_group","tab":{tab},"id":{gid},"key":"com.spotify.music/.Main"}}"#));
        assert_eq!(pkgs(&l.drawer_view(Some(tab))), ["com.whatsapp", "com.spotify.music", "com.sec.android.app.camera"]);
        // Desinstalar WhatsApp lo quita del cajón.
        let keep: Vec<AppInfo> = l.apps.values().filter(|a| a.package != "com.whatsapp").cloned().collect();
        l.sync_apps(keep);
        assert!(!pkgs(&l.drawer_view(Some(tab))).contains(&"com.whatsapp".to_string()));
        // Quitar del cajón personalizado.
        ed(&mut l, &format!(r#"{{"op":"remove_from_tab","tab":{tab},"key":"com.spotify.music/.Main"}}"#));
        assert_eq!(pkgs(&l.drawer_view(Some(tab))), ["com.sec.android.app.camera"]);
    }
}
