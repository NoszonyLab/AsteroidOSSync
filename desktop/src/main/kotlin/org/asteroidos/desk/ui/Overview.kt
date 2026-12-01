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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.asteroidos.desk.Connection
import org.asteroidos.desk.Trouble
import org.asteroidos.desk.texts.*
import org.asteroidos.sync.ui.fileSize
import org.asteroidos.sync.ui.hero
import org.asteroidos.sync.ui.onHero
import org.jetbrains.compose.resources.stringResource

class OverviewActions(
    val connect: () -> Unit = {},
    val stop: () -> Unit = {},
    val pairAgain: () -> Unit = {},
    val forget: () -> Unit = {},
)

/** [about] is what the watch says of itself, [free] its space in bytes */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Overview(state: Connection, address: String, about: List<Pair<String, String>>, free: Long?, actions: OverviewActions) {
    var forgetting by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(16.dp)) {
            val colors = MaterialTheme.colorScheme
            val trouble = (state as? Connection.Off)?.trouble ?: (state as? Connection.Connecting)?.last
            val on = state == Connection.On
            Surface(Modifier.fillMaxWidth(), RoundedCornerShape(36.dp), if (on) colors.hero else colors.surfaceBright, if (on) colors.onHero else colors.onSurface) {
                Column(Modifier.padding(28.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(
                            when {
                                on -> Res.string.connected
                                state is Connection.Connecting -> Res.string.connecting
                                trouble != null -> trouble.title
                                else -> Res.string.not_connected
                            },
                        ),
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                    )
                    if (on) Text(stringResource(Res.string.connected_more))
                    else if (trouble != null) Text(stringResource(trouble.more), style = MaterialTheme.typography.bodyLarge)
                    if (state is Connection.Connecting) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        when {
                            on -> Button(actions.stop, colors = ButtonDefaults.buttonColors(colors.onHero, colors.hero)) { Text(stringResource(Res.string.disconnect)) }
                            state is Connection.Connecting -> FilledTonalButton(actions.stop) { Text(stringResource(Res.string.stop)) }
                            // Not beside the stop: whoever answers there with another key gets nothing
                            trouble != Trouble.HOST_KEY -> Button(actions.connect) { Text(stringResource(Res.string.connect)) }
                        }
                        if (!on && trouble?.needsPairing == true) FilledTonalButton(actions.pairAgain) { Text(stringResource(Res.string.pair_again)) }
                    }
                }
            }
            Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), colors.surfaceBright) {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    Fact(stringResource(Res.string.address), address)
                    if (free != null) Fact(stringResource(Res.string.free), fileSize(free))
                    about.forEach { (name, value) -> Fact(name, value) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(actions.pairAgain) { Text(stringResource(Res.string.change_address)) }
                TextButton({ forgetting = true }) { Text(stringResource(Res.string.forget)) }
            }
        }
    }
    if (forgetting) AlertDialog(
        { forgetting = false },
        confirmButton = {
            Button({
                forgetting = false
                actions.forget()
            }) { Text(stringResource(Res.string.forget)) }
        },
        dismissButton = { FilledTonalButton({ forgetting = false }) { Text(stringResource(Res.string.cancel)) } },
        title = { Text(stringResource(Res.string.forget)) },
        text = { Text(stringResource(Res.string.forget_text)) },
    )
}

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    Text(name, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(2f))
}
