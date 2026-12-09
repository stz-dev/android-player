package dev.stz.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.stz.player.Updater
import kotlinx.coroutines.launch

/**
 * Shown when GitHub has a newer Lucen. A required update covers the app until it is installed;
 * any other can be closed until the next start.
 */
@Composable
fun UpdateDialog(updater: Updater) {
    val auto = LocalPrefs.current.autoUpdate
    LaunchedEffect(Unit) { if (auto) updater.check() }
    val release by updater.available.collectAsState()
    val download by updater.download.collectAsState()
    val scope = rememberCoroutineScope()
    // Asked again on coming back from Android's settings, where installing is allowed.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val allowed = remember(lifecycle) { updater.canInstall() }
    AnimatedVisibility(release != null, enter = fadeIn(), exit = fadeOut()) {
        val shown = release ?: return@AnimatedVisibility
        // A required update cannot be stepped around with the back gesture.
        BackHandler { if (!shown.required) updater.dismiss() }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(remember { MutableInteractionSource() }, null) { if (!shown.required) updater.dismiss() }
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .softShadow(32.dp, blur = 28.dp, offsetY = 10.dp, alpha = 0.4f)
                    .clip(RoundedCornerShape(32.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(vertical = 20.dp),
            ) {
                Text(
                    if (shown.required) "Нужно обновить Lucen" else "Есть новая версия",
                    Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    shown.title,
                    Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (shown.notes.isNotEmpty()) {
                    Text(
                        shown.notes,
                        Modifier
                            .padding(horizontal = 24.dp, vertical = 8.dp)
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (val state = download) {
                    is Updater.Download.Running -> {
                        LinearProgressIndicator(
                            progress = { state.fraction },
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp).fillMaxWidth(),
                        )
                    }
                    else -> {
                        if (state is Updater.Download.Failed) {
                            Text(
                                "Не получилось скачать. Проверь интернет и попробуй ещё раз",
                                Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        MenuGroup {
                            if (allowed) {
                                MenuRow(Icons.Rounded.Download, "Скачать и установить") {
                                    scope.launch { updater.downloadAndInstall(shown) }
                                }
                            } else {
                                MenuRow(Icons.Rounded.Security, "Разрешить установку обновлений") {
                                    updater.openInstallPermission()
                                }
                            }
                            if (!shown.required) {
                                MenuRow(Icons.Rounded.Close, "Позже") { updater.dismiss() }
                            }
                        }
                    }
                }
            }
        }
    }
}
