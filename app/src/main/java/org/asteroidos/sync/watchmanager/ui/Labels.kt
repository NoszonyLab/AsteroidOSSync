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

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.asteroidos.sync.R
import org.asteroidos.sync.watchmanager.model.Failure
import org.asteroidos.sync.watchmanager.protocol.Schema

private val pages = mapOf(
    "display" to R.string.wm_page_display,
    "nightstand" to R.string.wm_page_nightstand,
    "quickpanel" to R.string.wm_page_quickpanel,
    "sound" to R.string.wm_page_sound,
    "wallpaper" to R.string.wm_page_wallpaper,
    "launcher" to R.string.wm_page_launcher,
    "time" to R.string.wm_page_time,
    "date" to R.string.wm_page_date,
    "units" to R.string.wm_page_units,
    "language" to R.string.wm_page_language,
    "timezone" to R.string.wm_page_timezone,
    "bluetooth" to R.string.wm_page_bluetooth,
    "wifi" to R.string.wm_page_wifi,
    "usb" to R.string.wm_page_usb,
    "ssh" to R.string.wm_page_ssh,
    "power" to R.string.wm_page_power,
    "about" to R.string.wm_page_about,
)

private val toggles = mapOf(
    "lockButton" to R.string.wm_toggle_lock,
    "settingsButton" to R.string.wm_toggle_settings,
    "brightnessToggle" to R.string.wm_brightness,
    "bluetoothToggle" to R.string.wm_page_bluetooth,
    "hapticsToggle" to R.string.wm_toggle_vibration,
    "wifiToggle" to R.string.wm_page_wifi,
    "soundToggle" to R.string.wm_page_sound,
    "cinemaToggle" to R.string.wm_toggle_cinema,
    "aodToggle" to R.string.wm_aod,
    "powerOffToggle" to R.string.wm_toggle_power_off,
    "rebootToggle" to R.string.wm_toggle_reboot,
    "musicButton" to R.string.wm_toggle_music,
    "flashlightButton" to R.string.wm_toggle_flashlight,
)

private val fields = mapOf(
    "display.brightness" to R.string.wm_brightness,
    "display.auto_brightness" to R.string.wm_auto_brightness,
    "display.aod" to R.string.wm_aod,
    "display.burn_in" to R.string.wm_burn_in,
    "display.tilt_to_wake" to R.string.wm_tilt,
    "display.tap_to_wake" to R.string.wm_tap,
    "nightstand.enabled" to R.string.wm_enabled,
    "nightstand.aod" to R.string.wm_aod,
    "nightstand.brightness" to R.string.wm_brightness,
    "nightstand.delay" to R.string.wm_delay,
    "nightstand.custom_face" to R.string.wm_custom_face,
    "nightstand.face" to R.string.wm_face,
    "quickpanel.fixed" to R.string.wm_fixed_row,
    "quickpanel.slider" to R.string.wm_slider_row,
    "quickpanel.battery_bottom" to R.string.wm_battery_bottom,
    "quickpanel.battery_animation" to R.string.wm_battery_animation,
    "quickpanel.battery_colored" to R.string.wm_battery_colored,
    "quickpanel.particles" to R.string.wm_particles,
    "sound.volume" to R.string.wm_volume,
    "sound.mute" to R.string.wm_mute,
    "wallpaper.current" to R.string.wm_page_wallpaper,
    "face.current" to R.string.wm_face,
    "launcher.layout" to R.string.wm_layout,
    "time.now" to R.string.wm_time_now,
    "time.set" to R.string.wm_set_by_hand,
    "date.now" to R.string.wm_date_now,
    "date.set" to R.string.wm_set_by_hand,
    "units.h12" to R.string.wm_h12,
    "units.fahrenheit" to R.string.wm_fahrenheit,
    "language.locale" to R.string.wm_locale,
    "timezone.name" to R.string.wm_zone,
    "bluetooth.powered" to R.string.wm_page_bluetooth,
    "bluetooth.connected" to R.string.wm_connected,
    "wifi.powered" to R.string.wm_page_wifi,
    "wifi.network" to R.string.wm_network,
    "wifi.connect" to R.string.wm_connect_network,
    "wifi.disconnect" to R.string.wm_disconnect_network,
    "wifi.forget" to R.string.wm_forget_network,
    "wifi.autoconnect" to R.string.wm_autoconnect,
    "wifi.hidden" to R.string.wm_hidden_network,
    "usb.mode" to R.string.wm_usb_mode,
    "ssh.enabled" to R.string.wm_page_ssh,
    "ssh.password" to R.string.wm_ssh_login,
    "ssh.password_set" to R.string.wm_ssh_password_set,
    "ssh.set_password" to R.string.wm_ssh_set_password,
    "ssh.remove_password" to R.string.wm_ssh_remove_password,
    "ssh.add" to R.string.wm_ssh_add,
    "ssh.remove" to R.string.wm_ssh_remove,
    "ssh.hostkey" to R.string.wm_ssh_hostkey,
    "ssh.address" to R.string.wm_ssh_address,
    "ssh.sessions" to R.string.wm_ssh_sessions,
    "power.reboot" to R.string.wm_reboot,
    "power.off" to R.string.wm_power_off,
    "power.bootloader" to R.string.wm_bootloader,
    "about.os" to R.string.wm_os,
    "about.version" to R.string.wm_version,
    "about.build" to R.string.wm_build,
    "about.codename" to R.string.wm_codename,
    "about.hostname" to R.string.wm_hostname,
    "about.serial" to R.string.wm_serial,
    "about.screen" to R.string.wm_screen,
    "about.kernel" to R.string.wm_kernel,
    "about.qt" to R.string.wm_qt,
    "about.uptime" to R.string.wm_uptime,
) + toggles.mapKeys { "quickpanel.on." + it.key }

private val arguments = mapOf(
    "time.set/hour" to R.string.wm_hour,
    "time.set/minute" to R.string.wm_minute,
    "date.set/year" to R.string.wm_year,
    "date.set/month" to R.string.wm_month,
    "date.set/day" to R.string.wm_day,
    "wifi.connect/id" to R.string.wm_network,
    "wifi.connect/pass" to R.string.wm_password,
    "wifi.forget/id" to R.string.wm_network,
    "wifi.autoconnect/id" to R.string.wm_network,
    "wifi.autoconnect/on" to R.string.wm_autoconnect,
    "wifi.hidden/ssid" to R.string.wm_network_name,
    "wifi.hidden/pass" to R.string.wm_password,
    "ssh.set_password/pass" to R.string.wm_password,
    "ssh.set_password/again" to R.string.wm_password_again,
    "ssh.add/account" to R.string.wm_ssh_account,
    "ssh.add/key" to R.string.wm_ssh_key,
    "ssh.add/name" to R.string.wm_ssh_key_name,
    "ssh.remove/id" to R.string.wm_ssh_key,
)

private val options = mapOf(
    "display.burn_in/off" to R.string.wm_opt_off,
    "display.burn_in/low" to R.string.wm_opt_low,
    "display.burn_in/medium" to R.string.wm_opt_medium,
    "display.burn_in/high" to R.string.wm_opt_high,
    "quickpanel.particles/diamonds" to R.string.wm_opt_diamonds,
    "quickpanel.particles/bubbles" to R.string.wm_opt_bubbles,
    "quickpanel.particles/logos" to R.string.wm_opt_logos,
    "quickpanel.particles/flashes" to R.string.wm_opt_flashes,
    "usb.mode/charging_only" to R.string.wm_opt_charging_only,
) + toggles.flatMap { (id, label) -> listOf("quickpanel.fixed/$id" to label, "quickpanel.slider/$id" to label) }

private val questions = mapOf(
    "power.reboot" to R.string.wm_confirm_reboot,
    "power.off" to R.string.wm_confirm_power_off,
    "power.bootloader" to R.string.wm_confirm_bootloader,
    "wifi.forget" to R.string.wm_confirm_forget,
    "ssh.remove_password" to R.string.wm_confirm_ssh_remove_password,
    "ssh.remove" to R.string.wm_confirm_ssh_remove,
)

private val failures = mapOf(
    "unavailable" to R.string.wm_err_unavailable,
    "unknown_key" to R.string.wm_err_unavailable,
    "read_only" to R.string.wm_err_failed,
    "failed" to R.string.wm_err_failed,
    "bad_value" to R.string.wm_err_bad_value,
    "busy" to R.string.wm_err_busy,
    "not_found" to R.string.wm_err_not_found,
    "too_large" to R.string.wm_err_too_large,
    "no_space" to R.string.wm_err_no_space,
    "bad_checksum" to R.string.wm_err_bad_checksum,
    "bad_file" to R.string.wm_err_bad_file,
    "bad_key" to R.string.wm_err_bad_key,
    "weak_key" to R.string.wm_err_weak_key,
    "private_key" to R.string.wm_err_private_key,
    "exists" to R.string.wm_err_key_exists,
    "full" to R.string.wm_err_key_full,
    "wrong_arch" to R.string.wm_err_wrong_arch,
    "low_battery" to R.string.wm_err_low_battery,
    "missing_dependency" to R.string.wm_err_missing_dependency,
    "has_dependants" to R.string.wm_err_has_dependants,
    "not_removable" to R.string.wm_err_not_removable,
    "opkg" to R.string.wm_err_opkg,
    "interrupted" to R.string.wm_err_interrupted,
    Failure.OFFLINE to R.string.wm_err_offline,
    Failure.NO_REPLY to R.string.wm_err_no_reply,
    Failure.STALLED to R.string.wm_err_stalled,
    "read" to R.string.wm_err_read,
)

/** The label of the watch where the app does not know the key */
@Composable
private fun label(known: Int?, label: String) = if (known == null) label else stringResource(known)

val Schema.Page.title @Composable get() = label(pages[id], label)
val Schema.Field.title @Composable get() = label(fields[key], label)
/** What depends on the new value, or on another field */
@Composable
fun Schema.question(field: Schema.Field, value: Any): String? = when (field.key) {
    "ssh.enabled" ->
        if (value != true) stringResource(R.string.wm_confirm_ssh_off, field("ssh.sessions")?.value as? String ?: "?")
        // Password login comes with it
        else if (field("ssh.password")?.value != true) stringResource(R.string.wm_confirm_ssh_on)
        else if (field("ssh.password_set")?.value == true) stringResource(R.string.wm_confirm_ssh_on_login)
        else stringResource(R.string.wm_confirm_ssh_login_open)
    "ssh.password" -> stringResource(
        when {
            value != true -> R.string.wm_confirm_ssh_login_off
            field("ssh.password_set")?.value == true -> R.string.wm_confirm_ssh_login
            // Also when it is not known
            else -> R.string.wm_confirm_ssh_login_open
        },
    )
    else -> null
}

val Schema.Field.question @Composable get() = questions[key]?.let { stringResource(it) }

@Composable
fun Schema.Field.title(option: Schema.Option) = label(options["$key/${option.id}"], option.label)

@Composable
fun Schema.Field.title(argument: Schema.Argument) = label(arguments["$key/${argument.key}"], argument.label)

/** A code that the app does not know counts as failed */
fun failureText(failure: Failure): Int = failures[failure.code] ?: R.string.wm_err_other

@Composable
fun Failure.text() = stringResource(failureText(this), code)
