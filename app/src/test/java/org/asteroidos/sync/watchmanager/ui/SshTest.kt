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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.asteroidos.sync.R
import org.asteroidos.sync.shared.*
import org.asteroidos.sync.ui.SyncTheme
import org.asteroidos.sync.watchmanager.android.Github
import org.asteroidos.sync.watchmanager.protocol.Cbor
import org.asteroidos.sync.watchmanager.model.Failure
import org.asteroidos.sync.watchmanager.protocol.Item
import org.asteroidos.sync.watchmanager.protocol.Schema
import org.asteroidos.sync.watchmanager.protocol.Schema.FieldType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIIm2 me@here"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h892dp")
class SshTest {
    @get:Rule
    val compose = createComposeRule()

    private class Host : FieldHost {
        val set = ArrayList<Pair<String, Any>>()
        val acted = ArrayList<Pair<String, Map<String, Any?>>>()
        val keys = listOf(
            Item("root/SHA256:a", "service", detail = "ssh-rsa 3072 SHA256:a", account = "root", fixed = true),
            Item("ceres/SHA256:b", "laptop", detail = "ssh-ed25519 256 SHA256:b", account = "ceres"),
        )

        override fun set(key: String, value: Any) {
            set += key to value
        }

        override fun act(key: String, arguments: Map<String, Any?>) {
            acted += key to arguments
        }

        override fun items(list: String) = MutableStateFlow(if (list == "sshkeys") keys else listOf(Item("root", "root"), Item("ceres", "ceres")))
        override fun reload(list: String) = Unit
        override suspend fun preview(list: String, id: String) = null
        override fun pick(field: Schema.Field) = Unit
        var refreshed = 0
        override fun refresh() {
            refreshed++
        }
    }

    private val host = Host()

    private fun string(id: Int, vararg arguments: Any) = RuntimeEnvironment.getApplication().getString(id, *arguments)

    private fun schema(enabled: Boolean = true, login: Boolean = false, passwordSet: Boolean? = false, sessions: String = "2"): Schema {
        fun action(key: String, confirm: Boolean, vararg args: Map<String, Any?>) =
            mapOf("key" to key, "type" to "action", "label" to key, "value" to null, "args" to args.toList()) + if (confirm) mapOf("confirm" to true) else emptyMap()
        fun secret(key: String) = mapOf("key" to key, "type" to "secret", "label" to key, "min" to 8, "max" to 64)
        return Schema.of(
            Cbor.decode(
                Cbor.encode(
                    mapOf(
                        "pages" to listOf(
                            mapOf(
                                "id" to "ssh", "label" to "SSH",
                                "fields" to listOf(
                                    mapOf("key" to "ssh.enabled", "type" to "bool", "label" to "x", "value" to enabled, "confirm" to true),
                                    mapOf("key" to "ssh.password", "type" to "bool", "label" to "x", "value" to login, "confirm" to true, "if" to "ssh.enabled"),
                                    mapOf("key" to "ssh.password_set", "type" to "bool", "label" to "x", "value" to passwordSet, "ro" to true),
                                    action("ssh.set_password", false, secret("pass"), secret("again")),
                                    action("ssh.remove_password", true),
                                    action(
                                        "ssh.add", false, mapOf("key" to "account", "type" to "item", "label" to "x", "list" to "sshaccounts"),
                                        mapOf("key" to "key", "type" to "text", "label" to "x", "min" to 1, "max" to 1024),
                                        mapOf("key" to "name", "type" to "text", "label" to "x", "min" to 0, "max" to 64, "opt" to true),
                                    ),
                                    action("ssh.remove", true, mapOf("key" to "id", "type" to "item", "label" to "x", "list" to "sshkeys")),
                                    mapOf("key" to "ssh.sessions", "type" to "text", "label" to "x", "value" to sessions, "ro" to true),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    private fun page(schema: Schema) = compose.setContent {
        SyncTheme(dynamic = false) { SettingsPageScreen(schema.pages[0], schema, host, 16.dp) {} }
    }

    private fun state(schema: Schema, key: String) = (schema.field(key)!!.type as FieldType.Action).let { ArgumentsState(key, it.arguments) }

    private fun form(key: String, state: ArgumentsState) = compose.setContent {
        val field = schema().field(key)!!
        SyncTheme(dynamic = false) { ArgumentsForm(field, field.type as FieldType.Action, state, host) }
    }

    /** Changes the switch, reads the question and says yes */
    private fun question(schema: Schema, key: String, expected: String) {
        val title = string(if (key == "ssh.enabled") Res.string.wm_page_ssh else Res.string.wm_ssh_login)
        page(schema)
        compose.onNode(isToggleable() and hasText(title)).performScrollTo().performClick()
        assertEquals(emptyList<Any>(), host.set)
        assertEquals(1, host.refreshed)
        compose.onNodeWithText(expected).assertExists()
        val yes = string(if (schema.field(key)!!.value == true) Res.string.wm_switch_off else Res.string.wm_switch_on)
        compose.onNode(hasClickAction() and hasText(yes) and hasAnyAncestor(isDialog())).performClick()
    }

    @Test
    fun offNamesTheConnections() {
        question(schema(), "ssh.enabled", string(Res.string.wm_confirm_ssh_off, "2"))
        assertEquals(listOf("ssh.enabled" to false), host.set)
    }

    @Test
    fun thePageAsksForItsValues() {
        var asked = 0
        val schema = schema()
        compose.setContent { SyncTheme(dynamic = false) { SettingsPages(schema, 16.dp, { asked++ }, null) { host } } }
        compose.onNodeWithText(string(Res.string.wm_page_ssh)).performClick()
        compose.waitForIdle()
        assertEquals(1, asked)
    }

    @Test
    fun theQuestionFollowsTheWatch() {
        var schema by mutableStateOf(schema())
        compose.setContent { SyncTheme(dynamic = false) { SettingsPageScreen(schema.pages[0], schema, host, 16.dp) {} } }
        compose.onNode(isToggleable() and hasText(string(Res.string.wm_page_ssh))).performClick()
        compose.onNodeWithText(string(Res.string.wm_confirm_ssh_off, "2")).assertExists()
        schema = schema(sessions = "7")
        compose.onNodeWithText(string(Res.string.wm_confirm_ssh_off, "7")).assertExists()
    }

    @Test
    fun on() {
        question(schema(enabled = false), "ssh.enabled", string(Res.string.wm_confirm_ssh_on))
        assertEquals(listOf("ssh.enabled" to true), host.set)
    }

    @Test
    fun onWithOpenLoginIsSaid() = question(schema(enabled = false, login = true), "ssh.enabled", string(Res.string.wm_confirm_ssh_login_open))

    @Test
    fun onWithLogin() =
        question(schema(enabled = false, login = true, passwordSet = true), "ssh.enabled", string(Res.string.wm_confirm_ssh_on_login))

    @Test
    fun loginWithoutAPasswordIsSaid() = question(schema(), "ssh.password", string(Res.string.wm_confirm_ssh_login_open))

    @Test
    fun loginWithAnUnknownPasswordIsSaidToo() = question(schema(passwordSet = null), "ssh.password", string(Res.string.wm_confirm_ssh_login_open))

    @Test
    fun loginWithAPassword() {
        question(schema(passwordSet = true), "ssh.password", string(Res.string.wm_confirm_ssh_login))
        assertEquals(listOf("ssh.password" to true), host.set)
    }

    @Test
    fun loginOff() = question(schema(login = true), "ssh.password", string(Res.string.wm_confirm_ssh_login_off))

    @Test
    fun noLoginWithoutSsh() {
        page(schema(enabled = false))
        compose.onNode(isToggleable() and hasText(string(Res.string.wm_ssh_login))).assertIsNotEnabled()
    }

    @Test
    fun passwords() {
        val state = state(schema(), "ssh.set_password")
        assertNull(state.values)
        assertNull(state.problem)
        for ((pass, again, problem) in listOf(
            Triple("short", "short", Res.string.wm_password_rules), Triple("zażółć gęślą", "zażółć gęślą", Res.string.wm_password_rules),
            Triple(" leading1", " leading1", Res.string.wm_password_rules), Triple("x".repeat(65), "x".repeat(65), Res.string.wm_password_rules),
            Triple("Correct horse", "Correct horsf", Res.string.wm_password_differ), Triple("Correct horse", "", Res.string.wm_password_differ),
        )) {
            state.typed["pass"] = pass
            state.typed["again"] = again
            assertEquals(pass, problem, state.problem)
            assertNull(pass, state.values)
        }
        for (good in listOf("12345678", "x".repeat(64), "Correct horse 9")) {
            state.typed["pass"] = good
            state.typed["again"] = good
            assertNull(state.problem)
            assertEquals(mapOf("pass" to good, "again" to good), state.values)
        }
    }

    @Test
    fun aPasswordIsHidden() {
        val state = state(schema(), "ssh.set_password")
        form("ssh.set_password", state)
        compose.onNode(hasSetTextAction() and hasText(string(Res.string.wm_password))).performTextReplacement("s3cret-Password")
        compose.waitForIdle()
        assertEquals("s3cret-Password", state.typed["pass"])
        val shown = compose.onNode(hasSetTextAction() and hasText(string(Res.string.wm_password))).fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Password in shown)
        assertEquals("\u2022".repeat(15), shown[SemanticsProperties.EditableText].text)
        compose.onNodeWithText(string(Res.string.wm_password_differ)).assertExists()
    }

    @Test
    fun keysToAdd() {
        val state = state(schema(), "ssh.add")
        state.typed["account"] = "root"
        for (bad in listOf("", "hello", "$KEY\n$KEY", "command=\"x\" $KEY", "-----BEGIN OPENSSH PRIVATE KEY-----")) {
            state.typed["key"] = bad
            assertNull(bad, state.values)
        }
        state.typed["key"] = "# mine\n  $KEY\r\n"
        assertEquals(mapOf("account" to "root", "key" to KEY), state.values)
        state.typed["name"] = "PC"
        assertEquals(mapOf("account" to "root", "key" to KEY, "name" to "PC"), state.values)
    }

    @Test
    fun keysToRemove() {
        val state = state(schema(), "ssh.remove")
        form("ssh.remove", state)
        compose.onNode(hasText("service")).assertIsNotEnabled()
        compose.onNode(hasText("ssh-rsa 3072 SHA256:a", substring = true)).assertExists()
        compose.onNode(hasText(string(Res.string.wm_key_fixed), substring = true)).assertExists()
        compose.onNode(hasText("laptop")).assertIsEnabled().performClick()
        assertEquals(mapOf("id" to "ceres/SHA256:b"), state.values)
    }

    private fun input(find: suspend (String) -> List<String> = { emptyList() }): () -> String {
        var text by mutableStateOf("")
        compose.setContent { SyncTheme(dynamic = false) { KeyInput("Key", text, { text = it }, find) } }
        return { text }
    }

    @Test
    fun aPrivateKeyDoesNotStayInTheField() {
        val text = input()
        compose.onNode(hasSetTextAction()).performTextReplacement("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA")
        compose.waitForIdle()
        assertEquals("", text())
        compose.onNodeWithText(string(Res.string.wm_err_private_key)).assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement(KEY)
        compose.waitForIdle()
        assertEquals(KEY, text())
        compose.onNodeWithText(string(Res.string.wm_key_hint)).assertExists()
    }

    @Test
    fun keysOfGithub() {
        val other = "ssh-rsa BBBB"
        val text = input { if (it == "octocat") listOf(KEY, other) else if (it == "nobody") emptyList() else throw IOException() }
        compose.onNodeWithText(string(Res.string.wm_key_github)).performClick()
        val name = compose.onNode(hasSetTextAction() and hasText(string(Res.string.wm_key_github_name)))
        val search = compose.onNodeWithText(string(Res.string.wm_key_github_search))
        search.assertIsNotEnabled()
        name.performTextReplacement("a/b")
        search.assertIsNotEnabled()
        name.performTextReplacement("nobody")
        search.assertIsEnabled().performClick()
        compose.onNodeWithText(string(Res.string.wm_key_github_none)).assertExists()
        name.performTextReplacement("offline")
        search.performClick()
        compose.onNodeWithText(string(Res.string.wm_key_github_network)).assertExists()
        name.performTextReplacement("octocat")
        search.performClick()
        compose.onNodeWithText(string(Res.string.wm_key_github_compare)).assertExists()
        // Nothing is chosen before somebody does it
        assertEquals("", text())
        compose.onNode(hasText(Github.fingerprint(other)!!)).performClick()
        compose.waitForIdle()
        assertEquals(other, text())
        // Keys of one name are not left for another
        name.performTextReplacement("octocats")
        compose.onNode(hasText(Github.fingerprint(other)!!)).assertDoesNotExist()
        compose.waitForIdle()
        assertEquals("", text())
        // Also when the list was closed meanwhile
        name.performTextReplacement("octocat")
        search.performClick()
        compose.onNode(hasText(Github.fingerprint(other)!!)).performClick()
        repeat(2) { compose.onNodeWithText(string(Res.string.wm_key_github)).performClick() }
        compose.waitForIdle()
        assertEquals(other, text())
        compose.onNode(hasSetTextAction() and hasText(string(Res.string.wm_key_github_name))).performTextReplacement("bob")
        compose.waitForIdle()
        assertEquals("", text())
        // What somebody has typed stays
        compose.onNode(hasSetTextAction() and hasText("Key")).performTextReplacement(KEY)
        compose.onNode(hasSetTextAction() and hasText(string(Res.string.wm_key_github_name))).performTextReplacement("carol")
        compose.waitForIdle()
        assertEquals(KEY, text())
    }

    private class Answer(url: URL, private val code: Int, private val body: ByteArray) : HttpURLConnection(url) {
        override fun getResponseCode() = code
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    @Test
    fun answersOfGithub() {
        var asked: Answer? = null
        fun keys(code: Int, body: ByteArray = ByteArray(0)) = runBlocking { Github.keys("octocat") { Answer(it, code, body).also { new -> asked = new } } }
        assertEquals(listOf(KEY), keys(200, "$KEY\nssh-dss AAAA\n".toByteArray()))
        assertEquals("https://github.com/octocat.keys", asked!!.url.toString())
        assertEquals(false, asked!!.instanceFollowRedirects)
        assertEquals(emptyList<String>(), keys(404))
        for (code in listOf(301, 302, 500)) assertThrows(IOException::class.java) { keys(code, "$KEY\n".toByteArray()) }
        assertThrows(IOException::class.java) { keys(200, ByteArray(70000) { 'a'.code.toByte() }) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { Github.keys("../x") } }
    }

    @Test
    fun fingerprints() {
        // Of ssh-keygen -l
        assertEquals(
            "SHA256:9HHb1t/yH1kX+S55WpaWvhmrqh5m7yoglYKqBysiU04",
            Github.fingerprint("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIIbQki0gO2tQcGeIXqf61hi221Q2Mhj5McFBw7zMch3r me"),
        )
    }

    @Test
    fun codes() {
        for (code in listOf("bad_key", "weak_key", "private_key", "exists", "full"))
            assertNotEquals(code, Res.string.wm_err_other, failureText(Failure(code)))
        assertTrue(failureText(Failure("nothing_known")) == Res.string.wm_err_other)
    }
}
