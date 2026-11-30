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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.sync.R
import org.asteroidos.sync.ui.rememberLast
import org.asteroidos.sync.ui.whileActive
import org.asteroidos.sync.watchmanager.android.Pictures
import org.asteroidos.sync.watchmanager.android.WatchManager
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Schema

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
    val field = schema?.field(FACE_KEY)
    val pick = rememberPick(field, host)
    WithFailures(manager.settings, bottomSpace) {
        PicturesScreen(
            stringResource(R.string.watch_faces), "faces", faces, field?.value as? String, host, bottomSpace, null,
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
    WithFailures(manager.settings, bottomSpace) {
        SettingsPages(schema, bottomSpace, manager.settings::refresh, send) { onPick -> remember(manager, onPick) { ManagerHost(manager, onPick) } }
    }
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
