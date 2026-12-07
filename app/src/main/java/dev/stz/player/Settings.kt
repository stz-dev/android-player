package dev.stz.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ostrichbat2k.usbdac.UsbDacPreferences
import java.util.concurrent.CopyOnWriteArraySet

enum class OutputMode { STANDARD, SYSTEM_BIT_PERFECT, USB_DRIVER }

enum class ThemeMode(val label: String) { SYSTEM("Как в системе"), DARK("Тёмная"), LIGHT("Светлая") }

enum class Accent(val label: String, val hue: Float?) {
    ARTWORK("Из обложки", null),
    SYSTEM("Системный", null),
    BLUE("Синий", 222f),
    GREEN("Зелёный", 140f),
    PURPLE("Фиолетовый", 270f),
    ORANGE("Оранжевый", 28f),
    PINK("Розовый", 335f),
}

enum class Transition(val label: String) { GAPLESS("Без пауз"), PAUSE("Пауза 2 с"), FADE("Затухание") }

enum class SortOrder(val label: String) { LATEST("Новые"), TITLE("Название"), ARTIST("Исполнитель"), DURATION("Длина") }

data class Prefs(
    val outputMode: OutputMode = OutputMode.STANDARD,
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.ARTWORK,
    val blur: Int = 28,
    val hiddenFolders: Set<String> = emptySet(),
    val minDurationSec: Int = 0,
    val pauseOnUnplug: Boolean = true,
    val resumeOnConnect: Boolean = false,
    val restorePosition: Boolean = true,
    val transition: Transition = Transition.GAPLESS,
    val maxVolumePercent: Int = UsbDacPreferences.DEFAULT_MAX_VOLUME_PERCENT,
    val grid: Boolean = true,
    val sort: SortOrder = SortOrder.LATEST,
)

/** App settings; also the settings contract of the USB driver. */
class Settings(context: Context) : UsbDacPreferences {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<UsbDacPreferences.Listener>()

    init {
        if (!store.getBoolean("outputResetAfterBuild6", false)) {
            store.edit()
                .putInt("outputMode", OutputMode.STANDARD.ordinal)
                .putBoolean("outputResetAfterBuild6", true)
                .apply()
        }
    }

    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Prefs> = _flow.asStateFlow()
    val prefs: Prefs get() = _flow.value

    private inline fun <reified T : Enum<T>> stored(key: String, default: T): T =
        enumValues<T>().getOrElse(store.getInt(key, default.ordinal)) { default }

    private fun load(): Prefs {
        val d = Prefs()
        return Prefs(
            outputMode = stored("outputMode", d.outputMode),
            theme = stored("theme", d.theme),
            accent = stored("accent", d.accent),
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
        )
    }

    fun update(change: Prefs.() -> Prefs) {
        val old = prefs
        val new = old.change()
        if (new == old) return
        store.edit()
            .putInt("outputMode", new.outputMode.ordinal)
            .putInt("theme", new.theme.ordinal)
            .putInt("accent", new.accent.ordinal)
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
            .apply()
        _flow.value = new
        if (new.outputMode != old.outputMode) {
            listeners.forEach {
                it.onUsbEnabledChanged()
                it.onBitPerfectModeChanged()
            }
        }
        if (new.maxVolumePercent != old.maxVolumePercent) {
            listeners.forEach { it.onMaxVolumePercentChanged() }
        }
    }

    var lastTrackId: Long
        get() = store.getLong("lastTrackId", -1)
        set(value) = store.edit().putLong("lastTrackId", value).apply()

    var lastPositionMs: Long
        get() = store.getLong("lastPositionMs", 0)
        set(value) = store.edit().putLong("lastPositionMs", value).apply()

    override val enabled: Boolean get() = prefs.outputMode == OutputMode.USB_DRIVER
    override val bitPerfectMode: Boolean get() = prefs.outputMode == OutputMode.USB_DRIVER
    override var volumeDb: Int?
        get() = if (store.contains("volumeDb")) store.getInt("volumeDb", 0) else null
        set(value) {
            val edit = store.edit()
            if (value == null) edit.remove("volumeDb") else edit.putInt("volumeDb", value)
            edit.apply()
        }
    override val abxTestMode: Boolean = false
    override val volumeStepPercent: Int = 4
    override val maxVolumePercent: Int get() = prefs.maxVolumePercent.coerceIn(1, 100)
    override val manualReleaseControl: Boolean = false

    override fun registerListener(listener: UsbDacPreferences.Listener) {
        listeners.add(listener)
    }

    override fun unregisterListener(listener: UsbDacPreferences.Listener) {
        listeners.remove(listener)
    }
}
