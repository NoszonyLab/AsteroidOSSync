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

import org.asteroidos.sync.watchmanager.protocol.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZonesTest {
    private val polish = Locale.forLanguageTag("pl")
    private val titles = ZoneRegion.entries.associateWith { it.name.lowercase() }

    private fun zones(vararg ids: String, locale: Locale = Locale.ENGLISH) = Zone.all(ids.map { Item(it, it) }, locale)

    private fun found(query: String, vararg ids: String, locale: Locale = Locale.ENGLISH) =
        Zone.find(zones(*ids, locale = locale), query, titles, SAMPLE_NOW).map { it.id }

    @Test
    fun namesComeFromThePhone() {
        val warsaw = zones("Europe/Warsaw", locale = polish).single()
        assertEquals("Warszawa", warsaw.city)
        assertEquals("Polska", warsaw.place)
        assertEquals(60, warsaw.offset(SAMPLE_NOW))
        // In summer
        assertEquals(120, warsaw.offset(SAMPLE_NOW - 150L * 24 * 3600 * 1000))
    }

    @Test
    fun whatThePhoneDoesNotKnowIsThereToo() {
        val zone = zones("Mars/Olympus_Mons", "Europe/Nowhere").associateBy { it.id }
        val mars = zone.getValue("Mars/Olympus_Mons")
        assertEquals("Olympus Mons", mars.city)
        assertEquals("Mars", mars.place)
        assertEquals(ZoneRegion.OTHER, mars.region)
        assertNull(mars.offset(SAMPLE_NOW))
        assertNull(mars.calendar(SAMPLE_NOW))
        assertEquals(ZoneRegion.EUROPE, zone.getValue("Europe/Nowhere").region)
        assertEquals(listOf("Mars/Olympus_Mons"), found("olympus", "Mars/Olympus_Mons", "Europe/Warsaw"))
        assertEquals(emptyList<String>(), found("+0", "Mars/Olympus_Mons"))
    }

    /** Also odd names; a list with two equal keys would end the app */
    @Test
    fun everyZoneIsThereOnce() {
        val ids = TimeZone.getAvailableIDs().toList() + listOf("", "/", "a/", "/b", "Europe/")
        for (locale in listOf(Locale.ENGLISH, polish, Locale.forLanguageTag("ar"))) {
            val zones = Zone.all(ids.distinct().map { Item(it, it) }, locale)
            assertEquals(ids.distinct().sorted(), zones.map { it.id }.sorted())
            assertTrue(zones.all { it.id.isEmpty() || it.city.isNotEmpty() })
            // Nothing is called the same in the same place
            val twice = zones.filter { it.region != ZoneRegion.OTHER }.groupBy { Triple(it.region, it.city, it.place) }.filter { it.value.size > 1 }
            assertEquals(emptyMap<Any, Any>(), twice)
        }
    }

    @Test
    fun equalCitiesKeepTheirOwnNames() =
        assertEquals(setOf("Calcutta", "Kolkata"), zones("Asia/Calcutta", "Asia/Kolkata").map { it.city }.toSet())

    @Test
    fun searchFindsCitiesCountriesAndRegions() {
        val ids = arrayOf("Europe/Warsaw", "Europe/Berlin", "America/New_York", "Asia/Kolkata", "America/Sao_Paulo")
        assertEquals(listOf("Europe/Warsaw"), found("wars", *ids))
        assertEquals(listOf("Europe/Warsaw"), found("POL", *ids))
        assertEquals(listOf("America/New_York"), found(" new  york ", *ids))
        assertEquals(listOf("America/Sao_Paulo"), found("são", *ids))
        assertEquals(listOf("America/Sao_Paulo"), found("sao brazil", *ids))
        assertEquals(listOf("Europe/Berlin", "Europe/Warsaw"), found("europe", *ids).sorted())
        assertEquals(emptyList<String>(), found("atlantis", *ids))
        // In the language of the phone, without its accents, and still by the name of the watch
        assertEquals(listOf("Europe/Warsaw"), found("warszawa", *ids, locale = polish))
        assertEquals(listOf("Europe/Warsaw"), found("Warsaw", *ids, locale = polish))
        assertEquals(listOf("America/New_York"), found("stany zjednoczone", *ids, locale = polish))
    }

    /** Of two names of one place, as every list has some */
    @Test
    fun equalPlacesKeepTheirCountry() {
        val ids = arrayOf("America/Buenos_Aires", "America/Argentina/Buenos_Aires", "US/Central", "Canada/Central")
        val zones = zones(*ids, locale = polish).associateBy { it.id }
        assertEquals("Argentyna, America/Buenos_Aires", zones.getValue("America/Buenos_Aires").place)
        assertEquals(listOf(ids[1], ids[0]), found("argentyna", *ids, locale = polish))
        // The same word, but not the same place
        assertEquals("Stany Zjednoczone", zones.getValue("US/Central").place)
    }

    @Test
    fun translatedNamesOfOlderIdsAreFound() {
        assertEquals(listOf("Europe/Kyiv"), found("kijow", "Europe/Kyiv", locale = polish))
        assertEquals(listOf("Asia/Kolkata"), found("kalkuta", "Asia/Kolkata", locale = polish))
    }

    @Test
    fun signsThatLookTheSameAreTheSame() {
        assertEquals(listOf("America/St_Johns"), found("st. john's", "America/St_Johns"))
        assertEquals(listOf("Asia/Baghdad"), found("\u0131rak", "Asia/Baghdad", locale = Locale.forLanguageTag("tr")))
    }

    @Test
    fun offsetsAreFoundHoweverTheyAreWritten() {
        val ids = arrayOf("Europe/Warsaw", "Asia/Kolkata", "America/New_York")
        for (query in listOf("UTC +1", "utc+01", "+01:00", "+1:", "+1:0", "gmt +1")) assertEquals(query, listOf("Europe/Warsaw"), found(query, *ids))
        for (query in listOf("+05:30", "+5:3", "+5:", "+05")) assertEquals(query, listOf("Asia/Kolkata"), found(query, *ids))
        for (query in listOf("+", "-", "utc+")) assertEquals(query, 3, found(query, *ids).size)
        assertEquals(emptyList<String>(), found("+1:30", *ids))
        // Other digits are no reason to end
        for (query in listOf("+\u0661", "+\uD83A\uDD51", "+\uD835\uDFD3")) assertEquals(query, emptyList<String>(), found(query, *ids))
        assertEquals(listOf("Etc/GMT-1"), found("Etc/GMT-1", "Etc/GMT-1", "Etc/UTC"))
    }

    @Test
    fun searchFindsOffsets() {
        val ids = arrayOf("Europe/Warsaw", "Asia/Kolkata", "America/New_York", "Pacific/Auckland", "Etc/UTC", "Etc/GMT+1", "Asia/Tashkent")
        assertEquals(listOf("Europe/Warsaw"), found("+1", *ids))
        assertEquals(listOf("Europe/Warsaw"), found("UTC+1", *ids))
        assertEquals(listOf("Asia/Kolkata", "Asia/Tashkent"), found("+5", *ids).sorted())
        assertEquals(listOf("Asia/Kolkata"), found("utc+5:30", *ids))
        assertEquals(listOf("America/New_York"), found("-5", *ids))
        assertEquals(listOf("America/New_York"), found("\u22125", *ids))
        assertEquals(listOf("Pacific/Auckland"), found("+13", *ids))
        assertEquals(listOf("Etc/UTC"), found("+0", *ids))
    }

    @Test
    fun offsets() {
        assertEquals("UTC", Zone.offsetText(0))
        assertEquals("UTC+1", Zone.offsetText(60))
        assertEquals("UTC+5:45", Zone.offsetText(345))
        assertEquals("UTC\u22123:30", Zone.offsetText(-210))
    }

    @Test
    fun oldAndNewNamesAreTheSame() {
        assertTrue(Zone.same("Asia/Calcutta", "Asia/Kolkata"))
        assertFalse(Zone.same("Europe/Warsaw", "Europe/Berlin"))
        assertFalse(Zone.same(null, "Europe/Berlin"))
        assertTrue(Zone.same("Mars/Olympus", "Mars/Olympus"))
    }
}
