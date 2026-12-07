package dev.stz.player.ui

import dev.stz.player.ArtShape
import dev.stz.player.SeekStyle
import dev.stz.player.Size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.stz.player.Accent
import dev.stz.player.ThemeMode
import dev.stz.player.Transition
import kotlin.math.roundToInt

enum class SubPage { OUTPUT, STATS, FOLDERS }

@Composable
fun SettingsScreen(model: PlayerViewModel, padding: PaddingValues, onOpen: (SubPage) -> Unit) {
    val prefs by model.app.settings.flow.collectAsState()
    val settings = model.app.settings

    GlassScreen("Настройки", padding) {
        item {
            Group {
                LinkRow(Icons.Rounded.GraphicEq, "Звук и ЦАП", title(prefs.outputMode)) { onOpen(SubPage.OUTPUT) }
                LinkRow(Icons.Rounded.BarChart, "Статистика", "Что и сколько слушал") { onOpen(SubPage.STATS) }
            }
        }

        item { SectionTitle("Цвета и фон") }
        item {
            Group {
                Choice("Тема", ThemeMode.entries, prefs.theme, { it.label }) { settings.update { copy(theme = it) } }
                SwitchRow("Чисто чёрный фон", "Для AMOLED, в тёмной теме", prefs.amoled) {
                    settings.update { copy(amoled = it) }
                }
                Choice("Акцентный цвет", Accent.entries, prefs.accent, { it.label }) { settings.update { copy(accent = it) } }
                if (prefs.accent == Accent.CUSTOM) {
                    SliderRow("Оттенок", prefs.customHue, 0..359, "°") { settings.update { copy(customHue = it) } }
                }
                SliderRow("Обложка на фоне", prefs.backdrop, 0..100, "%") { settings.update { copy(backdrop = it) } }
                SliderRow("Размытие стекла", prefs.blur, 0..60, "") { settings.update { copy(blur = it) } }
            }
        }

        item { SectionTitle("Формы и обложка") }
        item {
            Group {
                Choice("Обложка в плеере", ArtShape.entries, prefs.artShape, { it.label }) {
                    settings.update { copy(artShape = it) }
                }
                SliderRow("Скругление карточек", prefs.corners, 0..150, "%") { settings.update { copy(corners = it) } }
            }
        }

        item { SectionTitle("Экран плеера") }
        item {
            Group {
                Choice("Линия песни", SeekStyle.entries, prefs.seekStyle, { it.label }) {
                    settings.update { copy(seekStyle = it) }
                }
                Choice("Кнопки управления", Size.entries, prefs.buttonSize, { it.label }) {
                    settings.update { copy(buttonSize = it) }
                }
                SwitchRow("Ползунок громкости", null, prefs.showVolume) { settings.update { copy(showVolume = it) } }
                SwitchRow("Формат файла и путь звука", null, prefs.showFormat) { settings.update { copy(showFormat = it) } }
            }
        }

        item { SectionTitle("Текст и списки") }
        item {
            Group {
                Choice("Размер шрифта", Size.entries, prefs.textSize, { it.label }) { settings.update { copy(textSize = it) } }
                Choice("Высота строк в списках", Size.entries, prefs.listDensity, { it.label }) {
                    settings.update { copy(listDensity = it) }
                }
                Choice("Размер субтитров", Size.entries, prefs.lyricsSize, { it.label }) {
                    settings.update { copy(lyricsSize = it) }
                }
                SwitchRow("Субтитры по центру", null, prefs.lyricsCentered) { settings.update { copy(lyricsCentered = it) } }
                SwitchRow(
                    "Искать тексты в интернете",
                    "На lrclib.net уходят название, исполнитель, альбом и длина песни",
                    prefs.onlineLyrics,
                ) { settings.update { copy(onlineLyrics = it) } }
            }
        }

        item { SectionTitle("Библиотека") }
        item {
            Group {
                LinkRow(
                    Icons.Rounded.Folder,
                    "Папки",
                    if (prefs.hiddenFolders.isEmpty()) "Показаны все" else "Скрыто: ${prefs.hiddenFolders.size}",
                ) { onOpen(SubPage.FOLDERS) }
                Choice(
                    "Скрывать файлы короче",
                    listOf(0, 30, 60, 120),
                    prefs.minDurationSec,
                    { if (it == 0) "Не скрывать" else "$it с" },
                ) { settings.update { copy(minDurationSec = it) } }
            }
        }

        item { SectionTitle("Воспроизведение") }
        item {
            Group {
                SwitchRow("Пауза при отключении наушников", null, prefs.pauseOnUnplug) {
                    settings.update { copy(pauseOnUnplug = it) }
                }
                SwitchRow(
                    "Играть при подключении наушников",
                    "Пока плеер не выгружен из памяти; не в режиме USB-драйвера",
                    prefs.resumeOnConnect,
                ) { settings.update { copy(resumeOnConnect = it) } }
                SwitchRow("Продолжать с места остановки", null, prefs.restorePosition) {
                    settings.update { copy(restorePosition = it) }
                }
                Choice("Переход между треками", Transition.entries, prefs.transition, { it.label }) {
                    settings.update { copy(transition = it) }
                }
                if (prefs.transition == Transition.FADE) {
                    Text("Затухание работает только в обычном режиме вывода", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane().padding(vertical = 8.dp)) { content() }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.clickable { onChange(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked, onChange) },
    )
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, unit: String, onSelect: (Int) -> Unit) {
    var preview by remember { mutableStateOf<Int?>(null) }
    val span = (range.last - range.first).toFloat()
    fun of(fraction: Float) = range.first + (fraction * span).roundToInt()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text("$title: ${preview ?: value}$unit")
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
        Text(title, Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(options) {
                FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it)) })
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
            SwitchRow(folder, "Файлов: $count", folder !in prefs.hiddenFolders) { show ->
                model.app.settings.update {
                    copy(hiddenFolders = if (show) hiddenFolders - folder else hiddenFolders + folder)
                }
            }
        }
    }
}

@Composable
fun StatsScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val user by model.app.userData.flow.collectAsState()
    val all by model.allTracks.collectAsState()
    val overlay = LocalOverlay.current
    val byId = remember(all) { all.associateBy { it.id } }
    val played = remember(byId, user.stats) {
        user.stats.mapNotNull { (id, stat) -> byId[id]?.let { it to stat } }
    }
    val topTracks = remember(played) {
        played.filter { it.second.plays > 0 }.sortedByDescending { it.second.plays }.take(10)
    }
    val topArtists = remember(played) {
        played
            .groupBy { it.first.artist }
            .mapValues { (_, songs) -> songs.sumOf { it.second.listenedMs } }
            .entries.sortedByDescending { it.value }.take(10)
    }
    val total = user.stats.values.sumOf { it.listenedMs }
    val plays = user.stats.values.sumOf { it.plays }

    GlassScreen("Статистика", padding, onBack) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane().padding(20.dp)) {
                Text("Всего прослушано: ${duration(total)}")
                Text("Прослушиваний: $plays")
            }
        }
        if (topTracks.isNotEmpty()) {
            item { SectionTitle("Любимые треки") }
            items(topTracks.size) { index ->
                val (track, stat) = topTracks[index]
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Text("${index + 1}") },
                    headlineContent = { Text(track.title) },
                    supportingContent = { Text("${track.artist} · раз: ${stat.plays}") },
                )
            }
            item { SectionTitle("Исполнители") }
            items(topArtists.size) { index ->
                val (artist, ms) = topArtists[index]
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Text("${index + 1}") },
                    headlineContent = { Text(artist) },
                    supportingContent = { Text(duration(ms)) },
                )
            }
        }
        if (total > 0) {
            item {
                MenuRow(null, "Сбросить статистику") {
                    overlay.show {
                        SectionTitle("Стереть всю статистику?")
                        MenuRow(null, "Стереть") {
                            model.app.userData.clearStats()
                            overlay.close()
                        }
                        MenuRow(null, "Отмена") { overlay.close() }
                    }
                }
            }
        }
    }
}

private fun duration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "$minutes мин" else "${minutes / 60} ч ${minutes % 60} мин"
}
