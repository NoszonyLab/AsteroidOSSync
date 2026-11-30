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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.watchmanager.model.PublicKey
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.protocol.Schema.ArgumentType
import org.asteroidos.sync.watchmanager.protocol.Schema.FieldType
import java.util.Calendar

private const val SEARCH_FROM = 12
private const val ADD_KEY = "ssh.add"
private const val SET_PASSWORD = "ssh.set_password"

@Composable
internal fun RadioRow(text: String, selected: Boolean, detail: String? = null, below: String? = null, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .selectable(selected, enabled, Role.RadioButton, onClick = onClick)
        .heightIn(min = 48.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(selected, null, enabled = enabled)
    Column(Modifier.weight(1f)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (below != null) Text(below, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

/** One of [entries] (id and label); null while they are loaded */
@Composable
fun ListDialog(title: String, entries: List<Pair<String, String>>?, selected: String?, onClose: () -> Unit, onPick: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entries == null) {
                    Text(stringResource(Res.string.wm_loading))
                    return@Column
                }
                if (entries.size >= SEARCH_FROM) OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(Res.string.wm_search)) }, singleLine = true,
                )
                val found = if (search.isBlank()) entries
                else search.trim().replace(' ', '_').let { wanted ->
                    entries.filter { (id, label) -> id.contains(wanted, true) || label.replace(' ', '_').contains(wanted, true) }
                }
                if (found.isEmpty()) Text(stringResource(Res.string.wm_nothing_found))
                val state = rememberLazyListState(maxOf(0, entries.indexOfFirst { it.first == selected }))
                LaunchedEffect(search) { if (search.isNotBlank()) state.scrollToItem(0) }
                LazyColumn(Modifier.selectableGroup(), state) {
                    items(found, { it.first }) { (id, label) -> RadioRow(label, id == selected) { onPick(id) } }
                }
            }
        },
        confirmButton = { FilledTonalButton(onClose) { Text(hostTexts.cancel) } },
    )
}

/** What [argument] is when the dialog opens: numbers come from the clock of the phone where they are a time */
private fun startValue(key: String, argument: Schema.Argument): Any? = when (val type = argument.type) {
    is ArgumentType.Text -> ""
    is ArgumentType.Of -> when (val of = type.type) {
        is FieldType.Bool -> false
        is FieldType.Number -> {
            val now = Calendar.getInstance()
            when ("$key/${argument.key}") {
                "time.set/hour" -> now[Calendar.HOUR_OF_DAY]
                "time.set/minute" -> now[Calendar.MINUTE]
                "date.set/year" -> now[Calendar.YEAR]
                "date.set/month" -> now[Calendar.MONTH] + 1
                "date.set/day" -> now[Calendar.DAY_OF_MONTH]
                else -> of.min
            }.toString()
        }
        else -> null
    }
}

/** What is sent for what was typed; null when it cannot be sent, [Unit] when it is left out */
internal fun argumentValue(argument: Schema.Argument, typed: Any?): Any? = when (val type = argument.type) {
    is ArgumentType.Text -> {
        val text = typed as? String ?: ""
        when {
            text.isEmpty() && argument.optional -> Unit
            text.indexOf('\u0000') < 0 && String(text.toByteArray()) == text && text.toByteArray().size in type.min..type.max -> text
            else -> null
        }
    }
    is ArgumentType.Of -> when (val of = type.type) {
        is FieldType.Number -> (typed as? String)?.trim()?.toLongOrNull()?.takeIf { it in of.min..of.max && (it - of.min) % of.step == 0L }
        else -> typed
    } ?: Unit.takeIf { argument.optional }
}

/** Networks that an action can be about */
private fun usable(key: String, items: List<Item>) = when (key) {
    "wifi.forget", "wifi.autoconnect" -> items.filter { it.state == "saved" || it.state == "connected" }
    else -> items
}

class ArgumentsState(private val key: String, private val arguments: List<Schema.Argument>) {
    val typed = mutableStateMapOf<String, Any?>().apply { arguments.forEach { put(it.key, startValue(key, it)) } }

    /** What to send; null while something is missing */
    val values: Map<String, Any?>?
        get() = arguments.associate { it.key to argumentValue(it, if (key == ADD_KEY && it.key == "key") keyLine() else typed[it.key]) }
            .takeIf { null !in it.values && problem != Res.string.wm_password_differ && problem != Res.string.wm_password_rules }?.filterValues { it != Unit }

    private fun keyLine() = PublicKey.line(typed["key"] as? String ?: "")

    /** What is wrong with the whole, beyond a single argument; nothing while nothing is typed */
    val problem: StringResource?
        get() {
            if (key != SET_PASSWORD) return null
            val pass = typed["pass"] as? String ?: ""
            return when {
                pass.isEmpty() -> null
                pass.any { it !in ' '..'~' } || pass.trim() != pass || pass.length !in 8..64 -> Res.string.wm_password_rules
                pass != typed["again"] -> Res.string.wm_password_differ
                else -> null
            }
        }
}

@Composable
fun ArgumentsDialog(field: Schema.Field, type: FieldType.Action, host: FieldHost, onClose: () -> Unit, onDone: (Map<String, Any?>) -> Unit) {
    val state = remember { ArgumentsState(field.key, type.arguments) }
    val values = state.values
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(field.title) },
        text = {
            ArgumentsForm(field, type, state, host)
        },
        confirmButton = {
            Button({
                onClose()
                onDone(values!!)
            }, enabled = values != null) { Text(hostTexts.ok) }
        },
        dismissButton = { FilledTonalButton(onClose) { Text(hostTexts.cancel) } },
    )
}

@Composable
fun ArgumentsForm(field: Schema.Field, type: FieldType.Action, state: ArgumentsState, host: FieldHost) =
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        if (field.confirm) Text(field.question ?: stringResource(Res.string.wm_confirm_title))
        type.arguments.forEach { argument ->
            ArgumentInput(field, argument, state.typed[argument.key], host) { state.typed[argument.key] = it }
        }
        state.problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }

@Composable
private fun ArgumentInput(field: Schema.Field, argument: Schema.Argument, typed: Any?, host: FieldHost, onChange: (Any?) -> Unit) {
    val title = field.title(argument).let { if (argument.optional) stringResource(Res.string.wm_optional, it) else it }
    val valid = argumentValue(argument, typed) != null
    val type = (argument.type as? ArgumentType.Of)?.type
    val text = argument.type as? ArgumentType.Text
    when {
        field.key == ADD_KEY && argument.key == "key" -> KeyInput(title, typed as? String ?: "", onChange)
        text != null -> OutlinedTextField(
            typed as? String ?: "", onChange, Modifier.fillMaxWidth(), label = { Text(title) }, singleLine = true,
            isError = !valid && typed != "",
            visualTransformation = if (text.secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (text.secret) KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        )
        type is FieldType.Number -> OutlinedTextField(
            typed as? String ?: "", onChange, Modifier.fillMaxWidth(), label = { Text("$title (${type.min}–${type.max})") }, singleLine = true,
            isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        type is FieldType.Bool -> Row(
            Modifier
                .fillMaxWidth()
                .toggleable(typed == true, role = Role.Switch, onValueChange = onChange)
                .heightIn(min = 48.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Switch(typed == true, null)
        }
        type is FieldType.Choice -> Column(Modifier.selectableGroup()) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            type.options.forEach { RadioRow(it.label, it.id == typed) { onChange(it.id) } }
        }
        type is FieldType.Item -> Column(Modifier.selectableGroup()) {
            // Also starts a scan, where there is one
            LaunchedEffect(type.list) { host.reload(type.list) }
            val items by host.collect(type.list)
            Text(title, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
            val shown = items?.let { usable(field.key, it) }
            if (shown == null) Text(stringResource(Res.string.wm_loading))
            else if (shown.isEmpty()) Text(stringResource(Res.string.wm_nothing_found))
            shown?.forEach { item ->
                val below = listOfNotNull(item.account, item.detail, if (item.fixed) stringResource(Res.string.wm_key_fixed) else null)
                RadioRow(
                    item.label, item.id == typed, if (type.list == "networks") "${item.strength}%" else null,
                    below.joinToString("\n").ifEmpty { null }, !item.fixed,
                ) { onChange(item.id) }
            }
        }
    }
}
