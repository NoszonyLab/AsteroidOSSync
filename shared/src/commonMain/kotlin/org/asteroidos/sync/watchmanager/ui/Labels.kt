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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.hostTexts
import org.asteroidos.sync.watchmanager.model.Failure
import org.asteroidos.sync.watchmanager.protocol.Schema

private val pages = mapOf(
    "display" to Res.string.wm_page_display,
    "nightstand" to Res.string.wm_page_nightstand,
    "quickpanel" to Res.string.wm_page_quickpanel,
    "sound" to Res.string.wm_page_sound,
    "wallpaper" to Res.string.wm_page_wallpaper,
    "launcher" to Res.string.wm_page_launcher,
    "time" to Res.string.wm_page_time,
    "date" to Res.string.wm_page_date,
    "units" to Res.string.wm_page_units,
    "language" to Res.string.wm_page_language,
    "timezone" to Res.string.wm_page_timezone,
    "bluetooth" to Res.string.wm_page_bluetooth,
    "wifi" to Res.string.wm_page_wifi,
    "usb" to Res.string.wm_page_usb,
    "ssh" to Res.string.wm_page_ssh,
    "power" to Res.string.wm_page_power,
    "about" to Res.string.wm_page_about,
)

private val toggles = mapOf(
    "lockButton" to Res.string.wm_toggle_lock,
    "settingsButton" to Res.string.wm_toggle_settings,
    "brightnessToggle" to Res.string.wm_brightness,
    "bluetoothToggle" to Res.string.wm_page_bluetooth,
    "hapticsToggle" to Res.string.wm_toggle_vibration,
    "wifiToggle" to Res.string.wm_page_wifi,
    "soundToggle" to Res.string.wm_page_sound,
    "cinemaToggle" to Res.string.wm_toggle_cinema,
    "aodToggle" to Res.string.wm_aod,
    "powerOffToggle" to Res.string.wm_toggle_power_off,
    "rebootToggle" to Res.string.wm_toggle_reboot,
    "musicButton" to Res.string.wm_toggle_music,
    "flashlightButton" to Res.string.wm_toggle_flashlight,
)

private val fields = mapOf(
    "display.brightness" to Res.string.wm_brightness,
    "display.auto_brightness" to Res.string.wm_auto_brightness,
    "display.aod" to Res.string.wm_aod,
    "display.burn_in" to Res.string.wm_burn_in,
    "display.tilt_to_wake" to Res.string.wm_tilt,
    "display.tap_to_wake" to Res.string.wm_tap,
    "nightstand.enabled" to Res.string.wm_enabled,
    "nightstand.aod" to Res.string.wm_aod,
    "nightstand.brightness" to Res.string.wm_brightness,
    "nightstand.delay" to Res.string.wm_delay,
    "nightstand.custom_face" to Res.string.wm_custom_face,
    "nightstand.face" to Res.string.wm_face,
    "quickpanel.fixed" to Res.string.wm_fixed_row,
    "quickpanel.slider" to Res.string.wm_slider_row,
    "quickpanel.battery_bottom" to Res.string.wm_battery_bottom,
    "quickpanel.battery_animation" to Res.string.wm_battery_animation,
    "quickpanel.battery_colored" to Res.string.wm_battery_colored,
    "quickpanel.particles" to Res.string.wm_particles,
    "sound.volume" to Res.string.wm_volume,
    "sound.mute" to Res.string.wm_mute,
    "wallpaper.current" to Res.string.wm_page_wallpaper,
    "face.current" to Res.string.wm_face,
    "launcher.layout" to Res.string.wm_layout,
    "time.now" to Res.string.wm_time_now,
    "time.set" to Res.string.wm_set_by_hand,
    "date.now" to Res.string.wm_date_now,
    "date.set" to Res.string.wm_set_by_hand,
    "units.h12" to Res.string.wm_h12,
    "units.fahrenheit" to Res.string.wm_fahrenheit,
    "language.locale" to Res.string.wm_locale,
    "timezone.name" to Res.string.wm_zone,
    "bluetooth.powered" to Res.string.wm_page_bluetooth,
    "bluetooth.connected" to Res.string.wm_connected,
    "wifi.powered" to Res.string.wm_page_wifi,
    "wifi.network" to Res.string.wm_network,
    "wifi.connect" to Res.string.wm_connect_network,
    "wifi.disconnect" to Res.string.wm_disconnect_network,
    "wifi.forget" to Res.string.wm_forget_network,
    "wifi.autoconnect" to Res.string.wm_autoconnect,
    "wifi.hidden" to Res.string.wm_hidden_network,
    "usb.mode" to Res.string.wm_usb_mode,
    "ssh.enabled" to Res.string.wm_page_ssh,
    "ssh.password" to Res.string.wm_ssh_login,
    "ssh.password_set" to Res.string.wm_ssh_password_set,
    "ssh.set_password" to Res.string.wm_ssh_set_password,
    "ssh.remove_password" to Res.string.wm_ssh_remove_password,
    "ssh.add" to Res.string.wm_ssh_add,
    "ssh.remove" to Res.string.wm_ssh_remove,
    "ssh.hostkey" to Res.string.wm_ssh_hostkey,
    "ssh.address" to Res.string.wm_ssh_address,
    "ssh.sessions" to Res.string.wm_ssh_sessions,
    "power.reboot" to Res.string.wm_reboot,
    "power.off" to Res.string.wm_power_off,
    "power.bootloader" to Res.string.wm_bootloader,
    "about.os" to Res.string.wm_os,
    "about.version" to Res.string.wm_version,
    "about.build" to Res.string.wm_build,
    "about.codename" to Res.string.wm_codename,
    "about.hostname" to Res.string.wm_hostname,
    "about.serial" to Res.string.wm_serial,
    "about.screen" to Res.string.wm_screen,
    "about.kernel" to Res.string.wm_kernel,
    "about.qt" to Res.string.wm_qt,
    "about.uptime" to Res.string.wm_uptime,
) + toggles.mapKeys { "quickpanel.on." + it.key }

private val arguments = mapOf(
    "time.set/hour" to Res.string.wm_hour,
    "time.set/minute" to Res.string.wm_minute,
    "date.set/year" to Res.string.wm_year,
    "date.set/month" to Res.string.wm_month,
    "date.set/day" to Res.string.wm_day,
    "wifi.connect/id" to Res.string.wm_network,
    "wifi.connect/pass" to Res.string.wm_password,
    "wifi.forget/id" to Res.string.wm_network,
    "wifi.autoconnect/id" to Res.string.wm_network,
    "wifi.autoconnect/on" to Res.string.wm_autoconnect,
    "wifi.hidden/ssid" to Res.string.wm_network_name,
    "wifi.hidden/pass" to Res.string.wm_password,
    "ssh.set_password/pass" to Res.string.wm_password,
    "ssh.set_password/again" to Res.string.wm_password_again,
    "ssh.add/account" to Res.string.wm_ssh_account,
    "ssh.add/key" to Res.string.wm_ssh_key,
    "ssh.add/name" to Res.string.wm_ssh_key_name,
    "ssh.remove/id" to Res.string.wm_ssh_key,
)

private val options = mapOf(
    "display.burn_in/off" to Res.string.wm_opt_off,
    "display.burn_in/low" to Res.string.wm_opt_low,
    "display.burn_in/medium" to Res.string.wm_opt_medium,
    "display.burn_in/high" to Res.string.wm_opt_high,
    "quickpanel.particles/diamonds" to Res.string.wm_opt_diamonds,
    "quickpanel.particles/bubbles" to Res.string.wm_opt_bubbles,
    "quickpanel.particles/logos" to Res.string.wm_opt_logos,
    "quickpanel.particles/flashes" to Res.string.wm_opt_flashes,
    "usb.mode/charging_only" to Res.string.wm_opt_charging_only,
) + toggles.flatMap { (id, label) -> listOf("quickpanel.fixed/$id" to label, "quickpanel.slider/$id" to label) }

private val questions = mapOf(
    "power.reboot" to Res.string.wm_confirm_reboot,
    "power.off" to Res.string.wm_confirm_power_off,
    "power.bootloader" to Res.string.wm_confirm_bootloader,
    "wifi.forget" to Res.string.wm_confirm_forget,
    "ssh.remove_password" to Res.string.wm_confirm_ssh_remove_password,
    "ssh.remove" to Res.string.wm_confirm_ssh_remove,
)

private val failures = mapOf(
    "unavailable" to Res.string.wm_err_unavailable,
    "unknown_key" to Res.string.wm_err_unavailable,
    "read_only" to Res.string.wm_err_failed,
    "failed" to Res.string.wm_err_failed,
    "bad_value" to Res.string.wm_err_bad_value,
    "busy" to Res.string.wm_err_busy,
    "not_found" to Res.string.wm_err_not_found,
    "too_large" to Res.string.wm_err_too_large,
    "no_space" to Res.string.wm_err_no_space,
    "bad_checksum" to Res.string.wm_err_bad_checksum,
    "bad_file" to Res.string.wm_err_bad_file,
    "bad_key" to Res.string.wm_err_bad_key,
    "weak_key" to Res.string.wm_err_weak_key,
    "private_key" to Res.string.wm_err_private_key,
    "exists" to Res.string.wm_err_key_exists,
    "full" to Res.string.wm_err_key_full,
    "wrong_arch" to Res.string.wm_err_wrong_arch,
    "low_battery" to Res.string.wm_err_low_battery,
    "missing_dependency" to Res.string.wm_err_missing_dependency,
    "has_dependants" to Res.string.wm_err_has_dependants,
    "not_removable" to Res.string.wm_err_not_removable,
    "opkg" to Res.string.wm_err_opkg,
    "interrupted" to Res.string.wm_err_interrupted,
    Failure.OFFLINE to Res.string.wm_err_offline,
    Failure.NO_REPLY to Res.string.wm_err_no_reply,
    Failure.STALLED to Res.string.wm_err_stalled,
    "read" to Res.string.wm_err_read,
)

/** The label of the watch where the app does not know the key */
@Composable
private fun label(known: StringResource?, label: String) = if (known == null) label else stringResource(known)

val Schema.Page.title @Composable get() = label(pages[id], label)
val Schema.Field.title @Composable get() = label(fields[key], label)
/** What depends on the new value, or on another field */
@Composable
fun Schema.question(field: Schema.Field, value: Any): String? = when (field.key) {
    "ssh.enabled" ->
        if (value != true) stringResource(Res.string.wm_confirm_ssh_off, field("ssh.sessions")?.value as? String ?: "?")
        // Password login comes with it
        else if (field("ssh.password")?.value != true) stringResource(Res.string.wm_confirm_ssh_on)
        else if (field("ssh.password_set")?.value == true) stringResource(Res.string.wm_confirm_ssh_on_login)
        else stringResource(Res.string.wm_confirm_ssh_login_open)
    "ssh.password" -> stringResource(
        when {
            value != true -> Res.string.wm_confirm_ssh_login_off
            field("ssh.password_set")?.value == true -> Res.string.wm_confirm_ssh_login
            // Also when it is not known
            else -> Res.string.wm_confirm_ssh_login_open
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
fun failureText(failure: Failure): StringResource = failures[failure.code] ?: Res.string.wm_err_other

@Composable
fun Failure.text() = stringResource(failureText(this), code)
