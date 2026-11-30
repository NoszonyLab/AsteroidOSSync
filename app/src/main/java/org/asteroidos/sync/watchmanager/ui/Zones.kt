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

import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.watchmanager.protocol.Item
import java.text.Collator
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/** The first part of a name, and what the list is divided by */
enum class ZoneRegion(val id: String, val title: StringResource) {
    AFRICA("Africa", Res.string.wm_region_africa),
    AMERICA("America", Res.string.wm_region_america),
    ANTARCTICA("Antarctica", Res.string.wm_region_antarctica),
    ARCTIC("Arctic", Res.string.wm_region_arctic),
    ASIA("Asia", Res.string.wm_region_asia),
    ATLANTIC("Atlantic", Res.string.wm_region_atlantic),
    AUSTRALIA("Australia", Res.string.wm_region_australia),
    EUROPE("Europe", Res.string.wm_region_europe),
    INDIAN("Indian", Res.string.wm_region_indian),
    PACIFIC("Pacific", Res.string.wm_region_pacific),

    /** Names that are no places, and those of former lists */
    OTHER("", Res.string.wm_region_other)
}

/** A zone of the watch; [zone] is null when the phone does not know it, and then only its name is shown */
class Zone private constructor(
    val id: String, val city: String, val place: String, val region: ZoneRegion, private val zone: TimeZone?, private val alias: String
) {
    private val words = folded("$city $alias $place $id")

    private fun called(city: String = this.city, place: String = this.place) = Zone(id, city, place, region, zone, alias)

    /** Minutes east of UTC at [now]; null when it is not known */
    fun offset(now: Long): Int? = zone?.let { it.getOffset(now) / 60_000 }

    /** A calendar that shows the time there */
    fun calendar(now: Long): Calendar? = zone?.let {
        Calendar.getInstance(java.util.SimpleTimeZone(it.getOffset(now), id)).apply { timeInMillis = now }
    }

    private fun has(word: String, region: String, now: Long): Boolean {
        val wanted = OFFSET.matchEntire(word) ?: return word in words || word in region
        val (name, sign, hours, minutes) = wanted.destructured
        // A name such as "Etc/GMT-1", whose sign means the opposite
        if (name.isNotEmpty() && word in words) return true
        val offset = offset(now) ?: return false
        if (hours.isEmpty()) return true
        return abs(offset) / 60 == hours.toInt() && (offset == 0 || (offset < 0) == (sign == "-")) &&
                "%02d".format(Locale.ROOT, abs(offset) % 60).startsWith(minutes)
    }

    companion object {
        /** Also one that is still being typed */
        private val OFFSET = Regex("(utc|gmt)?([+-])([0-9]{0,2}):?([0-9]{0,2})")
        private val GAP = Regex("(utc|gmt) +([+-])")

        /** The zone of one name, as it is called in [locale] */
        fun of(id: String, label: String, locale: Locale): Zone = of(id, label, TimeZoneNames.getInstance(locale), locale)

        private fun of(id: String, label: String, names: TimeZoneNames, locale: Locale): Zone {
            val region = ZoneRegion.entries.find { it != ZoneRegion.OTHER && id.startsWith(it.id + "/") } ?: ZoneRegion.OTHER
            val zone = TimeZone.getTimeZone(id).takeIf { it.id != TimeZone.UNKNOWN_ZONE_ID }
            val raw = label.substringAfterLast('/').replace('_', ' ').ifEmpty { id }
            val city = if (zone == null || region == ZoneRegion.OTHER) null else names.getExemplarLocationName(id)
            // Not every newer name has been translated
            val alias = if (zone == null) null else names.getExemplarLocationName(canonical(id))
            return Zone(id, city ?: raw, country(id, zone, locale) ?: id.substringBeforeLast('/', "").replace('_', ' '), region, zone, alias.orEmpty())
        }

        private fun country(id: String, zone: TimeZone?, locale: Locale): String? = try {
            // "001" is the world
            if (zone == null) null else TimeZone.getRegion(id).takeIf { it.length == 2 }?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(locale) }
        } catch (_: IllegalArgumentException) {
            null
        }

        /** In the order of the list. Of two that are called the same, each keeps its own name. */
        fun all(items: List<Item>, locale: Locale): List<Zone> {
            val names = TimeZoneNames.getInstance(locale)
            val zones = items.map { it.label to of(it.id, it.label, names, locale) }
            val cities = zones.groupingBy { (_, zone) -> zone.region to zone.city }.eachCount()
            val own = zones.map { (label, zone) ->
                if (cities[zone.region to zone.city] == 1) zone
                else zone.called(city = label.substringAfterLast('/').replace('_', ' ').ifEmpty { zone.id })
            }
            val same = own.groupingBy { Triple(it.region, it.city, it.place) }.eachCount()
            val order = Collator.getInstance(locale)
            return own.map { if (same[Triple(it.region, it.city, it.place)] == 1) it else it.called(place = "${it.place}, ${it.id}") }
                .sortedWith(compareBy<Zone> { it.region }.then { a, b -> order.compare(a.city, b.city) }.thenBy { it.id })
        }

        /** Whether two names mean the same zone, as "Europe/Kyiv" and "Europe/Kiev" do */
        fun same(a: String?, b: String?): Boolean = a != null && b != null && (a == b || canonical(a) == canonical(b))

        private fun canonical(id: String): String = TimeZone.getCanonicalID(id) ?: id

        /** Those that have every word of [query] in a name or as the offset; [titles] is how the regions are called here */
        fun find(zones: List<Zone>, query: String, titles: Map<ZoneRegion, String>, now: Long): List<Zone> {
            val query = folded(query).replace(GAP, "$1$2").split(' ').filter { it.isNotEmpty() }
            val regions = titles.mapValues { folded(it.value) }
            return zones.filter { zone -> query.all { zone.has(it, regions[zone.region].orEmpty(), now) } }
        }

        fun offsetText(minutes: Int): String {
            if (minutes == 0) return "UTC"
            val sign = if (minutes < 0) '\u2212' else '+'
            val rest = abs(minutes) % 60
            return "UTC$sign${abs(minutes) / 60}" + if (rest == 0) "" else ":%02d".format(Locale.ROOT, rest)
        }

        private val marks = Regex("\\p{M}+")

        /** For comparing: without case, accents and signs that look the same */
        fun folded(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)
            .replace('\u0142', 'l').replace('\u0131', 'i').replace('\u2019', '\'').replace('\u2212', '-').replace('_', ' ').replace('/', ' ')
    }
}
