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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.Fade
import org.asteroidos.sync.ui.Move
import org.asteroidos.sync.ui.ScreenHost
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.rememberLast
import org.asteroidos.sync.watchmanager.model.Settings
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

const val FACE_KEY = "face.current"

/** The page of the face is the tab of the faces */
private const val FACE_PAGE = "face"

/** The list whose names the phone can tell more about */
private const val ZONES = "zones"

/** Pages with values that the watch does not tell when they change */
private val moving = setOf("time", "date", "about", "ssh")

/** What the watch refused, over the screen */
@Composable
fun WithFailures(settings: Settings, bottomSpace: Dp, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(settings) {
        settings.failures.collect { snackbars.showSnackbar(getString(failureText(it), it.code)) }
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
fun rememberPick(field: Schema.Field?, host: FieldHost): (String) -> Unit {
    var waiting by remember(field?.key) { mutableStateOf<String?>(null) }
    val value = waiting
    if (field != null && value != null) Question(field, { waiting = null }) { host.set(field.key, value) }
    return { if (field?.confirm == true) waiting = it else if (field != null) host.set(field.key, it) }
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
