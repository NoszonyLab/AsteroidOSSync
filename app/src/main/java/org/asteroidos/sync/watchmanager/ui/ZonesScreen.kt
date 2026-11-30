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

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.ui.BigButton
import org.asteroidos.sync.ui.Fade
import org.asteroidos.sync.ui.FittingText
import org.asteroidos.sync.ui.Page
import org.asteroidos.sync.ui.RoundButton
import org.asteroidos.sync.ui.SyncIcons
import org.asteroidos.sync.ui.cookieShape
import org.asteroidos.sync.ui.entryMotion
import org.asteroidos.sync.ui.hero
import org.asteroidos.sync.ui.onHero
import org.asteroidos.sync.ui.rememberPlace
import org.asteroidos.sync.ui.screenInsets
import org.asteroidos.sync.watchmanager.protocol.Item

private const val MINUTE_MS = 60_000L

/** The time, every minute while somebody can see it */
@Composable
private fun rememberMinute(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(MINUTE_MS - now % MINUTE_MS)
            }
        }
    }
    return now
}

/** Finding out what the phone calls some hundred zones takes a moment */
@Composable
private fun rememberZones(items: List<Item>?, locale: Locale): State<List<Zone>?> = produceState<List<Zone>?>(null, items, locale) {
    // Those of another watch do not stay
    value = if (items == null) null else withContext(Dispatchers.Default) { Zone.all(items, locale) }
}

/** [phone] is the zone of the phone */
@Composable
fun ZonesScreen(
    title: String,
    items: List<Item>?,
    selected: String?,
    enabled: Boolean,
    bottomSpace: Dp,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
    now: Long = rememberMinute(),
    phone: TimeZone = remember(now) { TimeZone.getDefault() },
) = Page {
    val locale = LocalConfiguration.current.locales[0]
    val zones by rememberZones(items, locale)
    var query by rememberSaveable { mutableStateOf("") }
    val place = rememberPlace(zones != null)
    // A search begins at its beginning, but not when one comes back to it
    var searched by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) {
        if (query != searched) place.scrollToItem(0)
        searched = query
    }
    val titles = ZoneRegion.entries.associateWith { stringResource(it.title) }
    val searching = query.isNotBlank()
    val shown = remember(zones, query, now, titles) {
        if (searching) zones?.let { Zone.find(it, query, titles, now) } else zones
    }
    val groups = remember(shown) { shown?.groupBy { it.region } }
    // Before the list is there, and when it does not have it
    val alone by produceState<Zone?>(null, selected, locale) {
        value = selected?.let { withContext(Dispatchers.Default) { Zone.of(it, it, locale) } }
    }
    val chosen = remember(selected, zones, alone) { zones?.find { it.id == selected } ?: alone?.takeIf { it.id == selected } }
    val suggested = remember(zones, selected, phone) {
        zones?.let { all -> all.find { it.id == phone.id } ?: all.find { Zone.same(it.id, phone.id) } }?.takeIf { !Zone.same(it.id, selected) }
    }
    // What is chosen already is not sent again
    val focus = LocalFocusManager.current
    val pick = { id: String ->
        focus.clearFocus()
        if (id != selected) onPick(id)
    }
    val context = LocalContext.current
    val format = remember(context, locale, now) { DateFormat.getTimeFormat(context) }
    val time = { calendar: Calendar ->
        format.timeZone = calendar.timeZone
        format.format(calendar.time)
    }

    Column(
        Modifier
            .fillMaxSize()
            .screenInsets(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            RoundButton(SyncIcons.Back, hostTexts.back, onBack, Modifier.size(56.dp))
            SearchField(query, Modifier.weight(1f)) { query = it }
        }
        LazyColumn(
            Modifier.weight(1f), place,
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomSpace),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            if (searching) {
                if (shown != null) item("found") {
                    Text(
                        if (shown.isEmpty()) stringResource(Res.string.wm_no_zone, query.trim()) else stringResource(Res.string.wm_found, shown.size),
                        Modifier
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                    )
                }
            } else item("chosen") {
                Column(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(16.dp)) {
                    Title(title)
                    if (chosen != null) ChosenZone(chosen, now, enabled, time)
                    if (suggested != null && enabled) BigButton(
                        { pick(suggested.id) }, height = 64.dp, colors = ButtonDefaults.filledTonalButtonColors(),
                        style = MaterialTheme.typography.titleMedium,
                    ) { Text(stringResource(Res.string.wm_zone_phone, suggested.city)) }
                }
            }
            if (groups == null) item("loading") { Note(stringResource(Res.string.wm_loading)) }
            else if (groups.isEmpty() && !searching) item("loading") { Note(stringResource(Res.string.wm_nothing_found)) }
            groups?.forEach { (region, its) ->
                stickyHeader("region/" + region.name) { RegionHeading(titles.getValue(region)) }
                itemsIndexed(its, { _, zone -> "zone/" + zone.id }) { index, zone ->
                    ZoneRow(entryMotion(), zone, index, its.size, zone.id == selected, enabled, now, phone, time) { pick(zone.id) }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, modifier: Modifier, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    TextField(
        query, onChange, modifier,
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = { Text(stringResource(Res.string.wm_zone_search), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(WatchIcons.Search, null) },
        trailingIcon = if (query.isEmpty()) null else {
            { IconButton({ onChange("") }) { Icon(WatchIcons.Cross, stringResource(Res.string.wm_clear)) } }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceBright, unfocusedContainerColor = colors.surfaceBright,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedLeadingIconColor = colors.onSurfaceVariant, unfocusedLeadingIconColor = colors.onSurfaceVariant,
        ),
    )
}

@Composable
private fun RegionHeading(text: String) = Text(
    text,
    Modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(start = 8.dp, top = 14.dp, end = 8.dp, bottom = 8.dp)
        .semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
)

@Composable
private fun placeText(zone: Zone, now: Long) = listOfNotNull(zone.place.ifEmpty { null }, zone.offset(now)?.let { Zone.offsetText(it) }).joinToString(", ")

/** The chosen one: what time it is on the watch with it */
@Composable
private fun ChosenZone(zone: Zone, now: Long, enabled: Boolean, time: (Calendar) -> String) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(44.dp), colors.hero, colors.onHero) {
        Fade(zone, key = { it.id }) { shown ->
            val calendar = shown.calendar(now)
            Row(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    // Told when another is chosen, and not every minute with the time
                    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
                        Text(shown.city, style = MaterialTheme.typography.headlineMedium)
                        Text(placeText(shown, now), style = MaterialTheme.typography.bodyLarge)
                    }
                    if (calendar != null) FittingText(time(calendar), MaterialTheme.typography.displayMedium)
                    if (!enabled) Text(stringResource(Res.string.wm_unavailable), style = MaterialTheme.typography.bodyMedium)
                }
                if (calendar != null) ZoneClock(calendar, Modifier.size(116.dp))
            }
        }
    }
}

/** The watch of the pictures, with the time of the zone */
@Composable
private fun ZoneClock(calendar: Calendar, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clearAndSetSemantics {}, Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(cookieShape())
                .background(colors.onHero),
        )
        Canvas(Modifier.fillMaxSize()) {
            // The drawing is 116 units wide
            val unit = size.minDimension / 116
            drawCircle(colors.hero, 40 * unit)
            drawCircle(colors.onHero, 34 * unit)
            fun hand(turn: Float, length: Float) {
                val angle = turn * 2 * Math.PI
                drawLine(
                    colors.hero, center, center + Offset((sin(angle) * length * unit).toFloat(), (-cos(angle) * length * unit).toFloat()),
                    5 * unit, StrokeCap.Round,
                )
            }
            val minute = calendar[Calendar.MINUTE]
            hand((calendar[Calendar.HOUR] + minute / 60f) / 12, 16f)
            hand(minute / 60f, 24f)
            drawCircle(colors.hero, 4 * unit)
        }
    }
}

@Composable
private fun ZoneRow(
    modifier: Modifier, zone: Zone, index: Int, count: Int, selected: Boolean, enabled: Boolean, now: Long, phone: TimeZone,
    time: (Calendar) -> String, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = rowShape(index, count)
    val content = if (selected) colors.onPrimary else colors.onSurface
    val quiet = if (selected) colors.onPrimary else colors.onSurfaceVariant
    Surface(
        modifier
            .fillMaxWidth()
            .alpha(shade(enabled))
            .clip(shape)
            .selectable(selected, enabled, Role.RadioButton, onClick = onClick),
        shape, if (selected) colors.primary else colors.surfaceBright, content,
    ) {
        Row(
            Modifier
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(zone.city, style = MaterialTheme.typography.titleMedium)
                Text(placeText(zone, now), color = quiet, style = MaterialTheme.typography.bodyMedium)
            }
            val calendar = remember(zone, now) { zone.calendar(now) }
            if (calendar != null) Column(horizontalAlignment = Alignment.End) {
                Text(time(calendar), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End, softWrap = false)
                day(calendar, now, phone)?.let { Text(stringResource(it), color = quiet, style = MaterialTheme.typography.bodyMedium) }
            }
            if (selected) Icon(WatchIcons.Check, null)
        }
    }
}

/** Whether it is another day there than on the phone */
private fun day(there: Calendar, now: Long, phone: TimeZone): StringResource? {
    val here = Calendar.getInstance(phone).apply { timeInMillis = now }
    val days = (there[Calendar.YEAR] - here[Calendar.YEAR]).takeIf { it != 0 } ?: (there[Calendar.DAY_OF_YEAR] - here[Calendar.DAY_OF_YEAR])
    return if (days > 0) Res.string.wm_tomorrow else if (days < 0) Res.string.wm_yesterday else null
}
