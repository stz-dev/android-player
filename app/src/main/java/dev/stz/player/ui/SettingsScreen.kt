package dev.stz.player.ui

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.stz.player.Accent
import dev.stz.player.ArtShape
import dev.stz.player.SeekStyle
import dev.stz.player.Size
import dev.stz.player.ThemeMode
import dev.stz.player.Transition
import kotlin.math.roundToInt

enum class SubPage {
    OUTPUT, STATS, FOLDERS, APPEARANCE, PLAYER, TEXT, PLAYBACK, LIBRARY, UPDATES;

    val parent: SubPage? get() = if (this == FOLDERS) LIBRARY else null
}

@Composable
fun SettingsScreen(model: PlayerViewModel, padding: PaddingValues, onOpen: (SubPage) -> Unit) {
    val prefs by model.app.settings.flow.collectAsState()

    @Composable
    fun link(page: SubPage, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
        BlockRow(
            title,
            subtitle,
            Modifier.clickable { onOpen(page) },
            leading = { LinkIcon(icon) },
            trailing = { Chevron() },
        )
    }

    GlassScreen("Настройки", padding) {
        group(
            { link(SubPage.OUTPUT, Icons.Rounded.GraphicEq, "Звук и ЦАП", outputSummary(model)) },
            { link(SubPage.PLAYBACK, Icons.Rounded.PlayCircle, "Воспроизведение", "Наушники, переходы, продолжение") },
        )
        item { Column(Modifier.padding(top = 14.dp)) {} }
        group(
            { link(SubPage.APPEARANCE, Icons.Rounded.Palette, "Внешний вид", "Тема, цвета, фон, обложки в списках") },
            { link(SubPage.PLAYER, Icons.Rounded.Smartphone, "Экран плеера", "Обложка, линия песни, кнопки") },
            { link(SubPage.TEXT, Icons.Rounded.Lyrics, "Текст и субтитры", "Шрифт, списки, тексты песен") },
        )
        item { Column(Modifier.padding(top = 14.dp)) {} }
        group(
            { link(SubPage.LIBRARY, Icons.Rounded.LibraryMusic, "Библиотека", "Папки и короткие файлы") },
            { link(SubPage.STATS, Icons.Rounded.BarChart, "Статистика", "Что, сколько и в каком качестве") },
        )
        item { Column(Modifier.padding(top = 14.dp)) {} }
        group(
            { link(SubPage.UPDATES, Icons.Rounded.SystemUpdate, "Обновления", "Версия ${model.app.updater.versionName}") },
        )
    }
}

@Composable
fun UpdatesScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val updater = model.app.updater
    val scope = rememberCoroutineScope()
    // null: not asked yet; then the answer of the last check.
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val prefs by model.app.settings.flow.collectAsState()
    GlassScreen("Обновления", padding, onBack) {
        group(
            {
                SwitchRow("Проверять при запуске", "Сообщать о новой версии, когда открываешь приложение", prefs.autoUpdate) {
                    model.app.settings.update { copy(autoUpdate = it) }
                }
            },
            { BlockRow("Установлена версия", updater.versionName, Modifier, leading = { LinkIcon(Icons.Rounded.SystemUpdate) }) },
            {
                BlockRow(
                    if (busy) "Проверяю…" else "Проверить обновления",
                    status ?: "Новые версии берутся с GitHub",
                    Modifier.clickable(enabled = !busy) {
                        busy = true
                        scope.launch {
                            status = when (updater.checkNow()) {
                                true -> "Есть новая версия"
                                false -> "Это последняя версия"
                                null -> "Не получилось проверить. Нет интернета?"
                            }
                            busy = false
                        }
                    },
                    leading = { LinkIcon(Icons.Rounded.Refresh) },
                )
            },
        )
    }
}

@Composable
fun AppearanceScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val settings = model.app.settings
    val prefs by settings.flow.collectAsState()
    GlassScreen("Внешний вид", padding, onBack) {
        item { GroupTitle("Тема") }
        group(
            { Choice("Тема", ThemeMode.entries, prefs.theme, { it.label }) { settings.update { copy(theme = it) } } },
            {
                SwitchRow("Чисто чёрный фон", "Для AMOLED, в тёмной теме", prefs.amoled) {
                    settings.update { copy(amoled = it) }
                }
            },
        )
        item { GroupTitle("Цвет") }
        group(
            { Choice("Акцентный цвет", Accent.entries, prefs.accent, { it.label }) { settings.update { copy(accent = it) } } },
            if (prefs.accent == Accent.CUSTOM) {
                { SliderRow("Оттенок", prefs.customHue, 0..359, "°") { settings.update { copy(customHue = it) } } }
            } else {
                null
            },
        )
        item { GroupTitle("Обложки песен") }
        group(
            {
                // A record does not read at list size, so it is offered only for the player.
                Choice("Форма в библиотеке и списках", ArtShape.entries - ArtShape.VINYL, prefs.listShape, { it.label }) {
                    settings.update { copy(listShape = it) }
                }
            },
        )
        item { GroupTitle("Фон и блоки") }
        group(
            {
                SwitchRow("Простой вид", "Без размытия, фона из обложки и анимаций", prefs.simple) {
                    settings.update { copy(simple = it) }
                }
            },
            if (prefs.simple) null else {
                { SliderRow("Обложка на фоне", prefs.backdrop, 0..100, "%") { settings.update { copy(backdrop = it) } } }
            },
            if (prefs.simple) null else {
                { SliderRow("Размытие стекла", prefs.blur, 0..60, "") { settings.update { copy(blur = it) } } }
            },
            { SliderRow("Скругление блоков", prefs.corners, 0..150, "%") { settings.update { copy(corners = it) } } },
        )
    }
}

@Composable
fun PlayerSettingsScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val settings = model.app.settings
    val prefs by settings.flow.collectAsState()
    GlassScreen("Экран плеера", padding, onBack) {
        item { GroupTitle("Обложка и линия") }
        group(
            {
                Choice("Форма обложки", ArtShape.entries, prefs.artShape, { it.label }) {
                    settings.update { copy(artShape = it) }
                }
            },
            {
                Choice("Линия песни", SeekStyle.entries, prefs.seekStyle, { it.label }) {
                    settings.update { copy(seekStyle = it) }
                }
            },
        )
        item { GroupTitle("Управление") }
        group(
            {
                Choice("Кнопки", Size.entries, prefs.buttonSize, { it.label }) { settings.update { copy(buttonSize = it) } }
            },
            { SwitchRow("Ползунок громкости", null, prefs.showVolume) { settings.update { copy(showVolume = it) } } },
            { SwitchRow("Формат файла и путь звука", null, prefs.showFormat) { settings.update { copy(showFormat = it) } } },
        )
    }
}

@Composable
fun TextSettingsScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val settings = model.app.settings
    val prefs by settings.flow.collectAsState()
    GlassScreen("Текст и субтитры", padding, onBack) {
        item { GroupTitle("Интерфейс") }
        group(
            { Choice("Размер шрифта", Size.entries, prefs.textSize, { it.label }) { settings.update { copy(textSize = it) } } },
            {
                Choice("Высота строк в списках", Size.entries, prefs.listDensity, { it.label }) {
                    settings.update { copy(listDensity = it) }
                }
            },
        )
        item { GroupTitle("Субтитры") }
        group(
            {
                Choice("Размер", Size.entries, prefs.lyricsSize, { it.label }) { settings.update { copy(lyricsSize = it) } }
            },
            { SwitchRow("По центру", null, prefs.lyricsCentered) { settings.update { copy(lyricsCentered = it) } } },
            {
                SwitchRow(
                    "Искать тексты в интернете",
                    "На lrclib.net уходят название, исполнитель, альбом и длина песни",
                    prefs.onlineLyrics,
                ) { settings.update { copy(onlineLyrics = it) } }
            },
        )
    }
}

@Composable
fun PlaybackScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val settings = model.app.settings
    val prefs by settings.flow.collectAsState()
    GlassScreen("Воспроизведение", padding, onBack) {
        item { GroupTitle("Наушники") }
        group(
            {
                SwitchRow("Пауза при отключении", null, prefs.pauseOnUnplug) {
                    settings.update { copy(pauseOnUnplug = it) }
                }
            },
            {
                SwitchRow(
                    "Играть при подключении",
                    "Пока плеер не выгружен из памяти; кроме USB ЦАПа при прямом выводе",
                    prefs.resumeOnConnect,
                ) { settings.update { copy(resumeOnConnect = it) } }
            },
        )
        item { GroupTitle("Треки") }
        group(
            {
                SwitchRow("Продолжать с места остановки", null, prefs.restorePosition) {
                    settings.update { copy(restorePosition = it) }
                }
            },
            {
                Choice("Переход между треками", Transition.entries, prefs.transition, { it.label }) {
                    settings.update { copy(transition = it) }
                }
            },
        )
    }
}

@Composable
fun LibrarySettingsScreen(
    model: PlayerViewModel,
    padding: PaddingValues,
    onFolders: () -> Unit,
    onBack: () -> Unit,
) {
    val settings = model.app.settings
    val prefs by settings.flow.collectAsState()
    GlassScreen("Библиотека", padding, onBack) {
        group(
            {
                BlockRow(
                    "Папки",
                    if (prefs.hiddenFolders.isEmpty()) "Показаны все" else "Скрыто: ${prefs.hiddenFolders.size}",
                    Modifier.clickable(onClick = onFolders),
                    leading = { LinkIcon(Icons.Rounded.Folder) },
                    trailing = { Chevron() },
                )
            },
            {
                Choice(
                    "Скрывать файлы короче",
                    listOf(0, 30, 60, 120),
                    prefs.minDurationSec,
                    { if (it == 0) "Не скрывать" else "$it с" },
                ) { settings.update { copy(minDurationSec = it) } }
            },
        )
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val change = rememberToggleTap()(onChange)
    BlockRow(title, subtitle, Modifier.clickable { change(!checked) }, trailing = { Switch(checked, change) })
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, unit: String, onSelect: (Int) -> Unit) {
    var preview by remember { mutableStateOf<Int?>(null) }
    val span = (range.last - range.first).toFloat()
    fun of(fraction: Float) = range.first + (fraction * span).roundToInt()
    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
        Text("$title: ${preview ?: value}$unit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        BigSlider(
            (value - range.first) / span,
            height = 12.dp,
            onChange = { preview = of(it) },
            onDone = {
                preview = null
                onSelect(of(it))
            },
        )
    }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            title,
            Modifier.padding(horizontal = 18.dp),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        val tap = rememberTap()
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(options) {
                FilterChip(selected = it == selected, onClick = tap { onSelect(it) }, label = { Text(label(it)) })
            }
        }
    }
}

@Composable
fun FoldersScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val prefs by model.app.settings.flow.collectAsState()
    val all by model.allTracks.collectAsState()
    val folders = remember(all) {
        all.groupingBy { it.folder }.eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.toList()
    }
    GlassScreen("Папки", padding, onBack) {
        items(folders.size) { index ->
            val (folder, count) = folders[index]
            Column(Modifier.segment(index, folders.size)) {
                SwitchRow(folder, "Файлов: $count", folder !in prefs.hiddenFolders) { show ->
                    model.app.settings.update {
                        copy(hiddenFolders = if (show) hiddenFolders - folder else hiddenFolders + folder)
                    }
                }
            }
        }
    }
}
