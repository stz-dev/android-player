package dev.stz.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) { SYSTEM("Как в системе"), DARK("Тёмная"), LIGHT("Светлая") }

enum class Accent(val label: String, val hue: Float?) {
    ARTWORK("Из обложки", null),
    SYSTEM("Системный", null),
    CUSTOM("Свой", null),
}

/** Hues of the ready-made accents that builds up to 1.0.25 offered, by their stored number. */
private val OLD_ACCENT_HUES = mapOf(2 to 222, 3 to 140, 4 to 270, 5 to 28, 6 to 335)

/** One three-step scale for buttons, text, list rows and lyrics. */
enum class Size(val label: String) { SMALL("Меньше"), NORMAL("Обычно"), LARGE("Больше") }

enum class ArtShape(val label: String) {
    ROUNDED("Скруглённая"),
    SQUARE("Квадрат"),
    CIRCLE("Круг"),
    VINYL("Пластинка"),
    WAVE("Волна"),
    FLOWER("Цветок"),
    SUN("Солнце"),
}

enum class SeekStyle(val label: String) { WAVE("Волна"), LINE("Прямая") }

enum class Transition(val label: String) { GAPLESS("Без пауз"), PAUSE("Пауза 2 с") }

/** The DAC volume ceiling that a new install starts with, in percent of Android's scale. */
const val DEFAULT_MAX_VOLUME_PERCENT = 40

enum class SortOrder(val label: String) { LATEST("Новые"), TITLE("Название"), ARTIST("Исполнитель"), DURATION("Длина") }

data class Prefs(
    /** Play on a USB DAC through Lucen's own driver, past Android's mixer. */
    val usbDirect: Boolean = true,
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.ARTWORK,
    val blur: Int = 28,
    val hiddenFolders: Set<String> = emptySet(),
    val minDurationSec: Int = 0,
    val pauseOnUnplug: Boolean = true,
    val resumeOnConnect: Boolean = false,
    val restorePosition: Boolean = true,
    val transition: Transition = Transition.GAPLESS,
    val maxVolumePercent: Int = DEFAULT_MAX_VOLUME_PERCENT,
    val grid: Boolean = true,
    val sort: SortOrder = SortOrder.LATEST,
    val onlineLyrics: Boolean = true,
    val customHue: Int = 200,
    val amoled: Boolean = false,
    val backdrop: Int = 50,
    val corners: Int = 100,
    val artShape: ArtShape = ArtShape.ROUNDED,
    val listShape: ArtShape = ArtShape.ROUNDED,
    val seekStyle: SeekStyle = SeekStyle.WAVE,
    val showVolume: Boolean = true,
    val showFormat: Boolean = true,
    val buttonSize: Size = Size.NORMAL,
    val textSize: Size = Size.NORMAL,
    val listDensity: Size = Size.NORMAL,
    val lyricsSize: Size = Size.NORMAL,
    val lyricsCentered: Boolean = false,
    /** No blur, no backdrop from the cover, no moving waves or turning covers. */
    val simple: Boolean = false,
    /** Ask GitHub for a newer version on every start. */
    val autoUpdate: Boolean = true,
)

/** App settings. */
class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Prefs> = _flow.asStateFlow()
    val prefs: Prefs get() = _flow.value

    private inline fun <reified T : Enum<T>> stored(key: String, default: T): T =
        enumValues<T>().getOrElse(store.getInt(key, default.ordinal)) { default }

    private fun load(): Prefs {
        val d = Prefs()
        // The ready-made accents became "own" with the same hue.
        var customHue = store.getInt("customHue", d.customHue)
        val accent = if (store.contains("accent2")) {
            stored("accent2", d.accent)
        } else {
            when (val old = store.getInt("accent", -1)) {
                0 -> Accent.ARTWORK
                1 -> Accent.SYSTEM
                7 -> Accent.CUSTOM
                in OLD_ACCENT_HUES -> Accent.CUSTOM.also { customHue = OLD_ACCENT_HUES.getValue(old) }
                else -> d.accent
            }
        }
        return Prefs(
            usbDirect = store.getBoolean("usbDirect", d.usbDirect),
            theme = stored("theme", d.theme),
            accent = accent,
            blur = store.getInt("blur", d.blur),
            hiddenFolders = store.getStringSet("hiddenFolders", emptySet())!!.toSet(),
            minDurationSec = store.getInt("minDurationSec", d.minDurationSec),
            pauseOnUnplug = store.getBoolean("pauseOnUnplug", d.pauseOnUnplug),
            resumeOnConnect = store.getBoolean("resumeOnConnect", d.resumeOnConnect),
            restorePosition = store.getBoolean("restorePosition", d.restorePosition),
            transition = stored("transition", d.transition),
            maxVolumePercent = store.getInt("maxVolumePercent", d.maxVolumePercent),
            grid = store.getBoolean("grid", d.grid),
            sort = stored("sort", d.sort),
            onlineLyrics = store.getBoolean("onlineLyrics", d.onlineLyrics),
            customHue = customHue,
            amoled = store.getBoolean("amoled", d.amoled),
            backdrop = store.getInt("backdrop", d.backdrop),
            corners = store.getInt("corners", d.corners),
            artShape = stored("artShape", d.artShape),
            listShape = stored("listShape", d.listShape),
            seekStyle = stored("seekStyle", d.seekStyle),
            showVolume = store.getBoolean("showVolume", d.showVolume),
            showFormat = store.getBoolean("showFormat", d.showFormat),
            buttonSize = stored("buttonSize", d.buttonSize),
            textSize = stored("textSize", d.textSize),
            listDensity = stored("listDensity", d.listDensity),
            lyricsSize = stored("lyricsSize", d.lyricsSize),
            lyricsCentered = store.getBoolean("lyricsCentered", d.lyricsCentered),
            simple = store.getBoolean("simple", d.simple),
            autoUpdate = store.getBoolean("autoUpdate", d.autoUpdate),
        )
    }

    fun update(change: Prefs.() -> Prefs) {
        val old = prefs
        val new = old.change()
        if (new == old) return
        store.edit()
            .putBoolean("usbDirect", new.usbDirect)
            .putInt("theme", new.theme.ordinal)
            .putInt("accent2", new.accent.ordinal)
            .putInt("blur", new.blur)
            .putStringSet("hiddenFolders", new.hiddenFolders)
            .putInt("minDurationSec", new.minDurationSec)
            .putBoolean("pauseOnUnplug", new.pauseOnUnplug)
            .putBoolean("resumeOnConnect", new.resumeOnConnect)
            .putBoolean("restorePosition", new.restorePosition)
            .putInt("transition", new.transition.ordinal)
            .putInt("maxVolumePercent", new.maxVolumePercent)
            .putBoolean("grid", new.grid)
            .putInt("sort", new.sort.ordinal)
            .putBoolean("onlineLyrics", new.onlineLyrics)
            .putInt("customHue", new.customHue)
            .putBoolean("amoled", new.amoled)
            .putInt("backdrop", new.backdrop)
            .putInt("corners", new.corners)
            .putInt("artShape", new.artShape.ordinal)
            .putInt("listShape", new.listShape.ordinal)
            .putInt("seekStyle", new.seekStyle.ordinal)
            .putBoolean("showVolume", new.showVolume)
            .putBoolean("showFormat", new.showFormat)
            .putInt("buttonSize", new.buttonSize.ordinal)
            .putInt("textSize", new.textSize.ordinal)
            .putInt("listDensity", new.listDensity.ordinal)
            .putInt("lyricsSize", new.lyricsSize.ordinal)
            .putBoolean("lyricsCentered", new.lyricsCentered)
            .putBoolean("simple", new.simple)
            .putBoolean("autoUpdate", new.autoUpdate)
            .apply()
        _flow.value = new
    }

    var lastTrackId: Long
        get() = store.getLong("lastTrackId", -1)
        set(value) = store.edit().putLong("lastTrackId", value).apply()

    var lastPositionMs: Long
        get() = store.getLong("lastPositionMs", 0)
        set(value) = store.edit().putLong("lastPositionMs", value).apply()

    /** The queue of the last session, as track ids in play order. */
    var queueIds: List<Long>
        get() = ids("queueIds")
        set(value) = store.edit().putString("queueIds", value.joinToString(",")).apply()

    /** The queue's order before it was shuffled, to return to. */
    var originalOrder: List<Long>
        get() = ids("originalOrder")
        set(value) = store.edit().putString("originalOrder", value.joinToString(",")).apply()

    var shuffle: Boolean
        get() = store.getBoolean("shuffle", false)
        set(value) = store.edit().putBoolean("shuffle", value).apply()

    var repeatMode: Int
        get() = store.getInt("repeatMode", 0)
        set(value) = store.edit().putInt("repeatMode", value).apply()

    private fun ids(key: String): List<Long> =
        store.getString(key, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
}
