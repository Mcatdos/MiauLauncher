# MiauLauncher 0.3: archivo por archivo

## Archivos nuevos

| Archivo | Qué hace |
|---|---|
| `ui/Motion.kt` | Resorte único (ζ 0.75 / k 400, = `Spring.DampingRatioLowBouncy` / `Spring.StiffnessMediumLow`). Resortes reutilizables por vista y `Motion.Value` para valores libres (desenfoque, progreso de paneles). |
| `ui/Glass.kt` | Motor del cristal: lee el fondo, lo recorta a la pantalla y guarda una copia desenfocada con vibrancy. `GlassDrawable` (muestrea el fondo según la matriz global del panel, velo por material y borde especular de 1 dp), `GlassFrame` y `Squircle` (superelipse n = 5). |
| `ui/IconRenderer.kt` | Tintado camaleón: Claro, Oscuro (#1C1C1E), Cristal (glifo monocromático) y Tintado (matriz de color). Hace bitmaps en caché y la sombra difusa de cada tamaño. |
| `ui/WallpaperLayer.kt` | El fondo dibujado por el launcher, con funde nítido ↔ desenfocado para el desenfoque progresivo. |
| `ui/EditMode.kt` | `Jiggle` (oscilación asíncrona con un solo reloj) y `EditDecor` (botón − y tirador de tamaño). |
| `ui/HapticMenu.kt` | Menú contextual Haptic Touch: fondo desenfocado y oscurecido, ícono levantado a 1.08×, menú de cristal con App Shortcuts. |
| `ui/Spotlight.kt` | Spotlight espacial que sigue al dedo; la barra se acomoda encima del teclado (`WindowInsetsAnimation`). |
| `ui/AppLibrary.kt` | Biblioteca de apps: carpetas de cristal (3 grandes + mini-grid 2×2), lista alfabética con buscador e índice A–Z. |
| `ui/CustomizeSheet.kt` | Centro de personalización rápido (modo de íconos, tono, intensidad del cristal, tamaño, fondo para el cristal). |
| `ui/Glyph.kt` | Símbolos de línea tipo SF Symbols dibujados con trazos. |
| `AppCategories.kt` | Categorías automáticas de la Biblioteca (categoría declarada por la app y pistas por paquete). |
| `res/values/ids.xml` | IDs para los resortes reutilizables y la identidad de cada celda. |

## Reescritos

| Archivo | Cambio |
|---|---|
| `LauncherActivity.kt` | Nueva composición (fondo propio → escritorio → barra de edición → Spotlight → carpetas → Personalizar), desenfoque por capas, Jiggle Mode, Haptic Touch, Biblioteca. Las ediciones, el arrastre, el bloqueo, los widgets y los archivos son los mismos. |
| `ui/AppIconView.kt` | Squircle + sombra, insignias tipo iOS, carpeta 3×3 de cristal, ícono grande en celdas de 2×2, gesto mantener → arrastrar, adornos de edición. |
| `ui/CellLayout.kt` | Los elementos se deslizan con resorte cuando cambian de celda; vista previa del tamaño. |
| `ui/PageIndicator.kt` | Micro-píldora de cristal con recorrido de páginas (mantener o deslizar). |
| `ui/FolderPanel.kt` | Panel de cristal que crece desde el ícono, título grande editable, `SpringGrid` (reordenar con resortes). |

## Modificados

| Archivo | Cambio |
|---|---|
| `ui/ContinuousPager.kt` | Fondo fijo y centrado (offsets 0.5) para que coincida con el cristal. |
| `widgets/WidgetController.kt` | `WidgetFrame` con cristal (widgets propios) o canto de luz (Android), modo edición y mantener → arrastrar. |
| `widgets/BuiltinWidgets.kt` | Sin fondo sólido (lo pone el cristal). |
| `AppRepository.kt` | `categoryInfo()` para la Biblioteca; limpia la caché de temas al actualizar una app. |
| `Core.kt`, `Models.kt`, `MiauApp.kt` | Nuevas llamadas JNI, campos de configuración (`icon_theme`, `icon_tint`, `glass_intensity`, `look_version`), `LookPreset`, arranque del motor de cristal. |
| `settings/SettingsActivity.kt` | Secciones de Apariencia y Biblioteca; fuera las opciones del cajón y de formas. |
| `AndroidManifest.xml` | `SET_WALLPAPER`, acceso opcional a archivos para leer el fondo, `adjustResize` para que Spotlight siga al teclado. |
| `app/build.gradle.kts` | `androidx.dynamicanimation`, versión 0.3.0. |
| `core/src/model.rs`, `launcher.rs`, `jni_api.rs` | Campos nuevos en `Config` (con `serde(default)`, compatible con la 0.2) y consultas `suggested` / `recent_installs`. |

## Eliminados

`ui/DrawerPage.kt`, `ui/DrawerSheet.kt` y `ui/ActionMenu.kt` (el cajón vertical y el menú antiguo). Los datos de cajones personalizados y grupos siguen en Rust y aparecen como carpetas de la Biblioteca.

## Sin cambios

`lock/*`, `apk/*`, `notif/*`, `home/*`, `ui/ColorPicker.kt`, `ui/Style.kt`, `Ui.kt`, y en Rust `search.rs`, `physics.rs`, `lock.rs`, `apk.rs`, `store.rs`, `shape.rs`.
