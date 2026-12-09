package dev.stz.player.ui

import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.PI
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Share
import dev.stz.player.library.Track
import dev.stz.player.library.formatName
import dev.stz.player.library.halfOfTotal
import dev.stz.player.library.qualityName
import dev.stz.player.library.shares
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val russian = Locale.forLanguageTag("ru")
private val dayName = DateTimeFormatter.ofPattern("d MMMM yyyy", russian)

@Composable
fun StatsScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val user by model.app.userData.flow.collectAsState()
    val all by model.allTracks.collectAsState()
    val overlay = LocalOverlay.current
    val byId = remember(all) { all.associateBy { it.id } }
    val played = remember(byId, user.stats) {
        user.stats.mapNotNull { (id, stat) -> byId[id]?.let { it to stat } }
    }
    val total = user.stats.values.sumOf { it.listenedMs }
    val plays = user.stats.values.sumOf { it.plays }

    val artists = remember(played) {
        played.groupBy { it.first.artist }
            .map { (name, songs) -> Triple(name, songs.first().first, songs.sumOf { it.second.listenedMs }) }
            .sortedByDescending { it.third }
    }
    val albums = remember(played) {
        played.groupBy { it.first.albumId }
            .map { (_, songs) -> songs.first().first to songs.sumOf { it.second.listenedMs } }
            .sortedByDescending { it.second }
            .take(3)
    }
    val topTracks = remember(played) {
        played.sortedWith(compareByDescending<Pair<Track, dev.stz.player.PlayStat>> { it.second.plays }
            .thenByDescending { it.second.listenedMs }).take(10)
    }
    val genres = remember(played) { shares(played, 6, { it.first.genre }, { it.second.listenedMs }) }
    val quality = remember(played) {
        shares(played, 5, { qualityName(it.first.isLossless, it.first.bitrate) }, { it.second.listenedMs })
    }
    val formats = remember(played) { shares(played, 5, { formatName(it.first.mimeType) }, { it.second.listenedMs }) }
    val decades = remember(played) {
        shares(played, 5, { it.first.year.takeIf { y -> y > 1900 }?.let { y -> "${y / 10 * 10}-е" } }, { it.second.listenedMs })
    }
    // Bit depth is written only inside the files, so it is read here, off the main thread.
    val resolution by produceState(emptyList<Share>(), played) {
        val lossless = played.filter { it.first.isLossless }.map { (track, stat) ->
            val tags = model.tags(track)
            val name = tags.bitsPerSample?.let { bits ->
                "$bits бит" + (tags.sampleRateHz?.let { " / ${khz(it)}" } ?: "")
            }
            name to stat.listenedMs
        }
        value = shares(lossless, 5, { it.first }, { it.second })
    }
    val library = remember(all) {
        listOf(
            "Песен" to "${all.size}",
            "Исполнителей" to "${all.distinctBy { it.artist }.size}",
            "Альбомов" to "${all.distinctBy { it.albumId }.size}",
            "Общая длина" to duration(all.sumOf { it.durationMs }),
            "Без потерь" to "${all.count { it.isLossless }}",
        )
    }
    val libraryGenres = remember(all) { shares(all, 6, { it.genre }, { 1 }) }

    GlassScreen("Статистика", padding, onBack) {
        val days = user.days
        item { Total(total, plays, days.size) }
        if (days.isNotEmpty()) {
            item { GroupTitle("Последние 7 дней") }
            item { Week(days) }
            val biggest = days.maxBy { it.value }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Tile(duration(days.values.sum() / days.size), "в среднем за день", Modifier.weight(1f))
                    Tile(
                        duration(biggest.value),
                        "рекорд · ${LocalDate.ofEpochDay(biggest.key).format(dayName)}",
                        Modifier.weight(1f),
                    )
                }
            }
        }
        if (quality.isNotEmpty()) {
            item { GroupTitle("Качество прослушанного") }
            item { Ring(quality) }
        }

        if (artists.isNotEmpty()) {
            item { GroupTitle("Топ исполнителей") }
            item { Podium(artists.take(3).map { (name, track, ms) -> Top(track, name, duration(ms)) }) }
            val half = halfOfTotal(artists.map { it.third })
            item {
                Text(
                    "Половина прослушанного приходится на исполнителей: $half",
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item { GroupTitle("Топ альбомов") }
            item { TopRow(albums.map { (track, _) -> Top(track, track.album, track.artist) }) }

            item { GroupTitle("Топ треков") }
            items(topTracks.size) { index ->
                val (track, stat) = topTracks[index]
                BlockRow(
                    track.title,
                    "${track.artist} · раз: ${stat.plays}",
                    Modifier.segment(index, topTracks.size),
                    leading = { SongArtwork(track, Modifier.size(48.dp), 12.dp) },
                    trailing = { Text(duration(stat.listenedMs), style = MaterialTheme.typography.labelLarge) },
                )
            }
        }

        bars("Жанры", genres)
        bars("Форматы", formats)
        bars("Разрядность и частота lossless", resolution)
        bars("По годам выхода", decades)

        item { GroupTitle("Вся библиотека") }
        facts(library)
        bars("Жанры в библиотеке", libraryGenres, count = true)

        if (total > 0) {
            item { Column(Modifier.padding(top = 16.dp)) {
                MenuRow(null, "Сбросить статистику") {
                    overlay.show {
                        SectionTitle("Стереть всю статистику?")
                        MenuGroup {
                            MenuRow(null, "Стереть") {
                                model.app.userData.clearStats()
                                overlay.close()
                            }
                            MenuRow(null, "Отмена") { overlay.close() }
                        }
                    }
                }
            } }
        }
    }
}

private fun LazyListScope.facts(rows: List<Pair<String, String>>) {
    items(rows.size) { index ->
        Row(Modifier.segment(index, rows.size).padding(horizontal = 18.dp, vertical = 15.dp)) {
            Text(rows[index].first, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(rows[index].second, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A group of named bars; [count] shows numbers of songs instead of listening time. */
private fun LazyListScope.bars(title: String, parts: List<Share>, count: Boolean = false) {
    if (parts.isEmpty()) return
    item { GroupTitle(title) }
    items(parts.size) { index ->
        val part = parts[index]
        Column(Modifier.segment(index, parts.size).padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row {
                Text(part.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                val amount = if (count) "${part.value}" else duration(part.value)
                Text(
                    "$amount · ${(part.fraction * 100).toInt()}%",
                    Modifier.padding(start = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(part.fraction.coerceIn(0.02f, 1f))
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun Week(days: Map<Long, Long>) {
    val today = LocalDate.now().toEpochDay()
    val week = (today - 6..today).map { it to (days[it] ?: 0) }
    val most = week.maxOf { it.second }.coerceAtLeast(1)
    Row(
        Modifier.segment(0, 1).padding(16.dp).height(140.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        week.forEach { (day, ms) ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((ms.toFloat() / most).coerceIn(0.04f, 1f))
                            .clip(CircleShape)
                            .background(
                                when {
                                    ms == 0L -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
                                    ms == most -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                }
                            ),
                    )
                }
                Text(
                    LocalDate.ofEpochDay(day).dayOfWeek.getDisplayName(TextStyle.SHORT, russian),
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

private data class Top(val track: Track, val title: String, val subtitle: String)

/** Up to three covers side by side. */
@Composable
private fun TopRow(items: List<Top>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { index ->
            val item = items.getOrNull(index)
            Column(Modifier.weight(1f)) {
                if (item != null) {
                    Artwork(item.track, Modifier.fillMaxWidth().aspectRatio(1f), 18.dp, ART_MEDIUM)
                    Text(
                        item.title,
                        Modifier.padding(top = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        item.subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** All the listening time, large, at the top of the page. */
@Composable
private fun Total(total: Long, plays: Int, days: Int) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            duration(total),
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
        )
        Text(
            if (total > 0) "прослушиваний: $plays · дней с музыкой: $days" else "здесь появятся цифры, когда вы что-нибудь послушаете",
            Modifier.padding(top = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(blockShape(top = true, bottom = true))
            .background(blockColor())
            .padding(16.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
    }
}

/** A ring cut into shares, with the part that is lossless written inside. */
@Composable
private fun Ring(parts: List<Share>) {
    // One colour in several strengths: the largest share is the brightest.
    val primary = MaterialTheme.colorScheme.primary
    val colors = parts.indices.map { primary.copy(alpha = listOf(1f, 0.66f, 0.44f, 0.28f, 0.16f)[it % 5]) }
    val lossless = parts.firstOrNull { it.name == qualityName(true, 0) }?.fraction ?: 0f
    val simple = LocalPrefs.current.simple
    Row(Modifier.segment(0, 1).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
            // The wave runs slowly round the ring; only drawing reads it, so nothing recomposes.
            val phase = rememberInfiniteTransition(label = "ring").animateFloat(
                0f,
                (2 * PI).toFloat(),
                infiniteRepeatable(tween(14_000, easing = LinearEasing)),
                label = "wave",
            )
            Canvas(Modifier.matchParentSize()) {
                val width = 12.dp.toPx()
                val amplitude = 3.dp.toPx()
                val radius = size.minDimension / 2 - width / 2 - amplitude
                val lobes = 14
                // Round ends reach past the share, so the gap leaves room for them.
                val gap = if (parts.size > 1) Math.toDegrees((width / radius).toDouble()).toFloat() + 5f else 0f
                val turn = if (simple) 0f else phase.value
                var start = -90f
                parts.forEachIndexed { index, part ->
                    val sweep = part.fraction * 360f
                    val from = start + gap / 2
                    val to = start + sweep - gap / 2
                    start += sweep
                    if (to <= from && parts.size > 1) return@forEachIndexed
                    val end = if (parts.size > 1) to else from + 359.9f
                    val steps = ((end - from) * 2).toInt().coerceAtLeast(4)
                    val path = Path()
                    for (k in 0..steps) {
                        val angle = Math.toRadians((from + (end - from) * k / steps).toDouble())
                        val r = radius + amplitude * sin(lobes * angle + turn).toFloat()
                        val x = center.x + r * cos(angle).toFloat()
                        val y = center.y + r * sin(angle).toFloat()
                        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    if (parts.size == 1) path.close()
                    drawPath(path, colors[index], style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${(lossless * 100).roundToInt()}%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("без потерь", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f).padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            parts.forEachIndexed { index, part ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(colors[index], CircleShape))
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(part.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${duration(part.value)} · ${(part.fraction * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** The three most played artists on steps: the first in the middle and highest. */
@Composable
private fun Podium(top: List<Top>) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (place in listOf(1, 0, 2)) {
            val item = top.getOrNull(place)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (item != null) {
                    Artwork(item.track, Modifier.size(if (place == 0) 92.dp else 72.dp), 100.dp, ART_MEDIUM, lift = 8.dp)
                    Text(
                        item.title,
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .fillMaxWidth()
                            .height(listOf(72.dp, 52.dp, 38.dp)[place])
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 6.dp))
                            .background(if (place == 0) MaterialTheme.colorScheme.primary else blockColor()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${place + 1}",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (place == 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        )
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
