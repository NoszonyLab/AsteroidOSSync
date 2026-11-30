/*
 * AsteroidOSSync
 * Copyright (c) 2026 AsteroidOS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.asteroidos.sync.watchmanager.ui

import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.Fade
import org.asteroidos.sync.ui.Page
import org.asteroidos.sync.ui.cookieShape
import org.asteroidos.sync.ui.entryMotion
import org.asteroidos.sync.ui.hero
import org.asteroidos.sync.ui.onHero
import org.asteroidos.sync.ui.rememberPlace
import org.asteroidos.sync.ui.screenInsets
import org.asteroidos.sync.watchmanager.model.Failure
import org.asteroidos.sync.watchmanager.model.PackageName
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.protocol.Job
import org.asteroidos.sync.watchmanager.protocol.WatchPackage

class AppsActions(
    val choose: () -> Unit = {},
    val install: () -> Unit = {},
    val cancel: () -> Unit = {},
    val dismiss: () -> Unit = {},
    val remove: (String) -> Unit = {},
)

@Composable
fun AppsScreen(packages: List<WatchPackage>?, state: PackageState, actions: AppsActions, bottomSpace: Dp) {
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    Page {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .screenInsets(),
            rememberPlace(packages != null),
            contentPadding = PaddingValues(16.dp, 24.dp, 16.dp, bottomSpace),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item {
                Column(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(20.dp)) {
                    Title(hostTexts.apps)
                    ChooseCard(actions.choose)
                    Text(
                        stringResource(Res.string.wm_on_the_watch),
                        Modifier
                            .padding(horizontal = 8.dp)
                            .semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            if (packages == null || packages.isEmpty()) item("note") {
                Box(entryMotion()) { Note(stringResource(if (packages == null) Res.string.wm_loading else Res.string.wm_no_packages)) }
            }
            itemsIndexed(packages.orEmpty(), { _, entry -> entry.name }) { index, entry ->
                PackageRow(entryMotion(), entry, index, packages.orEmpty().size) { asked = entry.name }
            }
        }
    }
    // Something else is shown now; it does not come back after that
    LaunchedEffect(state != PackageState.Idle) { if (state != PackageState.Idle) asked = null }
    val entry = packages?.find { it.name == asked }
    val content = if (state != PackageState.Idle) SheetState(state, null) else entry?.let { SheetState(state, it) }
    val close: (() -> Unit)? = when (state) {
        is PackageState.Sending, is PackageState.Working -> null
        PackageState.Idle -> ({ asked = null })
        else -> actions.dismiss
    }
    Sheet(content, close) { shown ->
        if (shown.entry == null) StateContent(shown.state, actions)
        else RemoveContent(shown.entry, { asked = null }) {
            asked = null
            actions.remove(shown.entry.name)
        }
    }
}

private class SheetState(val state: PackageState, val entry: WatchPackage?) {
    /** The same for what only changes a little */
    val kind: Any get() = entry?.name ?: (state as? PackageState.Finished)?.result?.id ?: state::class
}

@Composable
private fun ChooseCard(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(44.dp), color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer) {
        Column(Modifier.padding(24.dp), Arrangement.spacedBy(32.dp)) {
            Badge(WatchIcons.Plus, RoundedCornerShape(22.dp), colors.onTertiaryContainer, colors.tertiaryContainer, 64.dp)
            Text(stringResource(Res.string.wm_choose_package), style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun PackageRow(modifier: Modifier, entry: WatchPackage, index: Int, count: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shapes = listOf(RoundedCornerShape(22.dp), RoundedCornerShape(14.dp), RoundedCornerShape(22.dp, 22.dp, 22.dp, 8.dp))
    Surface(modifier.fillMaxWidth(), rowShape(index, count), colors.surfaceBright) {
        Row(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(shapes[index % shapes.size])
                    .background(colors.secondaryContainer),
                Alignment.Center,
            ) {
                Text(
                    entry.title.take(1).uppercase(), Modifier.clearAndSetSemantics {}, color = colors.onSecondaryContainer,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                Text(about(entry), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun about(entry: WatchPackage) = listOfNotNull(entry.version, if (entry.size > 0) size(entry.size) else null).joinToString(" · ")

@Composable
private fun RemoveContent(entry: WatchPackage, onClose: () -> Unit, onRemove: () -> Unit) = SheetContent(
    WatchIcons.Minus, entry.title, entry.name + " · " + about(entry),
    stringResource(if (entry.removable) Res.string.wm_remove_explain else Res.string.wm_not_removable),
) {
    if (entry.removable) TwoButtons(stringResource(Res.string.wm_uninstall), onClose, onRemove)
    else BigButton(onClose) { Text(stringResource(Res.string.wm_close)) }
}

@Composable
private fun StateContent(state: PackageState, actions: AppsActions) {
    val close = stringResource(Res.string.wm_close)
    when (state) {
        is PackageState.Confirm -> {
            val name = PackageName.of(state.file.name)
            SheetContent(
                WatchIcons.Download, name.name,
                listOfNotNull(name.version?.let { stringResource(Res.string.wm_version_of, it) }, size(state.file.size)).joinToString(" · "),
                stringResource(Res.string.wm_install_explain),
            ) { TwoButtons(stringResource(Res.string.wm_install), actions.dismiss, actions.install) }
        }
        is PackageState.Sending -> SheetContent(
            WatchIcons.Download, PackageName.of(state.file.name).name,
            stringResource(Res.string.wm_sending_of, size(state.sent), size(state.file.size)), stringResource(Res.string.wm_sending),
        ) {
            Progress(state.sent.toFloat() / state.file.size)
            BigButton(actions.cancel, colors = ButtonDefaults.filledTonalButtonColors()) { Text(hostTexts.cancel) }
        }
        is PackageState.Working -> {
            val removing = state.operation == "remove"
            SheetContent(
                if (removing) WatchIcons.Minus else WatchIcons.Download, state.job?.name?.ifEmpty { null } ?: state.name, stage(state.job),
                stringResource(if (removing) Res.string.wm_removing else Res.string.wm_installing),
            ) { Progress(state.job?.percent?.let { it / 100f }) }
        }
        is PackageState.Finished -> {
            val result = state.result
            if (result.ok) SheetContent(
                WatchIcons.Check, result.name, result.version?.let { stringResource(Res.string.wm_version_of, it) },
                stringResource(if (result.operation == "remove") Res.string.wm_removed else Res.string.wm_installed),
            ) { BigButton(actions.dismiss) { Text(stringResource(Res.string.wm_done)) } }
            else FailureContent(result.name, Failure(result.error ?: "failed", result.detail), close, actions.dismiss)
        }
        is PackageState.Failed -> FailureContent(state.name, state.failure, close, actions.dismiss)
        PackageState.Idle -> {}
    }
}

@Composable
private fun FailureContent(name: String, failure: Failure, close: String, onClose: () -> Unit) =
    SheetContent(WatchIcons.Cross, name, stringResource(Res.string.wm_failed), failure.text()) {
        failure.detail?.let {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Text(
                    it,
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
        BigButton(onClose) { Text(close) }
    }

@Composable
private fun stage(job: Job?): String? = when (job?.stage) {
    "check" -> Res.string.wm_stage_check
    "unpack" -> Res.string.wm_stage_unpack
    "configure" -> Res.string.wm_stage_configure
    "remove" -> Res.string.wm_stage_remove
    else -> null
}?.let { stringResource(it) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Progress(part: Float?) {
    if (part == null) return LinearWavyProgressIndicator(Modifier.fillMaxWidth())
    val shown by animateFloatAsState(part, MaterialTheme.motionScheme.defaultSpatialSpec())
    LinearWavyProgressIndicator({ shown.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
}

/** Goes away when there is no [content] any more; [onClose] is null while it cannot be closed */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(content: SheetState?, onClose: (() -> Unit)?, body: @Composable (SheetState) -> Unit) {
    var shown by remember { mutableStateOf(content) }
    if (content != null && content !== shown) shown = content
    val current by rememberUpdatedState(content)
    val close by rememberUpdatedState(onClose)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || current == null || close != null },
    )
    LaunchedEffect(content == null) {
        if (content != null) return@LaunchedEffect
        if (shown != null) sheet.hide()
        shown = null
    }
    val last = shown ?: return
    ModalBottomSheet(
        { close?.invoke() }, sheetState = sheet,
        shape = RoundedCornerShape(topStart = 44.dp, topEnd = 44.dp),
        containerColor = MaterialTheme.colorScheme.surfaceBright,
        dragHandle = null,
    ) {
        Fade(last, Modifier.fillMaxWidth(), key = { it.kind }, alignment = Alignment.BottomCenter) { body(if (it.kind == last.kind) last else it) }
        // One that was swiped away comes up again when there is more to show
        LaunchedEffect(sheet.currentValue, content?.kind) {
            repeat(2) { withFrameNanos {} }
            if (current != null && sheet.targetValue == SheetValue.Hidden) sheet.show()
        }
    }
}

@Composable
private fun SheetContent(icon: ImageVector, title: String, subtitle: String?, text: String, content: @Composable () -> Unit) = Column(
    Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 32.dp),
    Arrangement.spacedBy(20.dp),
) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(88.dp)
                .clip(cookieShape())
                .background(colors.hero),
            Alignment.Center,
        ) { Icon(icon, null, Modifier.size(40.dp), tint = colors.onHero) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
    }
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
    content()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TwoButtons(yes: String, onNo: () -> Unit, onYes: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    val style = MaterialTheme.typography.titleMedium
    Button(
        onNo, Modifier.weight(1f).heightIn(min = 72.dp), shape = RoundedCornerShape(36.dp, 14.dp, 14.dp, 36.dp),
        colors = ButtonDefaults.filledTonalButtonColors(),
    ) { Text(hostTexts.cancel, style = style) }
    Button(onYes, Modifier.weight(1f).heightIn(min = 72.dp), shape = RoundedCornerShape(14.dp, 36.dp, 36.dp, 14.dp)) { Text(yes, style = style) }
}
