package dev.obed.miaulauncher

import android.content.pm.ApplicationInfo

/** Una carpeta de la Biblioteca de apps. */
data class LibCategory(
    val id: String,
    val name: String,
    val apps: List<AppV>,
    val kind: Kind,
    val tabId: Long? = null,
    val groupId: Long? = null,
    val color: Int? = null,
) {
    enum class Kind { SUGGESTED, RECENT, TAB, GROUP, AUTO }
    val editable get() = kind == Kind.TAB || kind == Kind.GROUP
}

/** Lo que se sabe de una app para clasificarla. */
data class CatInfo(val category: Int, val system: Boolean, val game: Boolean)

/**
 * Agrupa las apps automáticamente como la Biblioteca de apps de iOS. Orden de decisión:
 *  1. Lo que elegiste a mano («Mover a categoría…»).
 *  2. Juego: si la app se declara juego o trae un motor de juegos (Unity, Unreal, Godot, GameMaker…).
 *  3. La categoría que declara la app (ApplicationInfo.category).
 *  4. Pistas por nombre de paquete, comparando palabras completas (así «sleepyjack» no cae en «sleep»).
 *  5. Apps del sistema → Utilidades; el resto → Otras.
 */
object AppCategories {
    /** Una pista coincide si alguna parte del paquete es igual; con «*» al final, si empieza así; con «.», si aparece tal cual. */
    private class Rule(val name: String, val androidCategory: Int?, hints: String) {
        val exact = HashSet<String>()
        val prefix = ArrayList<String>()
        val contains = ArrayList<String>()
        init {
            hints.split(' ').filter { it.isNotBlank() }.forEach { h ->
                when {
                    h.contains('.') -> contains += h
                    h.endsWith("*") -> prefix += h.dropLast(1)
                    else -> exact += h
                }
            }
        }
        fun matches(pkg: String, parts: List<String>) =
            parts.any { it in exact || prefix.any { p -> it.startsWith(p) } } || contains.any { pkg.contains(it) }
    }

    const val GAMES = "Juegos"
    const val UTILITIES = "Utilidades"
    const val OTHER = "Otras"

    private val RULES = listOf(
        Rule("Redes sociales", ApplicationInfo.CATEGORY_SOCIAL,
            "whatsapp telegram messenger instagram facebook katana orca musically twitter snapchat discord securesms reddit barcelona " +
                "pinterest linkedin messaging mms dialer contacts bluesky mastodon naver.line viber skype* threads tumblr"),
        Rule("Entretenimiento", ApplicationInfo.CATEGORY_VIDEO,
            "netflix youtube primevideo avod disney* hbo* wbd twitch crunchyroll vix plex* kodi pluto* paramount* starplus mubi tv vlc videoplayer"),
        Rule("Música y audio", ApplicationInfo.CATEGORY_AUDIO,
            "spotify music deezer soundcloud podcast* radio* shazam audible tidal metrolist voicenote soundrecorder"),
        Rule("Fotos y video", ApplicationInfo.CATEGORY_IMAGE,
            "camera* gallery* photos snapseed capcut lightroom* picsart vsco photoeditor screenrecorder lensa inshot*"),
        Rule(GAMES, ApplicationInfo.CATEGORY_GAME,
            "game* games supercell roblox mojang minecraft* epicgames nintendo playgames com.king. riotgames garena* activision com.ea. " +
                "gameloft miniclip rovio netmarble mihoyo hoyoverse freefire* com.dts. kiloo outfit7 voodoo ketchapp"),
        Rule("Productividad", ApplicationInfo.CATEGORY_PRODUCTIVITY,
            "docs sheets slides office* word excel powerpoint notion* calendar keep notes drive dropbox gm outlook email mail bank* bbva* " +
                "bancomer santander* banorte* banamex* com.nu. paypal mercadopago* wallet finance* teams zoom* meet slack trello todo* tasks " +
                "pdf* evernote onedrive authenticator"),
        Rule("Educación", null, "classroom duolingo khan* moodle canvas* edu school* photomath brainly quizlet coursera udemy*"),
        Rule("Navegación y viajes", ApplicationInfo.CATEGORY_MAPS,
            "maps waze ubercab uber didi* indriver cabify transit* moovit* airbnb booking flight* tripadvisor trivago expedia"),
        Rule("Noticias y lectura", ApplicationInfo.CATEGORY_NEWS, "news* kindle books reader wattpad medium flipboard comic* manga* webtoon*"),
        Rule("Compras y comida", null,
            "amazon* mercadolibre* shein* temu aliexpress* walmart* rappi* ubereats didifood shop* ebay liverpool coppel costco oxxo* starbucks mcdonalds dominos"),
        Rule("Salud y deporte", null, "health* shealth fitness* strava workout* sleep running nike yoga* meditation* calm headspace"),
        Rule(UTILITIES, ApplicationInfo.CATEGORY_ACCESSIBILITY,
            "calculator popupcalculator calc clock clockpackage deskclock files myfiles documentsui settings weather* translate scanner* " +
                "flashlight compass chrome firefox browser sbrowser opera* brave duckduckgo vpn* keyboard inputmethod honeyboard launcher* miau* " +
                "vending samsungapps smartthings wear* bixby* assistant googlequicksearchbox lens phone"),
    )

    /** Nombres de las categorías automáticas (para «Mover a categoría…»). */
    val NAMES: List<String> = RULES.map { it.name } + OTHER

    fun categorize(apps: List<AppV>, info: (String) -> CatInfo?, manual: (String) -> String?): List<LibCategory> {
        val buckets = LinkedHashMap<String, MutableList<AppV>>()
        RULES.forEach { buckets[it.name] = ArrayList() }
        buckets[OTHER] = ArrayList()
        for (a in apps) buckets.getOrPut(categoryOf(a, info(a.key), manual(a.key))) { ArrayList() }.add(a)
        return buckets.filterValues { it.isNotEmpty() }
            .map { (name, list) -> LibCategory("auto:$name", name, list, LibCategory.Kind.AUTO) }
            .sortedWith(compareBy<LibCategory> { it.name == OTHER }.thenByDescending { it.apps.size })
    }

    fun categoryOf(a: AppV, ci: CatInfo?, manual: String?): String {
        if (manual != null && manual in NAMES) return manual
        val info = ci ?: CatInfo(ApplicationInfo.CATEGORY_UNDEFINED, false, false)
        if (info.game || info.category == ApplicationInfo.CATEGORY_GAME) return GAMES
        val pkg = a.pkg.lowercase()
        val parts = pkg.split('.', '_', '-')
        val byHint = RULES.firstOrNull { it.matches(pkg, parts) }
        val byCategory = RULES.firstOrNull { it.androidCategory != null && it.androidCategory == info.category }
        val rule = when {
            byCategory != null && byHint?.name == "Educación" -> byHint
            byCategory != null -> byCategory
            byHint != null -> byHint
            info.system -> RULES.last()
            else -> null
        }
        return rule?.name ?: OTHER
    }

    /** Huellas de motores de juego dentro del APK (bibliotecas nativas y datos). */
    val ENGINE_MARKERS = listOf(
        "libunity.so", "libil2cpp.so", "assets/bin/Data/", "libUE4.so", "libUnreal.so", "libUnrealGame", "libgodot_android.so",
        "libyoyo.so", "libcocos2d", "libcocos", "libgdx.so", "libdmengine", "liblove.so", "librenpy", "libcorona.so", "libsolar2d",
        "libfmod.so", "libGameActivity", "libgame.so", "libMyGame.so", "libsfml", "libmonogame", "libhxcpp", "libApplicationMain.so",
    )
}
