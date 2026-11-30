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

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.R
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.rememberLast
import org.asteroidos.sync.watchmanager.android.Pictures
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Schema

private const val FACE = "face.current"

/** Pages with only one of these open as the pictures themselves */
private val pictures = setOf(Wallpapers.KEY, FACE)

/** Pages with values that the watch does not tell when they change */
private val moving = setOf("time", "date", "about")

private class ManagerHost(private val manager: WatchManager, private val onPick: (Schema.Field) -> Unit) : FieldHost {
    override fun set(key: String, value: Any) = manager.settings.set(key, value)
    override fun act(key: String, arguments: Map<String, Any?>) = manager.settings.act(key, arguments)
    override fun items(list: String) = manager.settings.items(list)
    override fun reload(list: String) = manager.settings.reload(list)
    override fun pick(field: Schema.Field) = onPick(field)
    override suspend fun preview(list: String, id: String): ImageBitmap? {
        val preview = manager.settings.preview(list, id) ?: return null
        return withContext(Dispatchers.Default) { Pictures.preview(preview.data)?.asImageBitmap() }
    }
}

@Composable
private fun manager() = WatchManager.of(LocalContext.current)

/** What the watch refused, over the screen */
@Composable
private fun WithFailures(manager: WatchManager, bottomSpace: Dp, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    val snackbars = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(manager, resources) {
        manager.settings.failures.collect { snackbars.showSnackbar(resources.getString(failureText(it), it.code)) }
    }
    content()
    SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomSpace))
}

/** Sets an item, after a question where the watch wants one */
@Composable
private fun rememberPick(field: Schema.Field?, host: FieldHost): (String) -> Unit {
    var waiting by remember(field?.key) { mutableStateOf<String?>(null) }
    val value = waiting
    if (field != null && value != null) Question(field, { waiting = null }) { host.set(field.key, value) }
    return { if (field?.confirm == true) waiting = it else if (field != null) host.set(field.key, it) }
}

/** What was chosen outside the app. It is remembered above the tabs, which go away with the connection. */
class Pickers(val choosePackage: () -> Unit, val choosePicture: () -> Unit)

@Composable
fun rememberPickers(): Pickers {
    val manager = manager()
    // Any type: what a package is called differs between the apps that have files
    val packages = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) manager.pickPackage(uri)
    }
    val pictures = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) manager.pickPicture(uri)
    }
    return remember(packages, pictures) {
        Pickers({ packages.launch(arrayOf("*/*")) }, { pictures.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
    }
}

/** Instead of [content] while a picture is cropped */
@Composable
fun WithCrop(content: @Composable () -> Unit) {
    val manager = manager()
    val picture = manager.picture.collectAsState().value
    // The way back is to where the picture was chosen
    val holder = rememberSaveableStateHolder()
    if (picture == null) return holder.SaveableStateProvider("content", content)
    val image = remember(picture) { picture.asImageBitmap() }
    val schema = manager.settings.schema.collectAsState()
    val field by remember { derivedStateOf { schema.value?.let { all -> all.field(Wallpapers.KEY)?.takeIf { all.canSet(it) } } } }
    var waiting by remember { mutableStateOf<Crop?>(null) }
    BackHandler { manager.picture.value = null }
    val asked = field
    waiting?.let { crop -> if (asked != null) Question(asked, { waiting = null }) { manager.sendWallpaper(crop) } }
    CropScreen(image, manager.screenWidth.toFloat() / manager.screenHeight, field != null, { manager.picture.value = null }) { crop ->
        if (field?.confirm == true) waiting = crop else manager.sendWallpaper(crop)
    }
}

@Composable
fun FacesTab(bottomSpace: Dp) {
    val manager = manager()
    val schema by manager.settings.schema.collectAsState()
    val host = remember(manager) { ManagerHost(manager) {} }
    val faces by host.collect("faces")
    val field = schema?.field(FACE)
    val pick = rememberPick(field, host)
    WithFailures(manager, bottomSpace) {
        PicturesScreen(
            stringResource(R.string.watch_faces), "faces", faces, field?.value as? String, host, bottomSpace, null,
            field != null && schema?.canSet(field) == true, pick,
        )
    }
}

@Composable
fun SettingsTab(bottomSpace: Dp, onPicture: () -> Unit) {
    val manager = manager()
    val schema by manager.settings.schema.collectAsState()
    val hasFiles by manager.hasFiles.collectAsState()
    val state by manager.wallpapers.state.collectAsState()
    val send: (@Composable () -> Unit)? = if (!hasFiles) null else {
        { WallpaperSend(state, manager.wallpapers::cancel, manager.wallpapers::dismiss, onPicture) }
    }
    WithFailures(manager, bottomSpace) {
        SettingsPages(schema, bottomSpace, manager.settings::refresh, send) { onPick -> remember(manager, onPick) { ManagerHost(manager, onPick) } }
    }
}

/** The list of the pages, the pages, and the pictures to choose from; [send] is what a wallpaper can be sent with */
@Composable
fun SettingsPages(
    schema: Schema?,
    bottomSpace: Dp,
    onRefresh: () -> Unit,
    send: (@Composable () -> Unit)?,
    rememberHost: @Composable ((Schema.Field) -> Unit) -> FieldHost,
) {
    var pageId by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val host = rememberHost(remember { { picking = it.key } })
    // Without a description for a moment, what there was stays
    val known = rememberLast(schema)
    val page = known?.pages?.find { it.id == pageId }
    // Nothing else is on these pages
    val only = page?.fields?.singleOrNull()?.takeIf { it.key in pictures && it.type is Schema.FieldType.Item }
    val field = only ?: picking?.let { known?.field(it) }
    val holder = rememberSaveableStateHolder()
    val back = {
        val left = if (field != null) "pictures" else "page"
        if (field != null && only == null) picking = null else pageId = null
        // The next one begins at its beginning
        holder.removeState(left)
    }
    BackHandler(page != null) { back() }
    LaunchedEffect(pageId) { if (pageId in moving) onRefresh() }
    val type = field?.type as? Schema.FieldType.Item
    when {
        page == null -> holder.SaveableStateProvider("list") { SettingsScreen(known, bottomSpace) { pageId = it } }
        field == null || type == null -> holder.SaveableStateProvider("page") { SettingsPageScreen(page, known, host, bottomSpace, back) }
        else -> holder.SaveableStateProvider("pictures") {
            val items by host.collect(type.list)
            PicturesScreen(
                if (only == null) field.title else page.title, type.list, items, field.value as? String, host, bottomSpace, back,
                known.canSet(field), rememberPick(field, host), send.takeIf { field.key == Wallpapers.KEY && known.canSet(field) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WallpaperSend(state: Wallpapers.State, onCancel: () -> Unit, onDismiss: () -> Unit, onChoose: () -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        if (state is Wallpapers.State.Sending) {
            Text(stringResource(R.string.wm_sending), style = MaterialTheme.typography.bodyLarge)
            LinearWavyProgressIndicator({ state.sent.toFloat() / state.size }, Modifier.fillMaxWidth())
            BigButton(onCancel, colors = ButtonDefaults.filledTonalButtonColors()) { Text(stringResource(R.string.cancel)) }
            return@Column
        }
        if (state is Wallpapers.State.Failed)
            Text(state.failure.text(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
        BigButton({
            onDismiss()
            onChoose()
        }) { Text(stringResource(R.string.wm_choose_picture)) }
    }

@Composable
fun AppsTab(bottomSpace: Dp, onChoose: () -> Unit) {
    val manager = manager()
    val packages = rememberLast(manager.packages.packages.collectAsState().value)
    val state by manager.packages.state.collectAsState()
    val actions = remember(manager, onChoose) {
        AppsActions(onChoose, manager.packages::install, manager.packages::cancel, manager.packages::dismiss, manager.packages::remove)
    }
    AppsScreen(packages, state, actions, bottomSpace)
}
