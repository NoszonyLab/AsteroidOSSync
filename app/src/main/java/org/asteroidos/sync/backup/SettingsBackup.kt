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

import android.app.backup.BackupManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.asteroidos.sync.connectivity.InternetService
import org.asteroidos.sync.connectivity.SilentModeService
import org.asteroidos.sync.connectivity.TimeService
import org.asteroidos.sync.connectivity.WeatherService
import org.asteroidos.sync.internet.RfcommPath
import org.asteroidos.sync.services.PhoneStateReceiver
import org.json.JSONException
import org.json.JSONObject

/**
 * What Android may copy to the user's account and to a new phone, when the user wants that. Only what is
 * named here: not the watch, places, keys, or anything that is measured.
 */
class SettingsBackup(private val context: Context) {
    private class Setting(val file: String, val key: String, val isChoices: Boolean = false)

    private fun prefs(file: String) = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    val isOn get() = prefs(PREFS_NAME).getBoolean(PREF_ENABLED, PREF_ENABLED_DEFAULT)

    /** The settings that were changed by the user, always in the same order */
    fun collect(): String {
        val all = JSONObject()
        SETTINGS.forEach { setting ->
            val value = prefs(setting.file).all[setting.key]
            if (setting.fits(value)) all.put(setting.name, value)
        }
        return all.toString()
    }

    /** Takes over what is known and of the right type, and leaves the rest alone */
    fun restore(text: String) {
        val all = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return
        }
        SETTINGS.forEach { setting ->
            val value = all.opt(setting.name)
            if (setting.fits(value)) prefs(setting.file).edit(commit = true) {
                if (value is Boolean) putBoolean(setting.key, value)
                // Written anew, as the reader of the choices is stricter than JSONObject
                else putString(setting.key, JSONObject(value as String).toString())
            }
        }
    }

    private val Setting.name get() = "$file/$key"

    private fun Setting.fits(value: Any?) = if (isChoices) value is String && areChoices(value) else value is Boolean

    /** What cannot be read would end the app with every notification */
    private fun areChoices(text: String) = try {
        val choices = JSONObject(text)
        choices.keys().asSequence().all { choices.get(it) is String }
    } catch (_: JSONException) {
        false
    }

    /** What to do about a copy that is as [old] says, null when that is not known; and what it is after that */
    fun step(old: String?): Step {
        val now = if (isOn) collect() else OFF
        return Step(now, if (now == old) null else if (now == OFF) DELETE else now)
    }

    /** [send] is null for nothing, [DELETE], or the new copy */
    class Step(val state: String, val send: String?)

    companion object {
        const val OFF = "off"
        const val DELETE = ""
        const val PREFS_NAME = "BackupPreferences"
        const val PREF_ENABLED = "enabled"
        const val PREF_ENABLED_DEFAULT = false

        private val SETTINGS = listOf(
            Setting(PREFS_NAME, PREF_ENABLED),
            Setting(TimeService.PREFS_NAME, TimeService.PREFS_SYNC_TIME),
            Setting(SilentModeService.PREFS_NAME, SilentModeService.PREF_RINGER),
            Setting(PhoneStateReceiver.PREFS_NAME, PhoneStateReceiver.PREF_SEND_CALL_STATE),
            Setting(InternetService.PREFS_NAME, InternetService.PREF_ENABLED),
            Setting(InternetService.PREFS_NAME, RfcommPath.PREF_FAST),
            Setting(WeatherService.PREFS_NAME, WeatherService.PREFS_SYNC_WEATHER),
            // The choices only. The list of all the apps that have notified is nobody else's business.
            Setting("NotificationPreferences", "notifications", isChoices = true),
        )

        /** Kept, as SharedPreferences forget a listener that nobody else has */
        private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

        /** Tells Android when there is something to copy or, when switched off, to delete */
        @JvmStatic
        fun watch(context: Context) {
            if (listener != null) return
            val manager = BackupManager(context.applicationContext)
            listener = listen(context.applicationContext, manager::dataChanged)
            // Something can have changed while nobody listened
            manager.dataChanged()
        }

        internal fun listen(context: Context, changed: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || SETTINGS.any { it.key == key }) changed()
            }
            SETTINGS.map { it.file }.distinct()
                .forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener) }
            return listener
        }
    }
}
