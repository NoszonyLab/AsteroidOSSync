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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.model.Packages
import org.asteroidos.sync.watchmanager.model.ResultStore
import org.asteroidos.sync.watchmanager.model.Settings
import org.asteroidos.sync.watchmanager.model.Uploads
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.FilesClient
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.asteroidos.sync.watchmanager.protocol.SettingsClient
import org.asteroidos.sync.watchmanager.protocol.WatchClient
import org.asteroidos.sync.watchmanager.protocol.WatchInfo
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Opens a connection to the watch; blocks. @throws TroubleException */
fun interface Connector {
    fun connect(pairing: Pairing): Carrier
}

/** The real one: ssh, with a key that only this connection has */
class SshConnector(private val keys: Keys, private val reach: Reach = Reach()) : Connector {
    override fun connect(pairing: Pairing): Carrier {
        reach.check(pairing.address)
        val agent = try {
            keys.agent(pairing.id)
        } catch (e: IOException) {
            throw TroubleException(Trouble.NO_KEY, e.message)
        }
        try {
            val ssh = SshCarrier(Ssh.command(pairing, Ssh.writeKnownHosts(agent.directory, pairing), agent.socket))
            return object : Carrier by ssh {
                private val closed = AtomicBoolean()

                // Takes a moment, and this is also called by the window
                override fun answered() {
                    if (!closed.getAndSet(true)) thread { agent.close() }
                }

                override fun close() {
                    ssh.close()
                    answered()
                }
            }
        } catch (e: IOException) {
            agent.close()
            throw e
        }
    }
}

sealed interface Connection {
    /** [trouble] is why, null when the user wanted it */
    data class Off(val trouble: Trouble?) : Connection

    /** [last] is why the attempt before this one failed */
    data class Connecting(val last: Trouble?) : Connection
    data object On : Connection
}

/**
 * The watch of a pairing, over every connection to it. Only used on the thread of [parent]. A connection is
 * there while somebody uses it: it is not looked for and not kept in the background.
 */
class Watch(
    parent: CoroutineScope,
    val pairing: Pairing,
    private val connector: Connector,
    store: ResultStore,
    private val files: PickedFiles,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + job)
    private val settingsConnection = MutableStateFlow<SettingsClient?>(null)
    private val filesConnection = MutableStateFlow<FilesClient?>(null)
    private val mutableState = MutableStateFlow<Connection>(Connection.Off(null))
    private val mutableServices = MutableStateFlow<Set<Int>>(emptySet())
    private val uploads = Uploads(filesConnection, clock) {}
    private var running: Job? = null
    private var bridge: Bridge? = null
    private var used = clock()

    /** Since when the connection is there */
    private var since: Long? = null
    private var stopped = false

    val state: StateFlow<Connection> = mutableState.asStateFlow()

    /** What the watch had at the last connection */
    val services: StateFlow<Set<Int>> = mutableServices.asStateFlow()

    var info: WatchInfo? = null
        private set

    /** The picture that is being cropped */
    val picture = MutableStateFlow<BufferedImage?>(null)

    val settings = Settings(scope, settingsConnection)
    val packages = Packages(scope, filesConnection, uploads, store)
    val wallpapers = Wallpapers(scope, uploads, settingsConnection)

    init {
        scope.launch { filesConnection.collectLatest { files -> files?.info?.collect { if (it != null) info = it } } }
        scope.launch {
            while (true) {
                delay(IDLE_CHECK_MS)
                if (bridge != null && !busy && clock() - used > IDLE_MS) end()
            }
        }
    }

    /** Something that the user waits for */
    private val busy
        get() = packages.state.value.let { it is PackageState.Sending || it is PackageState.Working } || wallpapers.state.value is Wallpapers.State.Sending

    /** The user does something; keeps the connection */
    fun touch() {
        used = clock()
    }

    /** Tries until it is there, for a while, or until it makes no sense */
    fun connect() {
        touch()
        stopped = false
        if (running?.isActive == true) return
        running = scope.launch {
            var until = clock() + TRY_MS
            var last: Trouble? = null
            var wait = RETRY_MS
            while (true) {
                mutableState.value = Connection.Connecting(last)
                since = null
                last = session()
                // Not any more when it was stopped meanwhile
                ensureActive()
                // It worked for some time, and is in use: with all the time again
                if (since.let { it != null && clock() - it > WORKED_MS } && (busy || clock() - used < IDLE_MS)) {
                    until = clock() + TRY_MS
                    wait = RETRY_MS
                } else if (last !in WORTH_TRYING || clock() >= until) break
                mutableState.value = Connection.Connecting(last)
                delay(wait)
                wait = minOf(2 * wait, RETRY_MAX_MS)
            }
            mutableState.value = Connection.Off(last)
        }
    }

    /** One connection, from its beginning to its end, and why it ended */
    private suspend fun session(): Trouble {
        var carrier: Carrier? = null
        var mine: Bridge? = null
        var settings: SettingsClient? = null
        var files: FilesClient? = null
        val clients = mutableListOf<WatchClient>()
        try {
            // Also when it is not waited for any more
            val connected = withContext(io) { connector.connect(pairing).also { carrier = it } }
            val opened = Bridge(scope, connected, io)
            mine = opened
            bridge = opened
            val offered = opened.greet()
            if (Packet.SETTINGS in offered) settings = start(opened, Packet.SETTINGS, clients) { client -> SettingsClient(client).also { it.start() } }
            if (Packet.FILES in offered) files = start(opened, Packet.FILES, clients) { client -> FilesClient(client).also { it.start() } }
            if (settings == null && files == null) throw TroubleException(if (opened.end.isCompleted) opened.end.await() else Trouble.BROKEN)
            settingsConnection.value = settings
            filesConnection.value = files
            mutableServices.value = setOfNotNull(Packet.SETTINGS.takeIf { settings != null }, Packet.FILES.takeIf { files != null })
            mutableState.value = Connection.On
            since = clock()
            return opened.end.await().let { if (it == Trouble.UNREACHABLE) it else Trouble.BROKEN }
        } catch (e: TroubleException) {
            return e.trouble
        } catch (e: IOException) {
            return Trouble.BROKEN
        } finally {
            // There may be another one already
            if (settingsConnection.value === settings) settingsConnection.value = null
            if (filesConnection.value === files) filesConnection.value = null
            clients.forEach { it.close() }
            carrier?.close()
            if (bridge === mine) bridge = null
        }
    }

    /** Null when this service does not answer as it should; the other one may */
    private suspend fun <T : Any> start(bridge: Bridge, service: Int, clients: MutableList<WatchClient>, begin: suspend (WatchClient) -> T): T? {
        lateinit var client: WatchClient
        client = WatchClient(scope, bridge.link(service) { client.received(it) }, clock)
        clients += client
        return try {
            begin(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (bridge.end.isCompleted) throw TroubleException(bridge.end.await(), e.message)
            client.close()
            null
        }
    }

    /** The window is there again. What is wrong for good is not tried by itself. */
    fun resume() {
        val trouble = (state.value as? Connection.Off)?.trouble
        if (!stopped && (trouble == null || trouble in WORTH_TRYING)) connect()
    }

    /** The window has been away for a while */
    fun rest() {
        if (bridge != null && !busy) end()
    }

    /** The user ends the connection; a job on the watch goes on */
    fun stop() {
        stopped = true
        end()
    }

    private fun end() {
        running?.cancel()
        running = null
        bridge?.close()
        mutableState.value = Connection.Off(null)
    }

    /** For good */
    fun close() {
        stop()
        job.cancel()
    }

    fun pickPackage(path: Path) {
        touch()
        scope.launch {
            try {
                packages.pick(files.copyPackage(path, info?.maxPackage ?: DEFAULT_MAX_PACKAGE))
            } catch (_: PickedFiles.TooLargeException) {
                packages.refuse(path.fileName.toString(), "too_large")
            } catch (_: PickedFiles.NoPackageException) {
                packages.refuse(path.fileName.toString(), "bad_file")
            } catch (_: IOException) {
                packages.refuse(path.fileName.toString(), "read")
            }
        }
    }

    fun pickPicture(path: Path) {
        touch()
        scope.launch {
            try {
                picture.value = Pictures.load(path)
            } catch (_: IOException) {
                wallpapers.refuse("read")
            }
        }
    }

    val screenWidth get() = info?.takeIf { it.screenKnown }?.screenWidth ?: USUAL_SCREEN
    val screenHeight get() = info?.takeIf { it.screenKnown }?.screenHeight ?: USUAL_SCREEN

    /** Sends what was chosen of the [picture] */
    fun sendWallpaper(crop: Crop) {
        val chosen = picture.value ?: return
        picture.value = null
        touch()
        scope.launch {
            try {
                val data = Pictures.wallpaper(chosen, crop, screenWidth, screenHeight, info?.maxWallpaper ?: DEFAULT_MAX_WALLPAPER)
                wallpapers.send(files.keep("wallpaper.jpg", data))
            } catch (_: PickedFiles.TooLargeException) {
                wallpapers.refuse("too_large")
            } catch (_: IOException) {
                wallpapers.refuse("read")
            }
        }
    }

    companion object {
        const val IDLE_MS = 5 * 60_000L
        private const val IDLE_CHECK_MS = 10_000L
        const val TRY_MS = 2 * 60_000L
        private const val RETRY_MS = 2_000L
        private const val RETRY_MAX_MS = 10_000L
        private const val WORKED_MS = 10_000L

        /** What can be otherwise the next time. A key that is refused is not tried again: sshd would lock the computer out. */
        val WORTH_TRYING = setOf(Trouble.UNREACHABLE, Trouble.BROKEN)

        private const val USUAL_SCREEN = 450
        private const val DEFAULT_MAX_PACKAGE = 64L shl 20
        private const val DEFAULT_MAX_WALLPAPER = 8L shl 20
    }
}
