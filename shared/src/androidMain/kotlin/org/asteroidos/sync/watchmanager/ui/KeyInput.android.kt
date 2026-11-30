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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.watchmanager.android.Github
import org.asteroidos.sync.watchmanager.model.PublicKey
import java.io.IOException

private const val FILE_MAX = 16384

private val problems = mapOf(
    PublicKey.Problem.PRIVATE to Res.string.wm_err_private_key,
    PublicKey.Problem.BAD to Res.string.wm_err_bad_key,
)

@Composable
actual fun KeyInput(title: String, text: String, onChange: (String) -> Unit) = KeyInput(title, text, onChange) { Github.keys(it) }

/** A public key: pasted, of a file, of an account on GitHub */
@Composable
fun KeyInput(title: String, text: String, onChange: (String) -> Unit, find: suspend (String) -> List<String>) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var message by remember { mutableStateOf<StringResource?>(null) }
        var github by remember { mutableStateOf(false) }
        // Also after the list is closed and open again
        var picked by remember { mutableStateOf("") }
        val change = { new: String ->
            message = null
            // Not even in the field: it would stay in what the keyboard remembers
            if (PublicKey.problem(new) == PublicKey.Problem.PRIVATE) {
                message = Res.string.wm_err_private_key
                onChange("")
            } else {
                onChange(new)
            }
        }
        val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) scope.launch {
                val read = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.let { String(Github.read(it, FILE_MAX)) }
                    } catch (_: IOException) {
                        null
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                if (read == null) message = Res.string.wm_err_read else change(read.trim())
            }
        }
        val shown = message ?: if (text.isEmpty()) null else problems[PublicKey.problem(text)]
        OutlinedTextField(
            text, change, Modifier.fillMaxWidth(), label = { Text(title) }, isError = shown != null, maxLines = 5,
            supportingText = { Text(stringResource(shown ?: Res.string.wm_key_hint)) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ file.launch(arrayOf("*/*")) }) { Text(stringResource(Res.string.wm_key_file)) }
            FilledTonalButton({ github = !github }) { Text(stringResource(Res.string.wm_key_github)) }
        }
        if (github) GithubKeys(text, find, { if (text == picked) change("") }) {
            picked = it
            change(it)
        }
    }

@Composable
private fun GithubKeys(text: String, find: suspend (String) -> List<String>, onName: () -> Unit, onPick: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf<StringResource?>(null) }
    var searching by remember { mutableStateOf(false) }
    val valid = PublicKey.isGithubName(name.trim())
    OutlinedTextField(
        name, {
            // Keys of one name are not left for another
            onName()
            name = it
            found = emptyList()
            message = null
        },
        Modifier.fillMaxWidth(), enabled = !searching, label = { Text(stringResource(Res.string.wm_key_github_name)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    FilledTonalButton(
        {
            searching = true
            message = null
            scope.launch {
                try {
                    found = find(name.trim())
                    message = if (found.isEmpty()) Res.string.wm_key_github_none else Res.string.wm_key_github_compare
                } catch (_: IOException) {
                    message = Res.string.wm_key_github_network
                } finally {
                    searching = false
                }
            }
        },
        enabled = valid && !searching,
    ) { Text(stringResource(Res.string.wm_key_github_search)) }
    message?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
    Column(Modifier.selectableGroup()) {
        found.forEach { line ->
            RadioRow(line.substringBefore(' '), text == line, below = Github.fingerprint(line)) { onPick(line) }
        }
    }
}
