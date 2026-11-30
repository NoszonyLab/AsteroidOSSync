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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LookaheadScope
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.protocol.Schema.FieldType

/** What the fields need of the rest of the app */
interface FieldHost {
    fun set(key: String, value: Any)
    fun act(key: String, arguments: Map<String, Any?>)
    fun items(list: String): StateFlow<List<Item>?>
    fun reload(list: String)
    suspend fun preview(list: String, id: String): ImageBitmap?

    /** Chooses an item with pictures on a screen of its own */
    fun pick(field: Schema.Field)

    /** Asks for the values that the watch does not tell when they change */
    fun refresh() = Unit
}

/** Above this many, options are in a list of their own */
private const val MAX_BUTTONS = 8

private const val DISABLED = 0.38f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun shade(enabled: Boolean): Float {
    val alpha by animateFloatAsState(if (enabled) 1f else DISABLED, MaterialTheme.motionScheme.defaultEffectsSpec())
    return alpha
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun rowShape(index: Int, count: Int): RoundedCornerShape {
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(if (index == 0) 24.dp else 6.dp, spec)
    val bottom by animateDpAsState(if (index == count - 1) 24.dp else 6.dp, spec)
    return RoundedCornerShape(top.coerceAtLeast(0.dp), top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp))
}

@Composable
private fun Card(index: Int, count: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), rowShape(index, count), MaterialTheme.colorScheme.surfaceBright,
) {
    Column(
        Modifier
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically), content = content,
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun ValueText(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End,
)

@Composable
fun Field(field: Schema.Field, index: Int, count: Int, enabled: Boolean, host: FieldHost, schema: Schema? = null) {
    // What waits for the answer of the user
    var waiting by remember { mutableStateOf<Any?>(null) }
    val set = { value: Any ->
        if (field.confirm) {
            // The question can have such values in it
            if (schema != null) host.refresh()
            waiting = value
        } else host.set(field.key, value)
    }
    waiting?.let { value ->
        val yes = (value as? Boolean)?.let { stringResource(if (it) Res.string.wm_switch_on else Res.string.wm_switch_off) }
        Question(field, { waiting = null }, schema?.question(field, value), yes) { host.set(field.key, value) }
    }
    val type = field.type
    when {
        type is FieldType.Action -> ActionField(field, type, index, count, enabled, host)
        field.readOnly || type is FieldType.Text -> TextField(field, index, count)
        type is FieldType.Bool -> SwitchField(field, index, count, enabled, set)
        type is FieldType.Number -> NumberField(field, type, index, count, enabled, set)
        type is FieldType.Choice -> ChoiceField(field, type, index, count, enabled, set)
        type is FieldType.Order -> OrderField(field, type, index, count, enabled, set)
        type is FieldType.Item -> ItemField(field, type, index, count, enabled, host)
    }
}

@Composable
private fun TextField(field: Schema.Field, index: Int, count: Int) = Card(index, count) {
    val text = when (val value = field.value) {
        null -> stringResource(if (field.available) Res.string.wm_unknown else Res.string.wm_unavailable)
        true -> stringResource(Res.string.wm_on)
        false -> stringResource(Res.string.wm_off)
        is List<*> -> value.joinToString(", ")
        is Long -> value.toString() + unit(field.type)
        else -> value.toString()
    }
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
        Label(field.title)
        ValueText(text, Modifier.weight(1f))
    }
}

private fun unit(type: FieldType) = when (val unit = (type as? FieldType.Number)?.unit) {
    null -> ""
    "%" -> "%"
    else -> " $unit"
}

@Composable
private fun SwitchField(field: Schema.Field, index: Int, count: Int, enabled: Boolean, set: (Any) -> Unit) = Card(
    index, count,
    Modifier
        .clip(rowShape(index, count))
        .toggleable(field.value == true, enabled, Role.Switch) { set(it) },
) {
    Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).alpha(shade(enabled))) {
            Label(field.title)
            Unavailable(field)
        }
        Switch(field.value == true, null, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Unavailable(field: Schema.Field) {
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        !field.available,
        enter = fadeIn(scheme.defaultEffectsSpec()) + expandVertically(scheme.defaultSpatialSpec()),
        exit = fadeOut(scheme.fastEffectsSpec()) + shrinkVertically(scheme.defaultSpatialSpec()),
    ) {
        Text(
            stringResource(Res.string.wm_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun NumberField(field: Schema.Field, type: FieldType.Number, index: Int, count: Int, enabled: Boolean, set: (Any) -> Unit) = Card(index, count) {
    val current = field.value as Long?
    var dragged by remember { mutableStateOf<Float?>(null) }
    var sent by remember { mutableFloatStateOf(Float.NaN) }
    val shown = dragged?.let { type.snap(it.toDouble()) } ?: current
    val title = field.title
    Column(Modifier.alpha(shade(enabled))) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Label(title)
            Text(
                shown?.let { it.toString() + unit(type) } ?: "–", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Unavailable(field)
    }
    val steps = (type.max - type.min) / type.step - 1
    Slider(
        value = dragged ?: (current ?: type.min).toFloat(),
        onValueChange = {
            dragged = it
            // A question is asked once, at the end
            val value = type.snap(it.toDouble())
            if (!field.confirm && value.toFloat() != sent) {
                sent = value.toFloat()
                set(value)
            }
        },
        modifier = Modifier.semantics { contentDescription = title },
        enabled = enabled,
        valueRange = type.min.toFloat()..type.max.toFloat(),
        steps = if (steps in 0..30) steps.toInt() else 0,
        onValueChangeFinished = {
            dragged?.let { if (field.confirm) set(type.snap(it.toDouble())) }
            dragged = null
            sent = Float.NaN
        },
    )
}

@Composable
private fun ChoiceField(field: Schema.Field, type: FieldType.Choice, index: Int, count: Int, enabled: Boolean, set: (Any) -> Unit) = Card(index, count) {
    if (type.options.size > MAX_BUTTONS) {
        var open by rememberSaveable { mutableStateOf(false) }
        val chosen = type.options.find { it.id == field.value }
        ChosenRow(field, chosen?.let { field.title(it) }, enabled) { open = true }
        if (open) ListDialog(
            field.title, type.options.map { it.id to field.title(it) }, field.value as String?, { open = false },
        ) {
            open = false
            set(it)
        }
        return@Card
    }
    Label(field.title, Modifier.alpha(shade(enabled)))
    Unavailable(field)
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(4.dp)) {
        type.options.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                row.forEach { option ->
                    OptionButton(field.title(option), option.id == field.value, enabled, Modifier.weight(1f)) { set(option.id) }
                }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionButton(text: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val corner by animateDpAsState(if (selected) 26.dp else 12.dp, MaterialTheme.motionScheme.fastSpatialSpec())
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(if (selected) colors.primary else colors.surfaceContainer, effects)
    val content by animateColorAsState(if (selected) colors.onPrimary else colors.onSurface, effects)
    Surface(
        modifier
            .alpha(shade(enabled))
            .clip(RoundedCornerShape(corner))
            .selectable(selected, enabled, Role.RadioButton, onClick = onClick),
        RoundedCornerShape(corner), container, content,
    ) {
        Box(
            Modifier
                .heightIn(min = 52.dp)
                .padding(8.dp),
            Alignment.Center,
        ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun ChosenRow(field: Schema.Field, value: String?, enabled: Boolean, onClick: () -> Unit) = Column {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(shade(enabled))
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(16.dp),
    ) {
        Label(field.title)
        ValueText(value ?: stringResource(Res.string.wm_unknown), Modifier.weight(1f))
    }
    Unavailable(field)
    ActionButton(stringResource(Res.string.wm_change), enabled, Modifier.padding(top = 12.dp), onClick = onClick)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActionButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Button(
    onClick, ButtonDefaults.shapes(RoundedCornerShape(50), RoundedCornerShape(16.dp)),
    modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp),
    enabled, ButtonDefaults.filledTonalButtonColors(),
) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OrderField(field: Schema.Field, type: FieldType.Order, index: Int, count: Int, enabled: Boolean, set: (Any) -> Unit) = Card(index, count) {
    @Suppress("UNCHECKED_CAST")
    val value = (field.value as List<String>?).orEmpty()
    Label(field.title)
    Unavailable(field)
    val scheme = MaterialTheme.motionScheme
    Column(Modifier.alpha(shade(enabled))) {
        LookaheadScope {
            Column(Modifier.animateContentSize(scheme.defaultSpatialSpec())) {
                value.forEachIndexed { at, id ->
                    key(id) {
                        val option = type.options.find { it.id == id }
                        val title = if (option == null) id else field.title(option)
                        Row(
                            Modifier.animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> scheme.defaultSpatialSpec() }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Where nothing can be left out, one is put in the place of another
                            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            IconButton({ set(value.swapped(at, at - 1)) }, enabled = enabled && at > 0) {
                                Icon(WatchIcons.Up, stringResource(Res.string.wm_move_up) + ": " + title)
                            }
                            IconButton({ set(value.swapped(at, at + 1)) }, enabled = enabled && at < value.lastIndex) {
                                Icon(WatchIcons.Down, stringResource(Res.string.wm_move_down) + ": " + title)
                            }
                            if (value.size > type.min) IconButton({ set(value - id) }, enabled = enabled) {
                                Icon(WatchIcons.Cross, stringResource(Res.string.wm_remove) + ": " + title)
                            } else Menu(field, type, value, stringResource(Res.string.wm_change) + ": " + title, enabled) { new ->
                                set(value.map { if (it == id) new else it })
                            }
                        }
                    }
                }
            }
        }
        if (value.size < type.max) {
            var open by remember { mutableStateOf(false) }
            Box {
                TextButton({ open = true }, enabled = enabled) { Text(stringResource(Res.string.wm_add)) }
                OptionMenu(field, type, value, open, { open = false }) { set(value + it) }
            }
        }
    }
}

private fun List<String>.swapped(a: Int, b: Int) = toMutableList().also {
    it[a] = this[b]
    it[b] = this[a]
}

@Composable
private fun Menu(field: Schema.Field, type: FieldType.Order, value: List<String>, description: String, enabled: Boolean, onPick: (String) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }, enabled = enabled) { Icon(SyncIcons.Sliders, description) }
    OptionMenu(field, type, value, open, { open = false }, onPick)
}

@Composable
private fun OptionMenu(field: Schema.Field, type: FieldType.Order, value: List<String>, open: Boolean, onClose: () -> Unit, onPick: (String) -> Unit) =
    DropdownMenu(open, onClose) {
        type.options.filter { it.id !in value }.forEach { option ->
            DropdownMenuItem({ Text(field.title(option)) }, {
                onClose()
                onPick(option.id)
            })
        }
    }

@Composable
private fun ItemField(field: Schema.Field, type: FieldType.Item, index: Int, count: Int, enabled: Boolean, host: FieldHost) = Card(index, count) {
    val items by host.collect(type.list)
    val label = field.value?.let { id -> items?.find { it.id == id }?.label ?: id.toString().substringAfterLast('/') }
    if (type.list == "faces" || type.list == "wallpapers") ChosenRow(field, label, enabled) { host.pick(field) }
    else {
        var open by rememberSaveable { mutableStateOf(false) }
        var waiting by remember { mutableStateOf<String?>(null) }
        ChosenRow(field, label, enabled) { open = true }
        if (open) ListDialog(field.title, items?.map { it.id to it.label }, field.value as String?, { open = false }) {
            open = false
            if (field.confirm) waiting = it else host.set(field.key, it)
        }
        waiting?.let { value -> Question(field, { waiting = null }) { host.set(field.key, value) } }
    }
}

@Composable
fun FieldHost.collect(list: String): State<List<Item>?> = remember(this, list) { items(list) }.collectAsState()

@Composable
private fun ActionField(field: Schema.Field, type: FieldType.Action, index: Int, count: Int, enabled: Boolean, host: FieldHost) {
    var open by rememberSaveable { mutableStateOf(false) }
    Card(index, count) {
        ActionButton(field.title, enabled) {
            if (type.arguments.isEmpty() && !field.confirm) host.act(field.key, emptyMap()) else open = true
        }
        Unavailable(field)
    }
    if (!open) return
    if (type.arguments.isEmpty()) Question(field, { open = false }) { host.act(field.key, emptyMap()) }
    else ArgumentsDialog(field, type, host, { open = false }) { host.act(field.key, it) }
}

@Composable
fun Question(field: Schema.Field, onClose: () -> Unit, question: String? = null, yes: String? = null, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(field.title) },
    text = { Text(question ?: field.question ?: stringResource(Res.string.wm_confirm_title)) },
    confirmButton = {
        Button({
            onClose()
            onYes()
        }) { Text(yes ?: field.title) }
    },
    dismissButton = { FilledTonalButton(onClose) { Text(hostTexts.cancel) } },
)
