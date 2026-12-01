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
package org.asteroidos.desk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.asteroidos.desk.Connection
import org.asteroidos.desk.Cuts
import org.asteroidos.desk.Pictures
import org.asteroidos.desk.Watch
import org.asteroidos.desk.texts.*
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.ui.rememberLast
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.ui.AppsActions
import org.asteroidos.sync.watchmanager.ui.AppsScreen
import org.asteroidos.sync.watchmanager.ui.CropScreen
import org.asteroidos.sync.watchmanager.ui.FACE_KEY
import org.asteroidos.sync.watchmanager.ui.FieldHost
import org.asteroidos.sync.watchmanager.ui.PicturesScreen
import org.asteroidos.sync.watchmanager.ui.SettingsPages
import org.asteroidos.sync.watchmanager.ui.WallpaperSend
import org.asteroidos.sync.watchmanager.ui.WithFailures
import org.asteroidos.sync.watchmanager.ui.collect
import org.asteroidos.sync.watchmanager.ui.rememberPick
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the rail leads to. Only [WATCH] needs nothing from the watch. */
enum class Section(val title: StringResource, val icon: ImageVector, val service: Int?) {
    WATCH(Res.string.watch, SyncIcons.Watch, null),
    FACES(Res.string.faces, SyncIcons.Clock, Packet.SETTINGS),
    APPS(Res.string.apps, SyncIcons.Apps, Packet.FILES),
    SETTINGS(Res.string.settings, SyncIcons.Sliders, Packet.SETTINGS),
}

/** The frame: the rail and the section beside it */
@Composable
fun DeskFrame(sections: List<Section>, selected: Section, onSelect: (Section) -> Unit, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                sections.forEach { section ->
                    val title = stringResource(section.title)
                    NavigationRailItem(section == selected, { onSelect(section) }, { Icon(section.icon, null) }, Modifier.padding(vertical = 4.dp), label = { Text(title) })
                }
            }
            // Made for a phone, they do not become wider than is good to read
            Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer), Alignment.TopCenter) {
                Box(Modifier.widthIn(max = if (selected == Section.FACES) 1100.dp else 760.dp).fillMaxSize()) { content() }
            }
        }
    }

/** The pictures of the watch, and its settings; asks before something that ends this connection */
private class DeskHost(private val watch: Watch, private val onPick: (Schema.Field) -> Unit, private val onCut: (() -> Unit) -> Unit) : FieldHost {
    override fun set(key: String, value: Any) {
        watch.touch()
        if (Cuts.byValue(key, value)) onCut { watch.settings.set(key, value) } else watch.settings.set(key, value)
    }

    override fun act(key: String, arguments: Map<String, Any?>) {
        watch.touch()
        // The watch asks about the others itself
        if (Cuts.byAction(key)) onCut { watch.settings.act(key, arguments) } else watch.settings.act(key, arguments)
    }

    override fun items(list: String) = watch.settings.items(list)
    override fun reload(list: String) = watch.settings.reload(list)
    override fun pick(field: Schema.Field) = onPick(field)
    override fun refresh() = watch.settings.refresh()
    override suspend fun preview(list: String, id: String): ImageBitmap? {
        val preview = watch.settings.preview(list, id) ?: return null
        return withContext(Dispatchers.Default) { Pictures.preview(preview.data) }
    }
}

@Composable
fun Desk(watch: Watch, onPairAgain: () -> Unit, onForget: () -> Unit, onChoosePackage: () -> Unit, onChoosePicture: () -> Unit) {
    val state by watch.state.collectAsState()
    val services by watch.services.collectAsState()
    var selected by rememberSaveable { mutableStateOf(Section.WATCH) }
    val sections = Section.entries.filter { it.service == null || state == Connection.On && it.service in services }
    val section = selected.takeIf { it in sections } ?: Section.WATCH
    var cut by remember { mutableStateOf<(() -> Unit)?>(null) }
    val picture by watch.picture.collectAsState()
    val cropping = picture
    if (cropping != null) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) { Crop(watch, cropping.let { remember(it) { it.toComposeImageBitmap() } }) }
        return
    }
    DeskFrame(sections, section, {
        watch.touch()
        selected = it
    }) {
        when (section) {
            Section.WATCH -> About(watch, state, onPairAgain, onForget)
            Section.FACES -> Faces(watch)
            Section.APPS -> Apps(watch, onChoosePackage)
            Section.SETTINGS -> Settings(watch, Packet.FILES in services, onChoosePicture) { cut = it }
        }
    }
    cut?.let { action ->
        AlertDialog(
            { cut = null },
            confirmButton = {
                Button({
                    cut = null
                    action()
                }) { Text(stringResource(Res.string.go_on)) }
            },
            dismissButton = { FilledTonalButton({ cut = null }) { Text(stringResource(Res.string.cancel)) } },
            title = { Text(stringResource(Res.string.cuts_title)) },
            text = { Text(stringResource(Res.string.cuts_text)) },
        )
    }
}

private val ABOUT = listOf("about.os", "about.version", "about.codename", "about.kernel", "about.uptime")

@Composable
private fun About(watch: Watch, state: Connection, onPairAgain: () -> Unit, onForget: () -> Unit) {
    val schema = rememberLast(watch.settings.schema.collectAsState().value)
    val about = ABOUT.mapNotNull { key ->
        val field = schema?.field(key)
        (field?.value as? String)?.takeIf { it.isNotEmpty() }?.let { field.label to it }
    }
    Overview(state, watch.pairing.address.toString(), about, watch.info?.free, OverviewActions(watch::connect, { watch.stop() }, onPairAgain, onForget))
}

@Composable
private fun Faces(watch: Watch) {
    val schema = rememberLast(watch.settings.schema.collectAsState().value)
    val host = remember(watch) { DeskHost(watch, {}, {}) }
    val faces by host.collect("faces")
    val field = schema?.field(FACE_KEY)
    val pick = rememberPick(field, host)
    WithFailures(watch.settings, 0.dp) {
        PicturesScreen(
            stringResource(Res.string.faces), "faces", faces, field?.value as? String, host, 16.dp, null, field != null && schema.canSet(field), pick,
        )
    }
}

@Composable
private fun Apps(watch: Watch, onChoose: () -> Unit) {
    val packages = rememberLast(watch.packages.packages.collectAsState().value)
    val state by watch.packages.state.collectAsState()
    val actions = remember(watch, onChoose) {
        AppsActions(onChoose, watch.packages::install, watch.packages::cancel, watch.packages::dismiss, watch.packages::remove)
    }
    AppsScreen(packages, state, actions, 16.dp)
}

@Composable
private fun Settings(watch: Watch, hasFiles: Boolean, onPicture: () -> Unit, onCut: (() -> Unit) -> Unit) {
    val schema by watch.settings.schema.collectAsState()
    val state by watch.wallpapers.state.collectAsState()
    val send: (@Composable () -> Unit)? = if (!hasFiles) null else {
        { WallpaperSend(state, watch.wallpapers::cancel, watch.wallpapers::dismiss, onPicture) }
    }
    WithFailures(watch.settings, 0.dp) {
        SettingsPages(schema, 16.dp, watch.settings::refresh, send) { onPick -> remember(watch, onPick) { DeskHost(watch, onPick, onCut) } }
    }
}

@Composable
private fun Crop(watch: Watch, image: ImageBitmap) {
    val schema by watch.settings.schema.collectAsState()
    val field = schema?.let { all -> all.field(Wallpapers.KEY)?.takeIf { all.canSet(it) } }
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 560.dp)) {
            CropScreen(image, watch.screenWidth.toFloat() / watch.screenHeight, field != null, { watch.picture.value = null }, watch::sendWallpaper)
        }
    }
}
