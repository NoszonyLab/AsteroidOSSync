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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.R
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.Fade
import org.asteroidos.sync.ui.Move
import org.asteroidos.sync.ui.ScreenHost
import org.asteroidos.sync.ui.rememberLast
import org.asteroidos.sync.ui.whileActive
import org.asteroidos.sync.watchmanager.android.Pictures
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Schema

private const val FACE = "face.current"

/** The page of the face is the tab of the faces */
private const val FACE_PAGE = "face"

/** The list whose names the phone can tell more about */
private const val ZONES = "zones"

/** Pages with values that the watch does not tell when they change */
private val moving = setOf("time", "date", "about", "ssh")

private class ManagerHost(private val manager: WatchManager, private val onPick: (Schema.Field) -> Unit) : FieldHost {
    override fun set(key: String, value: Any) = manager.settings.set(key, value)
    override fun act(key: String, arguments: Map<String, Any?>) = manager.settings.act(key, arguments)
    override fun items(list: String) = manager.settings.items(list)
    override fun reload(list: String) = manager.settings.reload(list)
    override fun pick(field: Schema.Field) = onPick(field)
    override fun refresh() = manager.settings.refresh()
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
    LaunchedEffect(manager) {
        manager.settings.failures.collect { snackbars.showSnackbar(getString(failureText(it), it.code)) }
    }
    content()
    // Above the bar, and above the keyboard
    SnackbarHost(
        snackbars,
        Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = bottomSpace))),
    )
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

/** The picture that is being cropped */
@Composable
fun CropPage() {
    val manager = manager()
    val picture = whileActive(manager.picture.collectAsState().value) ?: return
    val image = remember(picture) { picture.asImageBitmap() }
    val schema = manager.settings.schema.collectAsState()
    val field by remember { derivedStateOf { schema.value?.let { all -> all.field(Wallpapers.KEY)?.takeIf { all.canSet(it) } } } }
    var waiting by remember { mutableStateOf<Crop?>(null) }
    val asked = field
    waiting?.let { crop -> if (asked != null) Question(asked, { waiting = null }) { manager.sendWallpaper(crop) } }
    CropScreen(image, manager.screenWidth.toFloat() / manager.screenHeight, field != null, { manager.picture.value = null }) { crop ->
        if (field?.confirm == true) waiting = crop else manager.sendWallpaper(crop)
    }
}

@Composable
fun FacesTab(bottomSpace: Dp) {
    val manager = manager()
    val schema = whileActive(rememberLast(manager.settings.schema.collectAsState().value))
    val host = remember(manager) { ManagerHost(manager) {} }
    val faces by host.collect("faces")
    val field = schema?.field(FACE)
    val pick = rememberPick(field, host)
    WithFailures(manager, bottomSpace) {
        PicturesScreen(
            androidx.compose.ui.res.stringResource(R.string.watch_faces), "faces", faces, field?.value as? String, host, bottomSpace, null,
            field != null && schema.canSet(field), pick,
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
    val pages = remember(known) { known?.let { all -> Schema(all.pages.filter { it.id != FACE_PAGE }) } }
    val place = pages?.let { place(it, pageId, picking) } ?: Place(Step.LIST, null, null)
    val back = {
        when (place.screen) {
            Step.LIST -> {}
            Step.PAGE -> pageId = null
            Step.PICTURES -> if (place.direct) pageId = null else picking = null
        }
    }
    LaunchedEffect(pageId) { if (pageId in moving) onRefresh() }
    ScreenHost(
        place.screen, { from, to -> if (to > from) Move.FORWARD else Move.BACK },
        back = when (place.screen) {
            Step.LIST -> null
            Step.PAGE -> Step.LIST
            Step.PICTURES -> if (place.direct) Step.LIST else Step.PAGE
        },
        onBack = back,
        // The next page begins at its beginning
        keep = { it <= place.screen && !(it == Step.PAGE && place.direct) }
    ) { screen ->
        // On its way out a page is still the one that it was
        val shown = rememberLast(place.takeIf { it.screen == screen })
        val page = shown?.page
        val field = shown?.field
        when {
            screen == Step.LIST || known == null -> SettingsScreen(pages, bottomSpace) { pageId = it }
            // Drawn in by the back gesture
            screen == Step.PAGE -> (page ?: place.page)?.let {
                // Another page that comes while one is leaving is another
                key(it.id) { SettingsPageScreen(it, known, host, bottomSpace, back) }
            }
            page != null && field != null -> key(page.id, field.key) {
                val list = (field.type as Schema.FieldType.Item).list
                val items by host.collect(list)
                if (list == ZONES) ZonesScreen(
                    if (shown.direct) page.title else field.title, items, field.value as? String, known.canSet(field), bottomSpace, back,
                    rememberPick(field, host),
                ) else PicturesScreen(
                    if (shown.direct) page.title else field.title, list, items, field.value as? String, host, bottomSpace, back,
                    known.canSet(field), rememberPick(field, host), send.takeIf { field.key == Wallpapers.KEY && known.canSet(field) },
                )
            }
        }
    }
}

private enum class Step { LIST, PAGE, PICTURES }

private class Place(val screen: Step, val page: Schema.Page?, val field: Schema.Field?, val direct: Boolean = false)

private fun place(schema: Schema, pageId: String?, picking: String?): Place {
    val page = schema.pages.find { it.id == pageId } ?: return Place(Step.LIST, null, null)
    // Nothing else is on these pages
    val only = page.fields.singleOrNull()?.takeIf { (it.type as? Schema.FieldType.Item)?.let { type -> it.key == Wallpapers.KEY || type.list == ZONES } == true }
    if (only != null) return Place(Step.PICTURES, page, only, true)
    val field = picking?.let { schema.field(it) }?.takeIf { it.type is Schema.FieldType.Item }
    return if (field == null) Place(Step.PAGE, page, null) else Place(Step.PICTURES, page, field)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WallpaperSend(state: Wallpapers.State, onCancel: () -> Unit, onDismiss: () -> Unit, onChoose: () -> Unit) =
    Fade(state, key = { it::class }) { WallpaperSendState(it, onCancel, onDismiss, onChoose) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WallpaperSendState(state: Wallpapers.State, onCancel: () -> Unit, onDismiss: () -> Unit, onChoose: () -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        if (state is Wallpapers.State.Sending) {
            Text(stringResource(Res.string.wm_sending), style = MaterialTheme.typography.bodyLarge)
            val part by animateFloatAsState(state.sent.toFloat() / state.size, MaterialTheme.motionScheme.defaultSpatialSpec())
            LinearWavyProgressIndicator({ part.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            BigButton(onCancel, colors = ButtonDefaults.filledTonalButtonColors()) { Text(hostTexts.cancel) }
            return@Column
        }
        if (state is Wallpapers.State.Failed)
            Text(state.failure.text(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
        BigButton({
            onDismiss()
            onChoose()
        }) { Text(stringResource(Res.string.wm_choose_picture)) }
    }

@Composable
fun AppsTab(bottomSpace: Dp, onChoose: () -> Unit) {
    val manager = manager()
    val packages = whileActive(rememberLast(manager.packages.packages.collectAsState().value))
    val state by manager.packages.state.collectAsState()
    val actions = remember(manager, onChoose) {
        AppsActions(onChoose, manager.packages::install, manager.packages::cancel, manager.packages::dismiss, manager.packages::remove)
    }
    AppsScreen(packages, state, actions, bottomSpace)
}
