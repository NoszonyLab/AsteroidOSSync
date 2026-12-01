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
package org.asteroidos.desk

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.asteroidos.desk.texts.Res
import org.asteroidos.desk.texts.choose_package
import org.asteroidos.desk.texts.choose_picture
import org.asteroidos.desk.ui.Desk
import org.asteroidos.desk.ui.DeskTheme
import org.asteroidos.desk.ui.PairActions
import org.asteroidos.desk.ui.PairScreen
import org.asteroidos.sync.ui.BackKey
import org.asteroidos.sync.ui.LocalBackKey
import org.freedesktop.dbus.exceptions.DBusException
import org.jetbrains.compose.resources.getString
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

private fun directory(variable: String, fallback: String): Path {
    val base = System.getenv(variable)?.takeIf { it.startsWith("/") }?.let { Path.of(it) } ?: Path.of(System.getenv("HOME") ?: System.getProperty("user.home"), fallback)
    return base.resolve("asteroid-desk")
}

private class DeskPairing(private val pairer: Pairer) : PairActions {
    override suspend fun key(new: Boolean) = pairer.key(new)
    override suspend fun scan(address: Address) = pairer.scan(address)
    override suspend fun pair(address: Address, answered: HostKey, typed: String) = pairer.pair(address, answered, typed)
    override fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

private suspend fun choose(portal: Portal, title: String, frame: Frame): Path? = try {
    portal.openFile(title)
} catch (_: DBusException) {
    // A desktop without portals
    FileDialog(frame, title, FileDialog.LOAD).apply { isVisible = true }.files.firstOrNull()?.toPath()
}

/** Kept as long as the app runs; null when another one has it */
private fun onlyOne(file: Path) = try {
    Files.createDirectories(file.parent)
    FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock()
} catch (_: IOException) {
    null
}

private const val HIDDEN_MS = 60_000L

fun main() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val programs = SystemPrograms()
    // The keyring may ask for its password
    val keys = Keys(programs, Keyring(SystemPrograms(300)))
    val pairings = Pairings(directory("XDG_CONFIG_HOME", ".config"))
    val data = directory("XDG_DATA_HOME", ".local/share")
    val cache = directory("XDG_CACHE_HOME", ".cache")
    // Another window may be sending
    val alone = onlyOne(cache.resolve("lock"))
    val files = PickedFiles(cache).also { if (alone != null) it.clean() }
    val pairer = Pairer(programs, keys, pairings)
    val portal = Portal()
    val back = BackKey()

    application {
        var pairing by remember { mutableStateOf(pairings.load()) }
        var pairAgain by remember { mutableStateOf(false) }
        var forgetting by remember { mutableStateOf(false) }
        val window = rememberWindowState(size = DpSize(960.dp, 760.dp))
        // Also when it is paired again with the same
        var round by remember { mutableStateOf(0) }
        val watch = remember(pairing, round) { pairing?.let { Watch(scope, it, SshConnector(keys), FileResults(data.resolve("results")), files) } }
        DisposableEffect(watch) { onDispose { watch?.close() } }
        Window(
            {
                watch?.close()
                exitApplication()
            },
            window, title = "Asteroid Desk",
            onPreviewKeyEvent = {
                watch?.touch()
                false
            },
            // After a dialog that wants it
            onKeyEvent = { event ->
                event.type == KeyEventType.KeyDown && (event.key == Key.Escape || event.key == Key.DirectionLeft && event.isAltPressed) && back.pressed()
            },
        ) {
            val ui = rememberCoroutineScope()
            val system = isSystemInDarkTheme()
            val dark by produceState(system) { value = portal.prefersDark() ?: system }
            LaunchedEffect(watch) { watch?.connect() }
            LaunchedEffect(watch, window.isMinimized) {
                if (!window.isMinimized) watch?.resume() else {
                    delay(HIDDEN_MS)
                    watch?.rest()
                }
            }
            CompositionLocalProvider(LocalBackKey provides back) {
                DeskTheme(dark, Modifier.pointerInput(watch) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).also { watch?.touch() } } }) {
                    val current = watch
                    if (forgetting) return@DeskTheme
                    if (current == null || pairAgain) {
                        val old = pairing
                        PairScreen(remember(old) { DeskPairing(pairer.also { if (old != null) it.again(old) }) }, old, if (current == null) null else ({ pairAgain = false })) {
                            pairAgain = false
                            pairing = it
                            round++
                        }
                    } else Desk(
                        current, { pairAgain = true },
                        {
                            current.close()
                            forgetting = true
                            ui.launch {
                                pairer.forget(current.pairing)
                                pairing = null
                                forgetting = false
                            }
                        },
                        { ui.launch { choose(portal, getString(Res.string.choose_package), this@Window.window)?.let(current::pickPackage) } },
                        { ui.launch { choose(portal, getString(Res.string.choose_picture), this@Window.window)?.let(current::pickPicture) } },
                    )
                }
            }
        }
    }
}
