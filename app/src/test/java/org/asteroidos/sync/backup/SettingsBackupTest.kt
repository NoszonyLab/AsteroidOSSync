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
package org.asteroidos.sync.backup

import android.app.Application
import android.app.backup.BackupManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import org.asteroidos.sync.MainActivity
import org.asteroidos.sync.NotificationPreferences
import org.asteroidos.sync.NotificationPreferences.NotificationOption
import org.asteroidos.sync.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsBackupTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val backup = SettingsBackup(app)

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun turn(on: Boolean) = prefs(SettingsBackup.PREFS_NAME).edit().putBoolean(SettingsBackup.PREF_ENABLED, on).commit()

    /** Everything that the app keeps, and what it must not give away */
    private fun fill() {
        prefs("MainPreferences").edit().putString("defaultMacAddress", "SECRET-address").putString("defaultLocalName", "SECRET-name").commit()
        prefs("WeatherPreferences").edit().putString("owmApiKey", "SECRET-key").putFloat("latitude", 51.5f).putFloat("longitude", 17.25f)
            .putBoolean("syncWeather", false).commit()
        prefs("WatchManager").edit().putString("results", "SECRET-results").commit()
        prefs("AppPreferences").edit().putBoolean("PhoneRingModeOnConnection", true).putInt("OriginalRingMode", 1).commit()
        prefs("InternetPreference").edit().putBoolean("enabled", true).putBoolean("classic", false).putLong("meteredUsed", 123456).commit()
        prefs("MediaPreferences").edit().putString("media_controller_package", "SECRET-player").commit()
        prefs("HeartPreferences").edit().putString("last", "SECRET-heart").commit()
        prefs("TimePreference").edit().putBoolean("syncTime", false).commit()
        prefs("PhoneStatePreference").edit().putBoolean("PhoneCallNotificationForwarding", false).commit()
        NotificationPreferences.putPackageToSeen(app, "org.example.SECRET")
        NotificationPreferences.saveNotificationPreferenceForApp(app, "org.example.a", NotificationOption.NO_NOTIFICATIONS.asInt())
    }

    @Test
    fun itIsOffByDefault() = assertFalse(backup.isOn)

    @Test
    fun onlyWhatIsNamedIsCopied() {
        fill()
        turn(true)
        val all = JSONObject(backup.collect())
        assertEquals(
            setOf(
                "BackupPreferences/enabled", "TimePreference/syncTime", "AppPreferences/PhoneRingModeOnConnection",
                "PhoneStatePreference/PhoneCallNotificationForwarding", "InternetPreference/enabled", "InternetPreference/classic",
                "WeatherPreferences/syncWeather", "NotificationPreferences/notifications",
            ), all.keys().asSequence().toSet()
        )
        val text = backup.collect()
        for (secret in listOf("SECRET", "51.5", "17.25", "123456", "Original")) assertFalse(secret, text.contains(secret))
    }

    @Test
    fun settingsComeBack() {
        fill()
        turn(true)
        val text = backup.collect()
        val names = listOf("TimePreference", "AppPreferences", "PhoneStatePreference", "InternetPreference", "WeatherPreferences", "NotificationPreferences",
            "BackupPreferences", "MainPreferences")
        names.forEach { prefs(it).edit().clear().commit() }
        assertFalse(backup.isOn)
        backup.restore(text)
        assertTrue(backup.isOn)
        assertEquals(text, backup.collect())
        assertEquals(NotificationOption.NO_NOTIFICATIONS, NotificationPreferences.getNotificationPreferenceForApp(app, "org.example.a"))
        // Another phone is not paired with the watch
        assertNull(prefs("MainPreferences").getString("defaultMacAddress", null))
        assertFalse(prefs("AppPreferences").contains("OriginalRingMode"))
    }

    @Test
    fun nonsenseChangesNothing() {
        for (text in listOf("", "off", "[]", "{", "null")) backup.restore(text)
        backup.restore("""{"TimePreference/syncTime": "yes", "NotificationPreferences/notifications": 5, "MainPreferences/defaultMacAddress": "x", "a": true}""")
        assertFalse(prefs("TimePreference").contains("syncTime"))
        assertFalse(prefs("NotificationPreferences").contains("notifications"))
        assertFalse(prefs("MainPreferences").contains("defaultMacAddress"))
        for (text in listOf("", "null", "x", "[]", "{", "{\"a\":1}", "{\"a\":null}", "{\"a\":{}}")) {
            backup.restore(JSONObject().put("NotificationPreferences/notifications", text).toString())
            assertFalse(text, prefs("NotificationPreferences").contains("notifications"))
        }
    }

    @Test
    fun damagedChoicesCanStillBeRead() {
        for (text in listOf("{\"org.example.a\":\"NO_NOTIFICATIONS\"} x", "{\"org.example.a\":\"DEFAULT\",\"org.example.a\":\"NO_NOTIFICATIONS\"}")) {
            prefs("NotificationPreferences").edit().clear().commit()
            backup.restore(JSONObject().put("NotificationPreferences/notifications", text).toString())
            assertEquals(text, NotificationOption.NO_NOTIFICATIONS, NotificationPreferences.getNotificationPreferenceForApp(app, "org.example.a"))
        }
    }

    @Test
    fun offSendsNothingAndDeletes() {
        fill()
        turn(false)
        // Not known what there is, as after an installation
        for (old in listOf(null, "", "{}")) {
            assertEquals(SettingsBackup.DELETE, backup.step(old).send)
            assertEquals(SettingsBackup.OFF, backup.step(old).state)
        }
        assertNull(backup.step(SettingsBackup.OFF).send)
    }

    @Test
    fun onSendsWhatHasChanged() {
        fill()
        turn(true)
        val first = backup.step(SettingsBackup.OFF)
        assertEquals(backup.collect(), first.send)
        assertNull(backup.step(first.state).send)
        assertEquals(first.send, backup.step(null).send)
        prefs("TimePreference").edit().putBoolean("syncTime", true).commit()
        assertEquals(backup.collect(), backup.step(first.state).send)
        turn(false)
        assertEquals(SettingsBackup.DELETE, backup.step(first.state).send)
    }

    @Test
    fun theManifestAllowsOnlyTheAgent() {
        val info = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        assertEquals(SettingsBackupAgent::class.java.name, info.backupAgentName)
        assertEquals(0, info.flags and FULL_BACKUP_ONLY)
        assertEquals("unused", info.metaData.getString("com.google.android.backup.api_key"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_descriptor\""))
        assertFalse(manifest.contains("fullBackupOnly"))
    }

    /** A part without an include would mean everything */
    @Test
    fun noRuleLetsAFileThrough() {
        assertEquals(listOf("full-backup-content", "include file nothing"), rules(R.xml.backup_descriptor))
        assertEquals(
            listOf("data-extraction-rules", "cloud-backup", "include file nothing", "device-transfer", "include file nothing"),
            rules(R.xml.data_extraction_rules)
        )
        assertFalse(File(app.filesDir, "nothing").exists())
    }

    private fun rules(id: Int): List<String> = buildList {
        val parser = app.resources.getXml(id)
        while (parser.next() != XmlPullParser.END_DOCUMENT) if (parser.eventType == XmlPullParser.START_TAG)
            add(listOfNotNull(parser.name, parser.getAttributeValue(null, "domain"), parser.getAttributeValue(null, "path")).joinToString(" "))
    }

    @Test
    fun androidIsToldOfChanges() {
        SettingsBackup.watch(app)
        assertTrue(shadowOf(BackupManager(app)).isDataChanged)
        var told = 0
        val listener = SettingsBackup.listen(app) { told++ }
        prefs("WatchManager").edit().putString("results", "x").commit()
        prefs("AppPreferences").edit().putInt("OriginalRingMode", 2).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, told)
        turn(true)
        prefs("TimePreference").edit().putBoolean("syncTime", false).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, told)
        assertNotNull(listener)
    }

    private companion object {
        /** ApplicationInfo.FLAG_FULL_BACKUP_ONLY */
        const val FULL_BACKUP_ONLY = 1 shl 26
    }
}
