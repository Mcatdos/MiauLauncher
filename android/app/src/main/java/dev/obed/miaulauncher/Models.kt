package dev.obed.miaulauncher

import android.content.ComponentName
import org.json.JSONArray
import org.json.JSONObject

fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key, "").ifEmpty { null }
fun JSONObject.u32(key: String, def: Int): Int = if (has(key) && !isNull(key)) optLong(key).toInt() else def
inline fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }

data class AppV(
    val key: String,
    val pkg: String,
    val label: String,
    val originalLabel: String,
    val iconPath: String?,
    val locked: Boolean,
    val hidden: Boolean,
) {
    val component: ComponentName? get() = ComponentName.unflattenFromString(key)

    companion object {
        fun from(o: JSONObject) = AppV(
            key = o.getString("key"),
            pkg = o.getString("package"),
            label = o.optString("label"),
            originalLabel = o.optString("original_label"),
            iconPath = o.str("icon_path"),
            locked = o.optBoolean("locked"),
            hidden = o.optBoolean("hidden"),
        )
    }
}

sealed class ItemV {
    data class App(val app: AppV) : ItemV()
    data class Folder(val id: Long, val name: String, val apps: List<AppV>, val color: Int?) : ItemV()
    data class Widget(val id: Long, val kind: JSONObject) : ItemV() {
        val kindType: String get() = kind.optString("type")
    }
    data class FileItem(val id: Long, val uri: String, val name: String, val mime: String, val iconPath: String?) : ItemV()

    companion object {
        fun from(o: JSONObject): ItemV = when (o.getString("type")) {
            "app" -> App(AppV.from(o))
            "folder" -> Folder(
                o.getLong("id"), o.getString("name"),
                o.getJSONArray("apps").map(AppV::from),
                if (o.isNull("color")) null else o.optLong("color").toInt(),
            )
            "widget" -> Widget(o.getLong("id"), o.getJSONObject("kind"))
            else -> FileItem(o.getLong("id"), o.getString("uri"), o.getString("name"), o.optString("mime"), o.str("icon_path"))
        }
    }
}

data class PlacedV(val item: ItemV, val x: Int, val y: Int, val w: Int, val h: Int)

data class HomeV(val pages: List<List<PlacedV>>, val dock: List<ItemV>, val homePage: Int, val cols: Int, val rows: Int) {
    companion object {
        fun load(): HomeV {
            val o = JSONObject(Core.homeJson())
            val pages = o.getJSONArray("pages")
            return HomeV(
                pages = (0 until pages.length()).map { i ->
                    pages.getJSONArray(i).map { p ->
                        PlacedV(ItemV.from(p.getJSONObject("item")), p.getInt("x"), p.getInt("y"), p.getInt("w"), p.getInt("h"))
                    }
                },
                dock = o.getJSONArray("dock").map(ItemV::from),
                homePage = o.optInt("home_page"),
                cols = o.optInt("cols", 4),
                rows = o.optInt("rows", 6),
            )
        }
    }
}

data class GroupV(val id: Long, val name: String, val color: Int?, val apps: List<AppV>)

sealed class DrawerItem {
    abstract val token: String
    data class App(val app: AppV) : DrawerItem() { override val token get() = app.key }
    data class Group(val g: GroupV) : DrawerItem() { override val token get() = "g:${g.id}" }
}

data class TabV(val id: Long, val name: String, val custom: Boolean)

data class DrawerV(val tabs: List<TabV>, val tab: Long, val custom: Boolean, val sort: String, val entries: List<DrawerItem>) {
    /** El usuario puede reordenar arrastrando: cajones personalizados siempre; el principal si está en orden manual. */
    val reorderable get() = custom || sort == "custom"

    companion object {
        fun load(tab: Long): DrawerV {
            val o = JSONObject(Core.drawerJson(tab))
            return DrawerV(
                tabs = o.getJSONArray("tabs").map { TabV(it.getLong("id"), it.getString("name"), it.optBoolean("custom")) },
                tab = o.getLong("tab"),
                custom = o.optBoolean("custom"),
                sort = o.optString("sort", "alphabetical"),
                entries = o.getJSONArray("entries").map { e ->
                    if (e.getString("type") == "group") DrawerItem.Group(GroupV(e.getLong("id"), e.getString("name"),
                        if (e.isNull("color")) null else e.optLong("color").toInt(), e.getJSONArray("apps").map(AppV::from)))
                    else DrawerItem.App(AppV.from(e))
                },
            )
        }
    }
}

fun searchApps(q: String, limit: Int = 30): List<AppV> = JSONArray(Core.searchJson(q, limit)).map(AppV::from)
fun hiddenApps(): List<AppV> = JSONArray(Core.hiddenJson()).map(AppV::from)

data class EditRes(val ok: Boolean, val error: String?, val id: Long?, val page: Int?, val x: Int?, val y: Int?, val removedWidgets: List<Int>)

/** Constructores de ediciones (ver enum `Edit` en core/src/launcher.rs). */
object Edits {
    fun run(o: JSONObject): EditRes {
        val r = JSONObject(Core.edit(o.toString()))
        val placed = r.optJSONArray("placed")
        val rw = r.optJSONArray("removed_widgets")
        return EditRes(
            ok = r.optBoolean("ok"),
            error = r.str("error"),
            id = if (r.has("id")) r.getLong("id") else null,
            page = placed?.getInt(0),
            x = placed?.getInt(1),
            y = placed?.getInt(2),
            removedWidgets = rw?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList(),
        )
    }

    private fun op(name: String, vararg kv: Pair<String, Any?>) = JSONObject().apply {
        put("op", name)
        kv.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) }
    }

    private fun keys(list: List<String>?) = list?.let { JSONArray(it) }

    fun addApp(key: String, page: Int? = null, x: Int? = null, y: Int? = null) =
        op("add_to_home", "item" to JSONObject().put("type", "app").put("key", key), "page" to page, "x" to x, "y" to y, "w" to 1, "h" to 1)

    fun addWidget(kind: JSONObject, page: Int?, w: Int, h: Int) =
        op("add_to_home", "item" to JSONObject().put("type", "widget").put("kind", kind), "page" to page, "x" to null, "y" to null, "w" to w, "h" to h)

    fun addFile(uri: String, name: String, mime: String, page: Int?) =
        op("add_to_home", "item" to JSONObject().put("type", "file").put("uri", uri).put("name", name).put("mime", mime),
            "page" to page, "x" to null, "y" to null, "w" to 1, "h" to 1)

    fun move(page: Int, x: Int, y: Int, toPage: Int, toX: Int, toY: Int) =
        op("move_item", "page" to page, "x" to x, "y" to y, "to_page" to toPage, "to_x" to toX, "to_y" to toY)

    fun dropOnto(page: Int, x: Int, y: Int, toPage: Int, toX: Int, toY: Int) =
        op("drop_onto", "page" to page, "x" to x, "y" to y, "to_page" to toPage, "to_x" to toX, "to_y" to toY)

    fun resize(page: Int, x: Int, y: Int, w: Int, h: Int) = op("resize_item", "page" to page, "x" to x, "y" to y, "w" to w, "h" to h)
    fun remove(page: Int, x: Int, y: Int) = op("remove_item", "page" to page, "x" to x, "y" to y)
    fun addPage(at: Int?) = op("add_page", "at" to at)
    fun removePage(i: Int) = op("remove_page", "index" to i)
    fun setHomePage(i: Int) = op("set_home_page", "index" to i)

    fun renameFolder(id: Long, name: String) = op("rename_folder", "id" to id, "name" to name)
    fun folderColor(id: Long, color: Int?) = op("set_folder_color", "id" to id, "color" to color?.toLong()?.and(0xFFFFFFFFL))
    fun addToFolder(id: Long, key: String) = op("add_to_folder", "id" to id, "key" to key)
    fun removeFromFolder(id: Long, key: String) = op("remove_from_folder", "id" to id, "key" to key)

    fun setDock(keys: List<String>) = op("set_dock", "keys" to JSONArray(keys))

    fun setLabel(key: String, label: String?) = op("set_app_label", "key" to key, "label" to label)
    fun setIcon(key: String, path: String?) = op("set_app_icon", "key" to key, "path" to path)
    fun setHidden(key: String, hidden: Boolean) = op("set_hidden", "key" to key, "hidden" to hidden)
    fun setLocked(key: String, locked: Boolean) = op("set_locked", "key" to key, "locked" to locked)
    fun resetApp(key: String) = op("reset_app", "key" to key)

    fun addTab(name: String, apps: List<String>?) = op("add_tab", "name" to name, "apps" to keys(apps))
    fun removeTab(id: Long) = op("remove_tab", "id" to id)
    fun renameTab(id: Long, name: String) = op("rename_tab", "id" to id, "name" to name)
    fun setTabApps(id: Long, apps: List<String>?) = op("set_tab_apps", "id" to id, "apps" to keys(apps))
    fun setSort(tab: Long, sort: String) = op("set_sort", "tab" to tab, "sort" to sort)
    fun reorderDrawer(tab: Long, order: List<String>) = op("reorder_drawer", "tab" to tab, "order" to JSONArray(order))
    fun addGroup(tab: Long, name: String, apps: List<String>) = op("add_group", "tab" to tab, "name" to name, "apps" to JSONArray(apps))
    fun removeGroup(tab: Long, id: Long) = op("remove_group", "tab" to tab, "id" to id)
    fun renameGroup(tab: Long, id: Long, name: String) = op("rename_group", "tab" to tab, "id" to id, "name" to name)
    fun setGroupApps(tab: Long, id: Long, apps: List<String>) = op("set_group_apps", "tab" to tab, "id" to id, "apps" to JSONArray(apps))
    fun addToTab(tab: Long, key: String) = op("add_to_tab", "tab" to tab, "key" to key)
    fun removeFromTab(tab: Long, key: String) = op("remove_from_tab", "tab" to tab, "key" to key)
    fun moveInDrawer(tab: Long, token: String, index: Int) = op("move_in_drawer", "tab" to tab, "key" to token, "to_index" to index)
    fun addToGroup(tab: Long, id: Long, key: String) = op("add_to_group", "tab" to tab, "id" to id, "key" to key)
    fun removeFromGroup(tab: Long, id: Long, key: String) = op("remove_from_group", "tab" to tab, "id" to id, "key" to key)
    fun groupColor(tab: Long, id: Long, color: Int?) = op("set_group_color", "tab" to tab, "id" to id, "color" to color?.toLong()?.and(0xFFFFFFFFL))
    fun reorderFolder(id: Long, apps: List<String>) = op("reorder_folder", "id" to id, "apps" to JSONArray(apps))
}

/** Configuración (espejo de `Config` en core/src/model.rs). */
class Cfg(val o: JSONObject) {
    fun s(k: String, d: String): String = if (o.isNull(k)) d else o.optString(k, d)
    fun i(k: String, d: Int) = o.optInt(k, d)
    fun f(k: String, d: Float) = o.optDouble(k, d.toDouble()).toFloat()
    fun b(k: String, d: Boolean) = o.optBoolean(k, d)
    fun c(k: String, d: Long) = o.u32(k, d.toInt())
    fun path(k: String): String? = o.str(k)

    // Escritorio
    val gridCols get() = i("grid_cols", 4)
    val gridRows get() = i("grid_rows", 6)
    val dockSlots get() = i("dock_slots", 5)
    val showDock get() = b("show_dock", true)
    val dockBg get() = c("dock_bg", 0)
    val dockRadius get() = f("dock_radius", 28f)
    val pageIndicator get() = s("page_indicator", "dots")
    val statusBarVisible get() = b("status_bar_visible", true)
    val wallpaperDim get() = f("wallpaper_dim", 0f)
    val showBadges get() = b("show_badges", true)
    val badgeColor get() = c("badge_color", 0xFFFF8A3D)
    // Íconos
    val iconScale get() = i("icon_size_pct", 100) / 100f
    val drawerIconScale get() = i("drawer_icon_size_pct", 92) / 100f
    val iconShape get() = s("icon_shape", "system")
    val shapeRadii get() = floatArrayOf(f("shape_tl", .32f), f("shape_tr", .32f), f("shape_br", .32f), f("shape_bl", .32f))
    val shapeExponent get() = f("shape_exponent", 3.2f)
    val iconInnerScale get() = f("icon_inner_scale", 1f)
    val iconForceShape get() = b("icon_force_shape", false)
    val iconBgColor get() = c("icon_bg_color", 0xFFFFFFFF)
    val iconOutlineWidth get() = f("icon_outline_width", 0f)
    val iconOutlineColor get() = c("icon_outline_color", 0x55FFFFFF)
    val iconShadow get() = b("icon_shadow", false)
    // Texto
    val showLabelsHome get() = b("show_labels_home", true)
    val labelSizeSp get() = f("label_size_sp", 12f)
    val labelColor get() = c("label_color", 0xFFFFFFFF)
    val labelShadow get() = b("label_shadow", true)
    val labelFont get() = s("label_font", "sans-serif")
    val labelFontPath get() = path("label_font_path")
    val labelBold get() = b("label_bold", false)
    val labelItalic get() = b("label_italic", false)
    val labelSpacing get() = f("label_spacing", 0f)
    val uiFont get() = s("ui_font", "sans-serif-medium")
    val uiFontPath get() = path("ui_font_path")
    val uiBold get() = b("ui_bold", false)
    // Cajón
    val drawerMode get() = s("drawer_mode", "bottom")
    val pagerDrawer get() = drawerMode == "pager"
    val drawerDir get() = when (drawerMode) { "top" -> 1; "left" -> 2; "right" -> 3; else -> 0 }
    val drawerOpenAnim get() = s("drawer_open_anim", "slide")
    val drawerAnimIndex get() = DRAWER_ANIMS.indexOf(drawerOpenAnim).coerceAtLeast(0)
    val drawerCols get() = i("drawer_cols", 5)
    val showLabelsDrawer get() = b("show_labels_drawer", true)
    val drawerBg get() = c("drawer_bg", 0xEB121216)
    val drawerLabelColor get() = c("drawer_label_color", 0xFFFFFFFF)
    val drawerTextColor get() = c("drawer_text_color", 0xFFFFFFFF)
    val drawerCorner get() = f("drawer_corner_radius", 28f)
    val drawerRowSpacing get() = f("drawer_row_spacing", 6f)
    val drawerPadding get() = f("drawer_padding", 8f)
    val drawerBlur get() = b("drawer_blur", false)
    val drawerDepth get() = b("drawer_depth", true)
    val drawerStagger get() = b("drawer_stagger", true)
    val showSearchBar get() = b("show_search_bar", true)
    val searchBottom get() = s("search_position", "top") == "bottom"
    val searchBg get() = c("search_bg", 0x26FFFFFF)
    val showTabs get() = b("show_tabs", true)
    val tabStyle get() = s("tab_style", "pill")
    val tabActive get() = c("tab_active_color", 0xFFFF8A3D)
    val tabInactive get() = c("tab_inactive_color", 0x26FFFFFF)
    val accent get() = c("accent", 0xFFFF8A3D)
    // Carpetas
    val folderBg get() = c("folder_bg", 0xEE1C1C22)
    val folderCorner get() = f("folder_corner_radius", 28f)
    val folderColumns get() = i("folder_columns", 4)
    // Animación
    val transition get() = s("transition", "slide")
    val transitionIndex get() = TRANSITIONS.indexOf(transition).coerceAtLeast(0)
    val infiniteScroll get() = b("infinite_scroll", true)
    val stiffness get() = f("spring_stiffness", 420f)
    val damping get() = f("spring_damping", 0.86f)
    val openAnimMs get() = i("open_anim_ms", 260).toLong()
    val appOpenAnim get() = s("app_open_anim", "zoom")
    val haptics get() = b("haptics", true)
    val pageHaptics get() = b("page_haptics", true)
    // Gestos y bloqueo
    val swipeDown get() = s("swipe_down", "notifications")
    val swipeUp get() = s("swipe_up", "drawer")
    val doubleTap get() = s("double_tap", "lock_screen")
    val lockGrace get() = i("lock_grace_seconds", 30)
    val preferBiometric get() = b("prefer_biometric", true)
    // Apariencia espacial (v0.3)
    val iconTheme get() = s("icon_theme", "light")
    val iconTint get() = c("icon_tint", 0xFF6FA8FF)
    val glassIntensity get() = f("glass_intensity", 1f)
    val lookVersion get() = i("look_version", 0)
    val uiStyle get() = s("ui_style", "ios")
    val classicGlass get() = b("classic_glass", false)
    val classicIosMotion get() = b("classic_ios_motion", false)
    val blurContent get() = b("blur_content", true)
    val lockType get() = s("lock_type", "password")
    val petEnabled get() = b("pet_enabled", true)

    fun save(): Boolean {
        val r = JSONObject(Core.setConfig(o.toString()))
        if (r.optBoolean("ok")) MiauApp.instance.configVersion++
        return r.optBoolean("ok")
    }

    companion object {
        val TRANSITIONS = listOf("slide", "cube", "depth", "fade", "stack", "rotate", "flip")
        val DRAWER_ANIMS = listOf("slide", "zoom", "reveal", "fade", "pop")
        fun load() = Cfg(JSONObject(Core.configJson()))
    }
}

/** Valores del aspecto espacial "iOS 27" (v0.3). Se aplican una vez al actualizar y al restablecer. */
object LookPreset {
    const val VERSION = 3
    fun apply(o: JSONObject) {
        o.put("ui_style", "ios")
        o.put("grid_cols", 4).put("grid_rows", 6).put("dock_slots", 4).put("show_dock", true)
            .put("drawer_mode", "pager").put("infinite_scroll", false).put("transition", "slide")
            .put("spring_stiffness", 400.0).put("spring_damping", 0.75)
            .put("label_size_sp", 11.0).put("label_font", "sans-serif-medium").put("label_shadow", true)
            .put("label_color", 0xFFFFFFFFL).put("folder_columns", 3).put("swipe_down", "search")
            .put("swipe_up", "drawer").put("app_open_anim", "zoom").put("page_indicator", "dots")
            .put("look_version", VERSION)
        if (!o.has("icon_theme") || o.isNull("icon_theme")) o.put("icon_theme", "light")
    }

    /** Estilo clásico de la 0.2 (Nova): cajón desde abajo, dock de 5, scroll infinito, deslizar abajo = notificaciones. */
    fun applyClassic(o: JSONObject) {
        o.put("ui_style", "classic").put("drawer_mode", "bottom").put("dock_slots", 5).put("label_size_sp", 12.0)
            .put("label_font", "sans-serif").put("infinite_scroll", true).put("swipe_down", "notifications")
            .put("swipe_up", "drawer").put("page_indicator", "dots").put("folder_columns", 4)
    }
}
