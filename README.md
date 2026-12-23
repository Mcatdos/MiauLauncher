# MiauLauncher 🐱

Launcher para Android estilo Nova, con el núcleo escrito en Rust. Pensado para el Samsung Galaxy A06 5G (arm64, 720×1600, Android 14/15).

## Novedades v0.4

- **Desenfoque pegado, arreglado**: al mantener presionado un ícono y arrastrarlo enseguida, el menú se cerraba pero su animación seguía y dejaba la pantalla borrosa. Ahora cada menú, carpeta o panel libera su desenfoque al cerrarse (también si se interrumpe), con una red de seguridad al volver al launcher.
- **Dock**: mantener presionada una app del dock y arrastrarla vuelve a reacomodarla (el problema era el mismo desenfoque).
- **Estilo clásico** (Personalizar › Estilo, o Ajustes › Estilo): vuelve el launcher de la 0.2 (cajón con pestañas desde abajo/arriba/lados o como página, formas de íconos, dock a lo ancho, menú flotante, mantener = arrastrar al instante) con dos extras opcionales: **cristal** en dock, carpetas, cajón y menús, e **interacción iOS** (Haptic Touch, modo edición, Spotlight). Los temas de íconos funcionan en ambos estilos.
- **Categorías**: los juegos se detectan por su motor (Unity, Unreal, Godot, GameMaker, Cocos…) leyendo solo el índice del APK, una vez por versión; las pistas comparan palabras completas del paquete (ya no «sleep» dentro de «sleepyjack»); y en la Biblioteca puedes **Mover a categoría…** cualquier app.
- **Fluidez en memoria eMMC**:
  - El núcleo ya no escribe ni hace `fsync` en el hilo de la interfaz: guarda en un hilo aparte que junta escrituras (antes, cada edición y cada app abierta esperaban al disco).
  - Los íconos se pintan en otro hilo (y se preparan por adelantado); el escritorio nunca espera por ellos.
  - El cristal se dibuja con un shader en vez de recortar con una ruta (mucho más barato para la GPU del A06).
  - El desenfoque de fondo usa menos escalones y se puede apagar (Personalizar › «Desenfocar íconos detrás de los menús»).
  - La Biblioteca calcula sus categorías en segundo plano y solo cuando vas a verla; las recargas seguidas se juntan en una.

## Novedades v0.3 — «iOS 27» (cristal espacial)

Toda la capa visual y de interacción es nueva; el núcleo Rust, las ediciones, el arrastre, el bloqueo, los widgets, los archivos y el gestor de APKs siguen igual.

- **Spatial Glassmorphism**: el launcher lee tu fondo una vez, lo recorta a la pantalla y guarda una copia muy desenfocada y saturada. Cada panel de cristal (dock, carpetas, widgets, menús, Biblioteca, Spotlight) dibuja el trozo que queda debajo de él según su matriz global, así el desenfoque sigue al panel cuando se mueve o crece. Borde especular de 1 dp (blanco 35 % arriba a la izquierda → transparente abajo a la derecha).
- **Íconos squircle** (superelipse continua n = 5) con sombra difusa debajo, nombres en sans-serif Medium 11 sp con sombra sutil.
- **Rejilla libre 4×6**, **dock cápsula flotante** (36 dp de radio, 16 dp de margen, hasta 4 íconos) y **micro-píldora de páginas**: mantenla presionada o desliza sobre ella para saltar de página.
- **Cero animaciones lineales**: todo usa el resorte de `Spring.DampingRatioLowBouncy` / `Spring.StiffnessMediumLow` (ζ = 0.75, k = 400), también el pager en Rust.
- **Spotlight espacial**: desliza hacia abajo en el escritorio; el fondo se desenfoca siguiendo tu dedo y aparece una barra de búsqueda que se acomoda justo encima del teclado, con sugerencias de apps en cristal.
- **Jiggle Mode 2.0**: mantén presionado el escritorio (o arrastra un ícono). Oscilación asíncrona, botón (−) translúcido, tirador de tamaño abajo a la derecha (widgets a cualquier tamaño; apps y carpetas de 1×1 a 2×2), barra con «+», páginas, «Personalizar» y «Listo».
- **Haptic Touch**: al mantener presionado un ícono el resto se desenfoca y oscurece, el ícono se levanta a 1.08× y brota un menú de cristal con los App Shortcuts. Si mueves el dedo, lo arrastras.
- **Biblioteca de apps** (última página a la derecha) en lugar del cajón: carpetas cuadradas de cristal por categoría (3 íconos grandes + mini-grid de 4 que abre la categoría), Sugerencias, Agregadas recientemente, tus categorías propias y grupos, y lista alfabética con buscador e índice A–Z (toca el buscador o tira hacia abajo).
- **Tintado camaleón** (escritorio › mantener presionado › Personalizar): Claro, Oscuro (fondo #1C1C1E), Cristal transparente (glifos monocromáticos translúcidos) y Tintado dinámico (matriz de color uniforme con el tono que elijas).

### Desenfoque real del fondo

Android 13+ protege el fondo de pantalla. En **Personalizar › Fondo para el cristal** hay dos caminos:

- **Elegir fondo…**: eliges una imagen; MiauLauncher la pone como fondo del sistema y la usa para el cristal. No necesita permisos especiales.
- **Usar mi fondo actual**: pide «Acceso a todos los archivos» (solo para leer el fondo).

Sin ninguno de los dos, el cristal usa un velo translúcido y, si tu teléfono lo permite, el desenfoque entre ventanas del sistema.

> Al actualizar desde la 0.2 se aplican una sola vez los valores nuevos (rejilla 4×6, dock de 4, resortes 0.75/400, nombres 11 sp, deslizar abajo = Spotlight). Tu escritorio, carpetas, categorías y bloqueos se conservan.

## Novedades v0.2

- **Cajón desde cualquier dirección**: abajo, arriba, izquierda, derecha o como página lateral con scroll infinito. Sigue al dedo con un resorte en Rust y se cierra con el gesto contrario.
- **5 animaciones de apertura del cajón** (deslizar, zoom, círculo que se expande, desvanecer, rebote) + efecto profundidad, desenfoque opcional y aparición escalonada.
- **7 animaciones al abrir apps** (crecer, revelar, subir, desvanecer, rebote, la de One UI o ninguna).
- **Grupos y cajones modernos**: suelta una app sobre otra para crear un grupo (se ve como carpeta en la rejilla), arrastra apps a las pestañas para meterlas en ese cajón, y barra de destinos al arrastrar (escritorio / nuevo cajón / quitar u ocultar).
- **Orden nativo en vivo**: en los cajones personalizados y en el dock arrastras y los demás íconos se apartan con animación. El principal también, si eliges «orden manual».
- **Formas procedurales**: radio de cada esquina, curvatura (de cóncava a casi recta, superelipse calculada en Rust), zoom interior, contorno, sombra, forzar forma en íconos antiguos. 10 ajustes rápidos y vista previa en vivo.
- **Fuentes**: 12 del sistema o importa cualquier .ttf/.otf; negrita, cursiva y espaciado; fuente aparte para cajón y menús.
- **Selector de color completo** (tono, saturación, brillo, opacidad, hex) para acento, cajón, buscador, pestañas, carpetas, dock, puntos, contorno…
- **Más vida**: carpetas que crecen desde el ícono, menús que brotan con rebote, íconos que rebotan al soltarlos, indicador de páginas elástico, pestañas con indicador deslizante, vibración suave al cambiar de página.
- **Arreglado el cajón "atascado"**: un toque justo cuando la página aún se acomodaba dejaba la física en modo arrastre y el pager se robaba todos los toques. Ahora hay red de seguridad en `dispatchTouchEvent`.

> Al actualizar desde la 0.1 el cajón pasa a abrirse desde abajo. Si prefieres el de antes: Ajustes › Cajón › Desde dónde se abre › Como página lateral.

## Arquitectura (y por qué no es 100 % Rust)

Los widgets de Android, la huella, el instalador de paquetes y las Google Home APIs **solo existen como APIs Java/Kotlin**: un widget de Android es una `View` que el sistema infla dentro de tu proceso, y no se puede dibujar desde una superficie de Rust. Por eso el proyecto se divide así:

| Capa | Lenguaje | Qué hace |
|---|---|---|
| `core/` (`libmiau_core.so`) | **Rust** | Modelo de páginas/carpetas/widgets/cajones/grupos, todas las ediciones (mover, agrupar, redimensionar, ordenar), persistencia atómica, buscador difuso, **física del pager y del cajón** (resortes, lanzamiento, scroll infinito, rebote elástico), transiciones y estilos de apertura, **formas procedurales** (superelipse por esquina), contraseña con **Argon2id** y bloqueo progresivo, **lector de APK/APKS/XAPK**. 17 pruebas. |
| `android/` | Kotlin (capa delgada) | Dibuja (vistas propias en Canvas, sin layouts anidados), aloja widgets reales, BiometricPrompt, PackageInstaller, notificaciones, accesibilidad y Google Home. |

Rendimiento: el pager hace **una sola llamada JNI por frame** que llena un `FloatArray` reutilizado (cero basura), aplica transformaciones de GPU (sin relayout), usa capas de hardware solo mientras anima, y los íconos se precargan fuera del hilo principal.

## Lo que pediste antes → dónde está

- **Widgets de Android reales** (AppWidgetHost, permiso de enlace, pantalla de configuración, redimensionar) + widgets propios: reloj digital/analógico, notificaciones, mensajes y Google Home.
- **Animaciones fluidas**: resorte configurable (rigidez/amortiguación), 7 transiciones (deslizar, cubo, profundidad, desvanecer, pila, rueda, voltear), rebote al tocar íconos.
- **Muchísima personalización**: rejilla, dock, tamaño y forma de íconos (círculo, squircle, gota…), texto (tamaño, color, sombra), puntos de notificación, oscurecer fondo, color de acento, opacidad del cajón, barra de estado, gestos (deslizar arriba/abajo, doble toque).
- **Cajones y grupos**: varias pestañas de cajón con sus propias apps y orden; grupos plegables dentro de cada cajón; carpetas en el escritorio (con color).
- **Buscador**: sin acentos, por iniciales (`gm` → Google Maps), subsecuencias (`wsp` → WhatsApp), tolera un error de dedo y prioriza las apps que más usas. Búsqueda web de respaldo.
- **Instalador y gestor de APKs**: instala APK, APKS y XAPK (splits), muestra versión/permisos/compatibilidad antes de instalar, detecta actualización o bajada de versión; lista apps instaladas para abrir, ver info, **extraer APK** (o .apks si tiene splits) y desinstalar. También aparece en «Abrir con…» para archivos .apk.
- **Ordenar apps como quieras**: A-Z, más usadas, recientes o manual arrastrando (cajón ⋮ › Reordenar arrastrando).
- **Scroll infinito** entre escritorio y cajón: el cajón es una página más y la tira es circular.
- **Contraseña y huella** para abrir apps (mantén presionada una app › Bloquear). Con el **bloqueo reforzado** activado (Accesibilidad) también se pide al abrirla desde notificaciones o recientes.
- **Personalizar apps**: cambiar nombre e ícono (galería o el ícono de otra app), solo visual; restablecer cuando quieras. También ocultar del cajón.
- **Accesos directos a archivos y carpetas**, con miniatura para fotos y videos.
- **Google Home**: panel y widget para encender/apagar y ajustar brillo de luces y enchufes, ver sensores.
- Extra: accesos de las apps al mantener presionado (como Nova), dock, páginas múltiples, página principal configurable.

## Instalar en el A06 5G

1. Pasa `MiauLauncher.apk` al teléfono e instálalo (permite «instalar apps desconocidas» para tu administrador de archivos).
2. Ábrelo y acepta usarlo como **pantalla de inicio**.
3. Ajustes de MiauLauncher (mantén presionado el escritorio):
   - *Acceso a notificaciones* → para los widgets y los puntos.
   - *Bloqueo reforzado* → Accesibilidad. En Android 13+ con apps instaladas por APK, primero ve a **Ajustes › Aplicaciones › MiauLauncher › ⋮ › Permitir ajustes restringidos**.
   - *Crear contraseña* (la huella funciona sin contraseña, pero conviene tener respaldo).

Gestos por defecto: deslizar arriba = cajón, abajo = notificaciones (también desde arriba del cajón), doble toque = bloquear pantalla. Los grupos se crean soltando una app sobre otra; para reordenar, mantén presionado y arrastra.

## Compilar en CachyOS

```bash
sudo pacman -S --needed rustup jdk21-openjdk unzip
rustup default stable && rustup target add aarch64-linux-android
cargo install cargo-ndk
# SDK: Android Studio, o cmdline-tools + sdkmanager con
#   platform-tools  platforms;android-35  build-tools;35.0.0  ndk;27.2.12479018
./build.sh            # pruebas de Rust + APK (y lo instala por adb si hay teléfono conectado)
```

El APK sale en `android/app/build/outputs/apk/release/app-release.apk`, firmado con la clave fija del proyecto (`android/app/miaulauncher.keystore`, desde la 0.3). La clave **no está en el repositorio** (`.gitignore`): copia `miaulauncher.keystore` a esa ruta antes de compilar y guarda un respaldo. Mientras no la borres, cada versión nueva —la que te entregue o la que compiles tú— se instala encima de la anterior sin perder nada.

## Activar Google Home

El SDK de Google Home APIs está en beta y **no está en Maven público**: hay que descargarlo con sesión iniciada.

1. Entra a <https://developers.home.google.com/apis/android/sdk>, descarga el SDK y publícalo en tu repositorio Maven local (`~/.m2`), siguiendo las instrucciones de esa página. La app de ejemplo oficial lo consume igual, con `mavenLocal()` y versión `17.1.0`.
2. En Google Cloud Console: crea un proyecto, configura la pantalla de consentimiento OAuth (agrega tu cuenta como usuario de prueba) y crea una credencial OAuth **Android** con paquete `dev.obed.miaulauncher` y el SHA-1 de tu clave:
   `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`
3. En `android/gradle.properties` pon `miau.homeSdk=true` (y ajusta `miau.homeSdkVersion` si bajaste otra versión) y recompila.
4. En el launcher: Escritorio › Google Home › Reconectar, y acepta el permiso.

Para dispositivos Matter necesitas un hub compatible con Home APIs (Nest Mini, Nest Audio, Nest Hub, Google TV Streamer…).

## Limitaciones honestas

- **No lo he probado en un teléfono físico.** La v0.3 compila sin errores, el núcleo Rust pasa sus pruebas y la interfaz se ejecutó en Android 14 simulado (Robolectric con gráficos nativos): escritorio, Haptic Touch, carpetas, Jiggle Mode, Spotlight, Biblioteca, Personalizar y los cuatro temas se dibujan bien. Lo que no se pudo ver ahí: el desenfoque de los íconos de detrás (`RenderEffect`, Android 12+) y la fluidez real en el A06.
- El desenfoque "real" necesita leer el fondo (ver arriba). Los fondos animados no se pueden muestrear: con uno puesto, el cristal usa el velo translúcido.
- **El puente real de Google Home no lo pude compilar** (el SDK requiere iniciar sesión para descargarlo). Lo escribí siguiendo la documentación y la app de ejemplo oficial; es posible que algún nombre de propiedad de sensores necesite un ajuste menor según la versión del SDK. Sin el SDK, el resto del launcher funciona normal.
- Sin el bloqueo reforzado, el bloqueo solo aplica cuando abres la app desde el launcher.
- Los accesos de apps (mantener presionado) solo aparecen si MiauLauncher es el launcher predeterminado (regla de Android).

## Estructura

```
core/                     Rust: lib.rs, model.rs, launcher.rs, search.rs, physics.rs, shape.rs, lock.rs, apk.rs, store.rs, jni_api.rs
android/app/src/main/java/dev/obed/miaulauncher/
  LauncherActivity.kt     escritorio, dock, Spotlight, modo edición, menús, carpetas, arrastrar y soltar, archivos
  AppCategories.kt        categorías automáticas de la Biblioteca
  ui/                     Glass (motor del cristal + squircle), Motion (resortes), IconRenderer (tintado camaleón),
                          AppIconView, CellLayout, ContinuousPager, PageIndicator, HapticMenu, Spotlight,
                          AppLibrary, FolderPanel, CustomizeSheet, EditMode (jiggle), WallpaperLayer, Glyph,
                          Style (fuentes), ColorPicker
  widgets/                WidgetController (AppWidgetHost) y widgets propios
  lock/                   AppLock (huella + contraseña), LockActivity, MiauAccessibility
  apk/                    ApkManagerActivity, Installer
  notif/                  NotifListener
  home/                   HomeBridge (+ src/homeSdk y src/homeStub)
  settings/               SettingsActivity
build.sh
```

## 0.5

- Abrir apps: con «Zoom» (predeterminado) la animación la dibuja el launcher (`ui/LaunchOverlay.kt`): el ícono crece hasta llenar la pantalla y al volver regresa a su lugar. One UI ignora a menudo las animaciones que un launcher de terceros pide al sistema.
- Carpetas: escala uniforme + recorte redondeado animado (`GlassFrame.setReveal`), sin deformar los íconos.
- Bloqueo de apps: contraseña, PIN o patrón (`lock/PatternView.kt`; el secreto sigue en Argon2id en Rust). Una app desbloqueada sigue abierta mientras estés en ella; el tiempo de gracia empieza al salir. Teclados, la barra de notificaciones y diálogos del sistema ya no cuentan como salir.
- Gestor de APKs con diseño iOS, barra de progreso de instalación y registro exportable (.txt).
- Ajustes › Respaldo: exportar/importar toda la configuración (.zip, `settings/Backup.kt`). No incluye `lock.json`.

## 0.5.1

- Natsuki Pet en el escritorio (`ui/NatsukiPet.kt`, Ajustes › Escritorio): pasea detrás de los íconos con los mismos saltitos, brincos y piruetas de la versión de escritorio. La gravedad sale del acelerómetro: inclinar el teléfono la hace caer hacia ese lado y sacudirlo la avienta contra los bordes. Se agarra con el dedo donde le piques (si no hay una app debajo) y se columpia; tocarla = saltito, doble toque = pirueta.
- Física: un cuerpo rígido (caja con giro) contra los bordes, pasos de 1/240 s; pruebas en `NatsukiPetTest` (Robolectric).

## 0.6.0

- Auto-actualización (`apk/Updater.kt`, Ajustes › Actualizaciones), igual que Miautify: al volver al escritorio compara `release/version.txt` de este repo con la versión instalada (como mucho cada 12 h) y, si hay una mayor, ofrece bajar `release/MiauLauncher.apk` e instalarlo encima.
- El token de GitHub solo hace falta si el repo es privado (de grano fino, solo este repo, permiso *Contents: Read-only*). Se guarda en `no_backup/update.ini`, fuera del respaldo.
- Publicar: `./release.sh X.Y.Z "mensaje"`. Los binarios de `release/` se versionan a propósito.

## 0.6.1 (auditoría)

- Fugas: avisos de animación que retenían la pantalla destruida (`Motion`), un `GlassDrawable` nuevo colgado por recarga en Clásico + cristal, vistas de widgets quitados, `SessionCallback` del instalador, íconos propios sin uso, copias de APK en caché y el fondo a tamaño completo de `WallpaperManager`.
- Segundo plano: el modo edición dejaba de verse pero seguía animando a 60 cuadros por segundo.
- Pruebas del escritorio completo: `LauncherAuditTest`. Necesitan el núcleo para PC (`cargo build --release` en `core/`) y `-Djava.library.path=…/core/target/release`; sin él se omiten.
