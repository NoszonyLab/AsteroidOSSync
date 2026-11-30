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
package org.asteroidos.sync.watchmanager.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.asteroidos.sync.watchmanager.protocol.BadReplyException
import org.asteroidos.sync.watchmanager.protocol.FileKind
import org.asteroidos.sync.watchmanager.protocol.LinkException
import org.asteroidos.sync.watchmanager.protocol.NoReplyException
import org.asteroidos.sync.watchmanager.protocol.SettingsClient

/** Sends a picture and sets it as the wallpaper */
class Wallpapers(private val scope: CoroutineScope, private val uploads: Uploads, private val settings: StateFlow<SettingsClient?>) {
    sealed interface State {
        data object Idle : State
        data class Sending(val sent: Long, val size: Long) : State
        data class Failed(val failure: Failure) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    private var running: Job? = null

    val state: StateFlow<State> = mutableState.asStateFlow()

    fun send(file: PickedFile) {
        if (running?.isActive == true) return file.delete()
        mutableState.value = State.Sending(0, file.size)
        running = scope.launch {
            try {
                val id = uploads.send(FileKind.WALLPAPER, file) { mutableState.value = State.Sending(it, file.size) }["id"] as? String
                    ?: throw BadReplyException("no id")
                choose(id)
                mutableState.value = State.Idle
            } catch (e: CancellationException) {
                mutableState.value = State.Idle
                throw e
            } catch (e: Exception) {
                mutableState.value = State.Failed(Failure.of(e))
            } finally {
                file.delete()
            }
        }
    }

    /** After a lost connection the settings are there later than the files */
    private suspend fun choose(id: String) {
        repeat(ATTEMPTS) {
            val client = withTimeoutOrNull(OFFLINE_MS) { settings.filterNotNull().first { !it.isClosed } } ?: throw LinkException("no settings")
            try {
                return client.set(KEY, id)
            } catch (_: LinkException) {
            } catch (_: NoReplyException) {
            }
        }
        throw LinkException("not set")
    }

    fun refuse(code: String) {
        if (running?.isActive != true) mutableState.value = State.Failed(Failure(code))
    }

    fun cancel() {
        running?.cancel()
    }

    fun dismiss() {
        if (mutableState.value is State.Failed) mutableState.value = State.Idle
    }

    companion object {
        const val KEY = "wallpaper.current"
        private const val ATTEMPTS = 3
        private const val OFFLINE_MS = 60_000L
    }
}
