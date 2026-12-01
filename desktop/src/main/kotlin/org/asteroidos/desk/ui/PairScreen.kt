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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.asteroidos.desk.Address
import org.asteroidos.desk.HostKey
import org.asteroidos.desk.Keys
import org.asteroidos.desk.Pairing
import org.asteroidos.desk.TroubleException
import org.asteroidos.desk.texts.*
import org.asteroidos.sync.ui.RoundButton
import org.asteroidos.sync.ui.SyncIcons
import org.jetbrains.compose.resources.stringResource
import java.io.IOException

/** What the screen asks for; the real one is the Pairer */
interface PairActions {
    suspend fun key(new: Boolean): String
    suspend fun scan(address: Address): HostKey
    suspend fun pair(address: Address, answered: HostKey, typed: String): Pairing?
    fun copy(text: String)
}

/** The first contact, or another one with [old] */
@Composable
fun PairScreen(actions: PairActions, old: Pairing?, onBack: (() -> Unit)?, onPaired: (Pairing) -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(old?.address?.toString().orEmpty()) }
    var typed by remember { mutableStateOf("") }
    var key by remember { mutableStateOf<String?>(null) }
    var keyFailed by remember { mutableStateOf(false) }
    var keyMissing by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(0) }
    var new by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var looking by remember { mutableStateOf(false) }
    var differs by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<TroubleException?>(null) }
    LaunchedEffect(actions, asked) {
        key = null
        keyFailed = false
        keyMissing = false
        try {
            key = actions.key(new)
        } catch (_: Keys.NoKeyException) {
            keyMissing = true
        } catch (_: IOException) {
            keyFailed = true
        }
        new = false
    }
    LaunchedEffect(copied) {
        if (copied) delay(COPIED_MS)
        copied = false
    }
    val where = Address.of(address)
    val ready = where != null && key != null && HostKey.typed(typed).length >= HostKey.ENOUGH && !looking

    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (onBack != null) RoundButton(SyncIcons.Back, stringResource(Res.string.back), onBack)
                Text(stringResource(Res.string.pair_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
            }
            Step(stringResource(Res.string.pair_address), stringResource(Res.string.pair_address_more)) {
                OutlinedTextField(
                    address, {
                        address = it
                        trouble = null
                        differs = false
                    },
                    Modifier.fillMaxWidth(), enabled = !looking, label = { Text(stringResource(Res.string.address)) }, singleLine = true,
                    isError = address.isNotBlank() && where == null,
                )
            }
            Step(stringResource(Res.string.pair_key), stringResource(Res.string.pair_key_more)) {
                if (keyFailed || keyMissing) {
                    Text(stringResource(if (keyMissing) Res.string.pair_key_missing else Res.string.pair_key_failed), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton({ asked++ }) { Text(stringResource(Res.string.try_again)) }
                        if (keyMissing) FilledTonalButton({
                            new = true
                            asked++
                        }) { Text(stringResource(Res.string.pair_key_new)) }
                    }
                }
                key?.let { line ->
                    SelectionContainer { Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
                    FilledTonalButton({
                        actions.copy(line)
                        copied = true
                    }) { Text(stringResource(if (copied) Res.string.copied else Res.string.copy)) }
                }
            }
            Step(stringResource(Res.string.pair_fingerprint), stringResource(Res.string.pair_fingerprint_more)) {
                OutlinedTextField(
                    typed, {
                        typed = it
                        differs = false
                    },
                    Modifier.fillMaxWidth(), enabled = !looking, label = { Text(stringResource(Res.string.pair_fingerprint_label)) }, singleLine = true,
                    isError = differs, textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                )
            }
            val problem = trouble?.let { stringResource(it.trouble.title) + ". " + stringResource(it.trouble.more) }
                ?: if (differs) stringResource(Res.string.pair_differs) else null
            if (problem != null) Text(
                problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge,
            )
            Button({
                val to = where ?: return@Button
                looking = true
                trouble = null
                differs = false
                scope.launch {
                    try {
                        val paired = actions.pair(to, actions.scan(to), typed)
                        if (paired == null) differs = true else onPaired(paired)
                    } catch (e: TroubleException) {
                        trouble = e
                    } catch (_: IOException) {
                        keyFailed = true
                    } finally {
                        looking = false
                    }
                }
            }, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled = ready) { Text(stringResource(if (looking) Res.string.pairing else Res.string.pair)) }
        }
    }
}

@Composable
private fun Step(title: String, text: String, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }

private const val COPIED_MS = 3000L
