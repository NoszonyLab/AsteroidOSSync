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

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import org.asteroidos.desk.texts.*
import org.asteroidos.desk.ui.DeskFrame
import org.asteroidos.desk.ui.DeskTheme
import org.asteroidos.desk.ui.Overview
import org.asteroidos.desk.ui.OverviewActions
import org.asteroidos.desk.ui.PairActions
import org.asteroidos.desk.ui.PairScreen
import org.asteroidos.desk.ui.Section
import org.asteroidos.desk.ui.needsPairing
import org.asteroidos.desk.ui.title
import org.asteroidos.sync.watchmanager.ui.AppsActions
import org.asteroidos.sync.watchmanager.ui.AppsScreen
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.protocol.WatchPackage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale

class ScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(resource: StringResource) = kotlinx.coroutines.runBlocking { getString(resource) }

    private class Actions : PairActions {
        var keyFails = false
        var scan: suspend (Address) -> HostKey = { HostKey.of(KEY)!! }
        var copied: String? = null
        var paired: Pairing? = null
        var keyMissing = false
        override suspend fun key(new: Boolean) = if (keyFails) throw java.io.IOException() else if (keyMissing && !new) throw Keys.NoKeyException() else "$KEY me@here"
        override suspend fun scan(address: Address) = this.scan.invoke(address)
        override suspend fun pair(address: Address, answered: HostKey, typed: String) =
            if (answered.isTyped(typed)) Pairing("00000000-0000-0000-0000-00000000000a", address, answered).also { paired = it } else null

        override fun copy(text: String) {
            copied = text
        }
    }

    private fun show(actions: Actions, old: Pairing? = null, onPaired: (Pairing) -> Unit = {}) =
        compose.setContent { DeskTheme(false) { PairScreen(actions, old, null, onPaired) } }

    private fun address() = compose.onNode(hasSetTextAction() and hasText(text(Res.string.address)))
    private fun fingerprint() = compose.onNode(hasSetTextAction() and hasText(text(Res.string.pair_fingerprint_label)))
    private fun pair() = compose.onNodeWithText(text(Res.string.pair))

    @Test
    fun pairingNeedsAllThree() {
        val actions = Actions()
        var done: Pairing? = null
        show(actions) { done = it }
        pair().assertIsNotEnabled()
        address().performTextReplacement("watch.lan")
        pair().assertIsNotEnabled()
        fingerprint().performTextReplacement(FINGERPRINT.take(7 + 11))
        pair().assertIsNotEnabled()
        fingerprint().performTextReplacement(FINGERPRINT.take(7 + 12))
        pair().assertIsEnabled()
        address().performTextReplacement("-oProxyCommand=id")
        pair().assertIsNotEnabled()
        address().performTextReplacement("watch.lan:2222")
        pair().performClick()
        compose.waitUntil { done != null }
        assertEquals(Address("watch.lan", 2222), done!!.address)
        compose.onNodeWithText(text(Res.string.copy)).performClick()
        assertEquals("$KEY me@here", actions.copied)
    }

    /** What answered is nowhere to be seen, so that nobody copies it into the field */
    @Test
    fun anotherKeyIsNotTakenAndNotShown() {
        val actions = Actions()
        show(actions)
        address().performTextReplacement("watch.lan")
        fingerprint().performTextReplacement("A".repeat(20))
        pair().performClick()
        compose.onNodeWithText(text(Res.string.pair_differs)).assertExists()
        assertEquals(null, actions.paired)
        compose.onNode(hasText("DiY3wvvV6TuJ", substring = true)).assertDoesNotExist()
        fingerprint().performTextReplacement("A".repeat(21))
        compose.onNodeWithText(text(Res.string.pair_differs)).assertDoesNotExist()
    }

    @Test
    fun troubleIsSaid() {
        val waiting = CompletableDeferred<Unit>()
        val actions = Actions().apply {
            scan = {
                waiting.await()
                throw TroubleException(Trouble.REFUSED)
            }
        }
        show(actions)
        address().performTextReplacement("watch.lan")
        fingerprint().performTextReplacement(FINGERPRINT)
        pair().performClick()
        compose.onNodeWithText(text(Res.string.pairing)).assertIsNotEnabled()
        // A field that is off has no action
        address().assertDoesNotExist()
        waiting.complete(Unit)
        val said = hasText(text(Res.string.trouble_refused), substring = true)
        compose.waitUntil { compose.onAllNodes(said).fetchSemanticsNodes().isNotEmpty() }
        address().assertExists()
        pair().assertIsEnabled()
    }

    @Test
    fun withoutAKeyringThereIsNoPairing() {
        show(Actions().apply { keyFails = true })
        address().performTextReplacement("watch.lan")
        fingerprint().performTextReplacement(FINGERPRINT)
        compose.onNodeWithText(text(Res.string.pair_key_failed)).assertExists()
        pair().assertIsNotEnabled()
    }

    /** A locked keyring looks like one without the key: a new one is made only when the user says so */
    @Test
    fun aNewKeyIsMadeWhenItIsWanted() {
        val actions = Actions().apply { keyMissing = true }
        show(actions, Pairing("00000000-0000-0000-0000-00000000000a", Address("watch.lan"), HostKey.of(KEY)!!))
        compose.onNodeWithText(text(Res.string.pair_key_missing)).assertExists()
        compose.onNodeWithText(text(Res.string.try_again)).performClick()
        compose.onNodeWithText(text(Res.string.pair_key_missing)).assertExists()
        compose.onNodeWithText(text(Res.string.pair_key_new)).performClick()
        compose.onNodeWithText(text(Res.string.pair_key_missing)).assertDoesNotExist()
        compose.onNodeWithText("$KEY me@here").assertExists()
    }

    /** Behind another host key there is no way to connect, only to pair again */
    @Test
    fun anotherHostKeyIsAStop() {
        var connected = 0
        var again = 0
        compose.setContent {
            DeskTheme(false) { Overview(Connection.Off(Trouble.HOST_KEY), "watch.lan", emptyList(), null, OverviewActions({ connected++ }, pairAgain = { again++ })) }
        }
        compose.onNodeWithText(text(Res.string.connect)).assertDoesNotExist()
        compose.onNodeWithText(text(Res.string.pair_again)).performClick()
        assertEquals(1, again)
        assertTrue(Trouble.HOST_KEY.needsPairing)
    }

    @Test
    fun everyTroubleHasItsText() = assertEquals(Trouble.entries.size, Trouble.entries.map { text(it.title) }.toSet().size)

    /** Drawn into build/pictures, to look at */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun pictures() {
        val directory = File("build/pictures").apply { mkdirs() }
        val locale = Locale.getDefault()
        val packages = listOf(WatchPackage("asteroid-ride", "0.1.0", "Ride", "ios-bicycle", 912345, true), WatchPackage("asteroid-jukebox", "0.3.0", "Jukebox", null, 1234567, true))
        val about = listOf("Operating system" to "AsteroidOS", "Kernel version" to "4.19")
        try {
            for (language in listOf("en", "pl")) for (dark in listOf(false, true)) {
                Locale.setDefault(Locale.forLanguageTag(language))
                val screens = mapOf<String, @androidx.compose.runtime.Composable () -> Unit>(
                    "pair" to { PairScreen(Actions(), null, null) {} },
                    "apps" to { DeskFrame(Section.entries, Section.APPS, {}) { AppsScreen(packages, PackageState.Idle, AppsActions(), 16.dp) } },
                ) + listOf(Connection.On, Connection.Connecting(Trouble.UNREACHABLE)).associate { state ->
                    val screen: @androidx.compose.runtime.Composable () -> Unit = {
                        DeskFrame(if (state == Connection.On) Section.entries else listOf(Section.WATCH), Section.WATCH, {}) { Overview(state, "watch.lan", about, 143_000_000, OverviewActions()) }
                    }
                    "overview-${state::class.simpleName}" to screen
                } + Trouble.entries.associate { trouble ->
                    val screen: @androidx.compose.runtime.Composable () -> Unit = {
                        DeskFrame(listOf(Section.WATCH), Section.WATCH, {}) { Overview(Connection.Off(trouble), "watch.lan", emptyList(), null, OverviewActions()) }
                    }
                    "trouble-${trouble.name.lowercase()}" to screen
                }
                for ((name, screen) in screens) for ((size, width, height) in listOf(Triple("", 960, 760), Triple("-narrow", 480, 800))) {
                    val scene = ImageComposeScene(width, height, Density(1f)) { DeskTheme(dark) { screen() } }
                    try {
                        // What is loaded, and what moves in
                        var time = 0L
                        repeat(60) {
                            scene.render(time)
                            time += 16_000_000
                            if (it < 5) Thread.sleep(20)
                        }
                        val image = scene.render(time)
                        File(directory, "$name$size-$language-${if (dark) "dark" else "light"}.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    } finally {
                        scene.close()
                    }
                }
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
