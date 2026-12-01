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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.net.URI
import java.nio.file.Path

@DBusInterfaceName("org.freedesktop.portal.FileChooser")
interface FileChooser : DBusInterface {
    @Suppress("FunctionName")
    fun OpenFile(parent: String, title: String, options: Map<String, Variant<*>>): DBusPath
}

@DBusInterfaceName("org.freedesktop.portal.Settings")
interface PortalSettings : DBusInterface {
    @Suppress("FunctionName")
    fun ReadOne(namespace: String, key: String): Variant<*>
}

private class Answer(val response: UInt32, val results: Map<String, Variant<*>>)

/** What the desktop does for an app: choosing files, light or dark */
class Portal {
    private var connection: DBusConnection? = null
    private var asked: Pair<String, CompletableDeferred<Answer>>? = null
    private var count = 0

    @Synchronized
    private fun connect(): DBusConnection = connection?.takeIf { it.isConnected } ?: DBusConnectionBuilder.forSessionBus().withShared(false).build().also {
        it.addGenericSigHandler(
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.portal.Request").withMember("Response").build(),
        ) { signal ->
            val parameters = signal.parameters
            @Suppress("UNCHECKED_CAST")
            if (parameters.size >= 2 && signal.source == it.getDBusOwnerName(NAME)) waiting(signal.path)?.complete(
                Answer(parameters[0] as UInt32, parameters[1] as Map<String, Variant<*>>),
            )
        }
        connection = it
    }

    @Synchronized
    private fun waiting(path: String) = asked?.takeIf { it.first == path }?.second

    /** A token, and where the answer to what is asked with it comes from */
    @Synchronized
    private fun expect(name: String): Pair<String, CompletableDeferred<Answer>> {
        val token = "desk${++count}"
        val answer = CompletableDeferred<Answer>()
        // One dialog is enough
        asked?.second?.cancel()
        asked = "$PATH/request/${name.removePrefix(":").replace('.', '_')}/$token" to answer
        return token to answer
    }

    /** Null when nothing was chosen. @throws DBusException when there is no portal */
    suspend fun openFile(title: String): Path? = withContext(Dispatchers.IO) {
        val bus = connect()
        val chooser = bus.getRemoteObject(NAME, PATH, FileChooser::class.java)
        val (token, answer) = expect(bus.uniqueName)
        try {
            chooser.OpenFile("", title, mapOf("handle_token" to Variant(token)))
        } catch (e: DBusExecutionException) {
            throw DBusException(e)
        }
        val response = answer.await()
        if (response.response.toInt() != 0) return@withContext null
        val uris = response.results["uris"]?.value as? List<*> ?: return@withContext null
        try {
            (uris.firstOrNull() as? String)?.let { Path.of(URI(it)) }
        } catch (e: IllegalArgumentException) {
            throw DBusException(e)
        } catch (e: java.net.URISyntaxException) {
            throw DBusException(e)
        } catch (e: java.nio.file.FileSystemNotFoundException) {
            throw DBusException(e)
        }
    }

    /** Null when the user has not said */
    suspend fun prefersDark(): Boolean? = withContext(Dispatchers.IO) {
        try {
            when ((connect().getRemoteObject(NAME, PATH, PortalSettings::class.java).ReadOne("org.freedesktop.appearance", "color-scheme").value as? UInt32)?.toInt()) {
                1 -> true
                2 -> false
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: DBusException) {
            null
        } catch (_: DBusExecutionException) {
            null
        }
    }

    private companion object {
        const val NAME = "org.freedesktop.portal.Desktop"
        const val PATH = "/org/freedesktop/portal/desktop"
    }
}
