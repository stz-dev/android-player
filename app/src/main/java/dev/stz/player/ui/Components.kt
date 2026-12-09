package dev.stz.player.ui

import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import android.os.Build
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.State
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import dev.stz.player.ArtShape
import androidx.compose.ui.graphics.Shape
import dev.stz.player.SeekStyle
import dev.stz.player.Size as Step
import androidx.compose.ui.graphics.luminance
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Share
import androidx.compose.foundation.border
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TWO_PI = (2 * PI).toFloat()

/** Decoded sizes: list rows, grid cards, the player. */
const val ART_SMALL = 192
const val ART_MEDIUM = 400
const val ART_LARGE = 800

// By song, not album: songs that share an album name may carry different covers.
private data class ArtKey(val trackId: Long, val pixels: Int)

private val artCache = object : LruCache<ArtKey, Bitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: ArtKey, value: Bitmap) = value.byteCount
}

// Songs known to have no cover, so that scrolling does not retry them.
private val withoutArt: MutableSet<Long> = ConcurrentHashMap.newKeySet()

fun forgetMissingArtwork() = withoutArt.clear()

suspend fun loadArtwork(context: Context, track: Track, pixels: Int = ART_SMALL): Bitmap? {
    val key = ArtKey(track.id, pixels)
    artCache.get(key)?.let { return it }
    if (track.id in withoutArt) return null
    return withContext(Dispatchers.IO) {
        // Files without a cover throw; they get the placeholder.
        runCatching { context.contentResolver.loadThumbnail(track.uri, Size(pixels, pixels), null) }
            .onFailure { if (it is FileNotFoundException) withoutArt.add(track.id) }
            .getOrNull()
            ?.also { artCache.put(key, it) }
    }
}

@Composable
fun Artwork(
    track: Track?,
    modifier: Modifier = Modifier,
    corner: Dp = 16.dp,
    pixels: Int = ART_SMALL,
    /** Size of the shadow under the cover; 0 keeps it flat, as in long lists. */
    lift: Dp = 0.dp,
    /** An outline other than a rounded square, such as a wavy circle. */
    outlineShape: Shape? = null,
    /** Turn of that outline in degrees, read while drawing. */
    spin: () -> Float = { 0f },
) {
    val context = LocalContext.current
    val bitmap by produceState(track?.let { artCache.get(ArtKey(it.id, pixels)) }, track?.id, pixels) {
        value = track?.let { loadArtwork(context, it, pixels) }
    }
    val shape = outlineShape ?: RoundedCornerShape(corner)
    // A faint outline keeps a dark cover from melting into a dark screen.
    val outline = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color.White else Color.Black
    val shadow = when {
        lift <= 0.dp -> Modifier
        outlineShape != null -> Modifier.shapeShadow(outlineShape, blur = lift, offsetY = lift / 3, alpha = 0.4f, angle = spin)
        else -> Modifier.softShadow(corner, blur = lift, offsetY = lift / 3, alpha = 0.34f)
    }
    Box(
        modifier
            .then(shadow)
            .then(
                if (outlineShape != null) {
                    Modifier.shapeCut(outlineShape, outline.copy(alpha = 0.1f), spin)
                } else {
                    Modifier.clip(shape).border(1.dp, outline.copy(alpha = 0.1f), shape)
                }
            )
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The cover of a song in a list, in the outline chosen for lists. */
@Composable
fun SongArtwork(
    track: Track?,
    modifier: Modifier,
    corner: Dp,
    pixels: Int = ART_SMALL,
    lift: Dp = 0.dp,
) {
    val chosen = LocalPrefs.current.listShape
    Artwork(
        track,
        modifier,
        if (chosen == ArtShape.SQUARE) 4.dp else corner,
        pixels,
        lift,
        outlineShape = if (chosen.isCurved) coverShape(chosen, corner) else null,
    )
}

/** "16-bit" for lossless files, "320k" for lossy ones. */
@Composable
fun qualityBadge(model: PlayerViewModel, track: Track): String {
    val badge by produceState("", track.id) {
        value = if (track.isLossless) {
            model.tags(track).bitsPerSample?.let { "$it-bit" } ?: track.mimeType.substringAfter('/').uppercase()
        } else if (track.bitrate > 0) {
            "${track.bitrate / 1000}k"
        } else {
            ""
        }
    }
    return badge
}

@Composable
fun TrackRow(
    model: PlayerViewModel,
    track: Track,
    active: Boolean,
    playlistId: Long? = null,
    /** Place in the group of blocks that the list forms. */
    index: Int = 0,
    count: Int = 1,
    onClick: () -> Unit,
) {
    val overlay = LocalOverlay.current
    val selection = LocalSelection.current
    val picked = track.id in selection.ids
    val menu = { overlay.show { TrackMenu(model, track, playlistId) } }
    val (art, space) = when (LocalPrefs.current.listDensity) {
        Step.SMALL -> 42.dp to 4.dp
        Step.NORMAL -> 52.dp to 10.dp
        Step.LARGE -> 64.dp to 14.dp
    }
    val press = remember { MutableInteractionSource() }
    val scale = pickScale(picked, press, small = 0.95f)
    val ring = if (picked) {
        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, blockShape(index == 0, index == count - 1))
    } else {
        Modifier
    }
    Row(
        Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .segment(index, count)
            .then(ring)
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                onClick = { if (selection.active) selection.toggle(track.id) else onClick() },
                onLongClick = { selection.toggle(track.id, playlistId) },
            )
            .padding(start = 14.dp, end = 6.dp, top = space, bottom = space),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongArtwork(track, Modifier.size(art), 12.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val badge = qualityBadge(model, track)
            Text(
                listOf(track.artist, formatTime(track.durationMs), badge).filter { it.isNotEmpty() }.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selection.active) {
            PickMark(picked, Modifier.padding(12.dp))
        } else {
            IconButton(menu) { Icon(Icons.Rounded.MoreVert, "Действия") }
        }
    }
}

@Composable
fun TrackCard(model: PlayerViewModel, track: Track, active: Boolean, playlistId: Long? = null, onClick: () -> Unit) {
    val overlay = LocalOverlay.current
    val selection = LocalSelection.current
    val picked = track.id in selection.ids
    val press = remember { MutableInteractionSource() }
    val scale = pickScale(picked, press, small = 0.9f)
    val corner = 22.dp * (LocalPrefs.current.corners / 100f)
    Column(
        Modifier
            .padding(6.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .combinedClickable(
                interactionSource = press,
                indication = null,
                onClick = { if (selection.active) selection.toggle(track.id) else onClick() },
                onLongClick = { selection.toggle(track.id, playlistId) },
            ),
    ) {
        Box {
            SongArtwork(track, Modifier.fillMaxWidth().aspectRatio(1f), corner, ART_MEDIUM, lift = 10.dp)
            if (picked) {
                // The ring follows whatever outline the covers have.
                Box(
                    Modifier
                        .matchParentSize()
                        .border(3.dp, MaterialTheme.colorScheme.primary, coverShape(LocalPrefs.current.listShape, corner))
                )
                PickMark(
                    true,
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .background(MaterialTheme.colorScheme.onPrimary, CircleShape),
                )
            }
            val badge = qualityBadge(model, track)
            if (badge.isNotEmpty()) {
                Text(
                    badge,
                    // White on a dark plate: readable on any cover in both themes.
                    Modifier
                        // A curved cover has no corner to hold the label.
                        .align(if (LocalPrefs.current.listShape.isCurved) Alignment.BottomCenter else Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    track.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selection.active) {
                // Keeps the title from shifting while the mark is on the cover.
                Spacer(Modifier.size(28.dp))
            } else {
                Icon(
                    Icons.Rounded.MoreVert,
                    "Действия",
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { overlay.show { TrackMenu(model, track, playlistId) } }
                        .padding(4.dp),
                )
            }
        }
    }
}

/** How big a song is drawn: a little smaller under the finger, smaller still when picked. */
@Composable
private fun pickScale(picked: Boolean, press: MutableInteractionSource, small: Float): State<Float> {
    val pressed by press.collectIsPressedAsState()
    return animateFloatAsState(
        when {
            picked -> small
            pressed -> (1 + small) / 2
            else -> 1f
        },
        spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "pick",
    )
}

@Composable
private fun PickMark(picked: Boolean, modifier: Modifier) {
    Icon(
        if (picked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
        if (picked) "Выбрано" else "Не выбрано",
        modifier,
        tint = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val LocalMenuGroup = staticCompositionLocalOf { false }

/** Menu rows inside become one block with thin gaps between them, like the settings groups. */
@Composable
fun MenuGroup(content: @Composable ColumnScope.() -> Unit) {
    val corner = (24 * LocalPrefs.current.corners / 100f).dp
    Column(
        Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(corner)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        CompositionLocalProvider(LocalMenuGroup provides true) { content() }
    }
}

@Composable
fun MenuRow(icon: ImageVector?, text: String, onClick: () -> Unit) {
    val grouped = LocalMenuGroup.current
    val press = remember { MutableInteractionSource() }
    val inner = (5 * LocalPrefs.current.corners / 100f).dp
    Row(
        Modifier
            .then(if (grouped) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 1.5.dp))
            .fillMaxWidth()
            .pressScale(press, 0.97f)
            .clip(RoundedCornerShape(if (grouped) inner else 14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
            .clickable(press, LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun TrackMenu(model: PlayerViewModel, track: Track, playlistId: Long? = null) {
    val overlay = LocalOverlay.current
    val user by model.app.userData.flow.collectAsState()
    val favorite = track.id in user.favorites
    val context = LocalContext.current
    val delete = LocalDelete.current
    SectionTitle(track.title)
    MenuGroup {
    MenuRow(Icons.Rounded.SkipNext, "Играть следующим") {
        model.playNext(listOf(track))
        overlay.close()
    }
    MenuRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "Добавить в очередь") {
        model.addToQueue(listOf(track))
        overlay.close()
    }
    MenuRow(
        if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (favorite) "Убрать из избранного" else "В избранное",
    ) {
        model.app.userData.toggleFavorite(track.id)
        overlay.close()
    }
    MenuRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Добавить в плейлист") {
        overlay.show { PlaylistPicker(model, listOf(track)) }
    }
    MenuRow(Icons.Rounded.Info, "О файле") {
        overlay.show { FileInfo(model, track) }
    }
    MenuRow(Icons.Rounded.Lyrics, "Свой текст песни") {
        overlay.show { CustomLyricsForm(model, track) }
    }
    MenuRow(Icons.Rounded.Share, "Поделиться") {
        overlay.close()
        shareTrack(context, track)
    }
    MenuRow(Icons.Rounded.Delete, "Удалить с телефона") {
        overlay.close()
        delete(listOf(track))
    }
    if (playlistId != null) {
        MenuRow(null, "Убрать из этого плейлиста") {
            model.app.userData.removeFromPlaylist(playlistId, listOf(track.id))
            overlay.close()
        }
    }
    }
}

@Composable
fun PlaylistPicker(model: PlayerViewModel, tracks: List<Track>, onAdded: () -> Unit = {}) {
    val overlay = LocalOverlay.current
    val user by model.app.userData.flow.collectAsState()
    SectionTitle("В какой плейлист?")
    if (user.playlists.isNotEmpty()) MenuGroup {
    user.playlists.forEach { playlist ->
        MenuRow(Icons.AutoMirrored.Rounded.PlaylistPlay, playlist.name) {
            model.app.userData.addToPlaylist(playlist.id, tracks.map { it.id })
            overlay.close()
            onAdded()
        }
    }
    }
    NameForm("Новый плейлист", "", "Создать и добавить") {
        model.app.userData.createPlaylist(it, tracks.map { track -> track.id })
        overlay.close()
        onAdded()
    }
}

@Composable
fun NameForm(label: String, initial: String, button: String, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
        Button(
            onClick = { onDone(name.trim()) },
            enabled = name.isNotBlank(),
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(button) }
    }
}

/** Tap or drag along the width. [onDrag] gets null when the finger lifts. */
@Composable
private fun Modifier.slideGestures(onDrag: (Float?) -> Unit, onDone: (Float) -> Unit): Modifier {
    val drag by rememberUpdatedState(onDrag)
    val done by rememberUpdatedState(onDone)
    return pointerInput(Unit) {
        detectTapGestures { done((it.x / size.width).coerceIn(0f, 1f)) }
    }.pointerInput(Unit) {
        var last = 0f
        detectHorizontalDragGestures(
            onDragEnd = {
                done(last)
                drag(null)
            },
            onDragCancel = { drag(null) },
        ) { event, _ ->
            last = (event.position.x / size.width).coerceIn(0f, 1f)
            drag(last)
        }
    }
}

/** The song line: a travelling wave while playing, straight when paused or being dragged. */
@Composable
fun WavySeekBar(value: () -> Float, playing: Boolean, onChange: (Float) -> Unit, onDone: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val waves = LocalPrefs.current.seekStyle == SeekStyle.WAVE && !LocalPrefs.current.simple
    val amplitude by animateDpAsState(if (waves && playing && drag == null) 4.dp else 0.dp, tween(400), label = "wave")
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, waves) {
        if (!playing || !waves) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                phase = (phase + (now - last) / 1e9f * TWO_PI) % TWO_PI
                last = now
            }
        }
    }
    val active = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    // One path for all frames, so that the animation allocates nothing big.
    val path = remember { Path() }
    // The phase is read only while drawing, so the animation never recomposes anything.
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .slideGestures(
                onDrag = {
                    drag = it
                    if (it != null) onChange(it)
                },
                onDone = onDone,
            ),
    ) {
        val stroke = 7.dp.toPx()
        val edge = stroke / 2
        val gap = 10.dp.toPx()
        val wave = 36.dp.toPx()
        val y = center.y
        val x = edge + (size.width - stroke) * (drag ?: value()).coerceIn(0f, 1f)
        fun waveY(at: Float) = y + amplitude.toPx() * sin(at / wave * TWO_PI - phase)

        if (x - gap > edge) {
            path.rewind()
            path.moveTo(edge, waveY(edge))
            val step = 2.dp.toPx()
            var at = edge
            while (at < x - gap) {
                at = minOf(at + step, x - gap)
                path.lineTo(at, waveY(at))
            }
            val line = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, active, style = line)
        }
        if (x + gap < size.width - edge) {
            drawLine(rest, Offset(x + gap, y), Offset(size.width - edge, y), stroke, StrokeCap.Round)
        }
        val thumb = androidx.compose.ui.geometry.Size(6.dp.toPx(), 32.dp.toPx())
        drawRoundRect(
            active,
            topLeft = Offset(x - thumb.width / 2, y - thumb.height / 2),
            size = thumb,
            cornerRadius = CornerRadius(thumb.width / 2),
        )
    }
}

/** Thick rounded slider. [onDone] receives the value once the finger lifts. */
@Composable
fun BigSlider(
    value: Float,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    onChange: (Float) -> Unit = {},
    onDone: (Float) -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val shown = (drag ?: value).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .slideGestures(
                onDrag = {
                    drag = it
                    if (it != null) onChange(it)
                },
                onDone = onDone,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (drag != null) height + 6.dp else height)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(shown)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/** Wraps a button action with a light tap felt in the hand. */
@Composable
fun rememberTap(): (() -> Unit) -> () -> Unit {
    val view = LocalView.current
    return remember(view) {
        val wrap: (() -> Unit) -> () -> Unit = { action ->
            {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                action()
            }
        }
        wrap
    }
}

/** Like [rememberTap] for switches: a firmer tick when turning on, a softer one when turning off. */
@Composable
fun rememberToggleTap(): ((Boolean) -> Unit) -> (Boolean) -> Unit {
    val view = LocalView.current
    return remember(view) {
        val wrap: ((Boolean) -> Unit) -> (Boolean) -> Unit = { action ->
            { on ->
                val kind = if (Build.VERSION.SDK_INT >= 34) {
                    if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
                } else {
                    HapticFeedbackConstants.CONTEXT_CLICK
                }
                view.performHapticFeedback(kind)
                action(on)
            }
        }
        wrap
    }
}
