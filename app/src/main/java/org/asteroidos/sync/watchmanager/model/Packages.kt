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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.asteroidos.sync.watchmanager.protocol.BadReplyException
import org.asteroidos.sync.watchmanager.protocol.FileKind
import org.asteroidos.sync.watchmanager.protocol.FileSource
import org.asteroidos.sync.watchmanager.protocol.FilesClient
import org.asteroidos.sync.watchmanager.protocol.Job
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.LinkException
import org.asteroidos.sync.watchmanager.protocol.NoReplyException
import org.asteroidos.sync.watchmanager.protocol.StalledException
import org.asteroidos.sync.watchmanager.protocol.WatchException
import org.asteroidos.sync.watchmanager.protocol.WatchPackage
import org.asteroidos.sync.watchmanager.protocol.errorDetail
import org.asteroidos.sync.watchmanager.protocol.runCatchingWatch
import java.io.IOException

/** A file that is deleted when it is not needed any more */
interface PickedFile : FileSource {
    fun delete()
}

/** Keeps results until the user has seen them, also when the app is ended */
interface ResultStore {
    fun load(): List<JobResult>

    /** Returns when they are kept */
    suspend fun save(results: List<JobResult>)
}

sealed interface PackageState {
    data object Idle : PackageState
    data class Confirm(val file: PickedFile) : PackageState
    data class Sending(val file: PickedFile, val sent: Long) : PackageState

    /** [job] is null until the watch has begun */
    data class Working(val operation: String, val name: String, val job: Job?) : PackageState
    data class Finished(val result: JobResult) : PackageState
    data class Failed(val operation: String, val name: String, val failure: Failure) : PackageState
}

/** The packages on the watch: one thing at a time */
class Packages(
    private val scope: CoroutineScope,
    private val connections: StateFlow<FilesClient?>,
    private val uploads: Uploads,
    private val store: ResultStore,
) {
    /** Results that the user has not closed yet */
    private var unseen = store.load()
    private val mutableState = MutableStateFlow(next())
    private val mutablePackages = MutableStateFlow<List<WatchPackage>?>(null)
    private var running: CoroutineJob? = null
    private var begunOn: FilesClient? = null

    /** Counts what the user begins, so that what is left of something older changes nothing */
    private var operation = 0
    private var requested = -1
    private var handled: Long? = unseen.lastOrNull()?.id

    val state: StateFlow<PackageState> = mutableState.asStateFlow()

    /** null until the watch has told */
    val packages: StateFlow<List<WatchPackage>?> = mutablePackages.asStateFlow()

    init {
        scope.launch {
            connections.collectLatest { files ->
                mutablePackages.value = null
                if (files != null) follow(files)
            }
        }
    }

    private fun next(): PackageState = unseen.firstOrNull()?.let { PackageState.Finished(it) } ?: PackageState.Idle

    private suspend fun follow(files: FilesClient): Unit = coroutineScope {
        launch { reload() }
        launch {
            combine(files.job, files.result) { job, result -> job to result }.collect { (job, result) ->
                if (job != null) working(job)
                if (result != null) finished(result)
                // It ran when the connection was lost
                if (begunOn !== files) lost(files)
                if (result != null) launch {
                    runCatchingWatch { files.acknowledge(result.id) }
                    reload()
                }
            }
        }
        // The event with the result can have been lost
        launch {
            mutableState.collectLatest {
                while (it is PackageState.Working) {
                    delay(SILENCE_MS)
                    if (running?.isActive == true) continue
                    if (runCatchingWatch { files.refresh() } != null) {
                        yield()
                        lost(files)
                    }
                }
            }
        }
    }

    /** The watch knows nothing of what is waited for */
    private fun lost(files: FilesClient) {
        val state = mutableState.value
        val result = files.result.value
        if (state !is PackageState.Working || running?.isActive == true || files.job.value != null) return
        if (result != null && result.id != handled) return
        mutableState.value = PackageState.Failed(state.operation, state.name, Failure("interrupted"))
    }

    private fun working(job: Job) {
        when (val state = mutableState.value) {
            is PackageState.Sending -> {}
            is PackageState.Working -> mutableState.value = state.copy(job = job)
            else -> {
                (state as? PackageState.Confirm)?.file?.delete()
                mutableState.value = PackageState.Working(job.operation, job.name, job)
            }
        }
    }

    private suspend fun finished(result: JobResult) {
        if (result.id == handled) return
        handled = result.id
        unseen = unseen + result
        val state = mutableState.value
        if (state is PackageState.Working && state.isEndedBy(result)) {
            stop()
            mutableState.value = PackageState.Finished(result)
        } else if (state == PackageState.Idle) mutableState.value = PackageState.Finished(result)
        // Before the watch forgets it
        withContext(NonCancellable) { store.save(unseen) }
    }

    private fun PackageState.Working.isEndedBy(result: JobResult) = when {
        job != null -> job.id == result.id
        // An older one, before this was even asked for
        requested != this@Packages.operation -> false
        else -> operation == result.operation && (operation == INSTALL || name == result.name)
    }

    suspend fun reload() {
        var wait = RETRY_MS
        repeat(ATTEMPTS) {
            val files = connections.value ?: return
            val packages = runCatchingWatch { files.packages() }
            if (packages != null) {
                if (connections.value === files) mutablePackages.value = packages
                return
            }
            delay(wait)
            wait *= 2
        }
    }

    private val busy get() = mutableState.value.let { it is PackageState.Sending || it is PackageState.Working }

    fun pick(file: PickedFile) {
        if (busy) return file.delete()
        (mutableState.value as? PackageState.Confirm)?.file?.delete()
        mutableState.value = PackageState.Confirm(file)
    }

    /** The file was not a package, or could not be read */
    fun refuse(name: String, code: String) {
        if (busy) return
        (mutableState.value as? PackageState.Confirm)?.file?.delete()
        mutableState.value = PackageState.Failed(INSTALL, name, Failure(code))
    }

    fun install() {
        val file = (mutableState.value as? PackageState.Confirm)?.file ?: return
        val name = PackageName.of(file.name).name
        mutableState.value = PackageState.Sending(file, 0)
        run(INSTALL, name) { mine ->
            try {
                uploads.send(FileKind.PACKAGE, file) { if (mine == operation) mutableState.value = PackageState.Sending(file, it) }
            } finally {
                file.delete()
            }
            if (mine == operation) mutableState.value = PackageState.Working(INSTALL, name, null)
            begin(mine) { it.install(file.sha256) }
        }
    }

    fun remove(name: String) {
        if (busy) return
        (mutableState.value as? PackageState.Confirm)?.file?.delete()
        mutableState.value = PackageState.Working(REMOVE, name, null)
        run(REMOVE, name) { mine -> begin(mine) { it.remove(name) } }
    }

    private fun run(what: String, name: String, block: suspend (Int) -> Unit) {
        val mine = ++operation
        running = scope.launch {
            try {
                block(mine)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == operation) mutableState.value = PackageState.Failed(what, name, Failure.of(e))
            }
        }
    }

    private fun stop() {
        operation++
        running?.cancel()
    }

    /** INSTALL and REMOVE are not repeated before the watch has told that it did not begin */
    private suspend fun begin(mine: Int, request: suspend (FilesClient) -> Long) {
        val before = handled
        repeat(ATTEMPTS) { attempt ->
            val files = connected()
            begunOn = files
            try {
                if (attempt > 0) {
                    files.refresh()
                    val result = files.result.value
                    // It runs, or it has run and ended
                    if (files.job.value != null || result != null && result.id != before) return
                }
                if (mine != operation) return
                requested = mine
                val id = request(files)
                val state = mutableState.value
                if (mine == operation && state is PackageState.Working && state.job == null)
                    mutableState.value = state.copy(job = Job(id, state.operation, state.name, null, null))
                return
            } catch (_: NoReplyException) {
            } catch (_: LinkException) {
            }
        }
        throw NoReplyException("not begun")
    }

    private suspend fun connected() = withTimeoutOrNull(OFFLINE_MS) { connections.filterNotNull().first { !it.client.isClosed } }
        ?: throw LinkException("the watch does not come back")

    /** While a file is sent; a job on the watch is not stopped */
    fun cancel() {
        if (mutableState.value !is PackageState.Sending) return
        stop()
        mutableState.value = next()
    }

    /** A result that was not shown yet comes next */
    fun dismiss() {
        val state = mutableState.value
        if (busy) return
        if (state is PackageState.Confirm) state.file.delete()
        if (state is PackageState.Finished) {
            unseen = unseen - state.result
            val left = unseen
            scope.launch { store.save(left) }
        }
        mutableState.value = next()
    }

    private companion object {
        const val INSTALL = "install"
        const val REMOVE = "remove"
        const val ATTEMPTS = 3
        const val RETRY_MS = 5_000L
        const val OFFLINE_MS = 60_000L
        const val SILENCE_MS = 30_000L
    }
}

/** Why something did not work: a code of the protocol, or one of the phone */
data class Failure(val code: String, val detail: String? = null, val key: String? = null) {
    companion object {
        const val OFFLINE = "offline"
        const val NO_REPLY = "no_reply"
        const val STALLED = "stalled"

        fun of(e: Throwable): Failure = when (e) {
            is WatchException -> Failure(e.code, errorDetail(e.body), e.key)
            is LinkException -> Failure(OFFLINE)
            is NoReplyException -> Failure(NO_REPLY)
            is StalledException -> Failure(STALLED)
            is BadReplyException -> Failure("internal")
            is IOException -> Failure("read")
            else -> Failure("internal")
        }
    }
}

/** What the usual name of a package file tells: name_version_architecture.ipk */
data class PackageName(val name: String, val version: String?) {
    companion object {
        fun of(file: String): PackageName {
            val parts = file.removeSuffix(".ipk").split('_')
            return if (parts.size == 3 && parts.all { it.isNotEmpty() }) PackageName(parts[0], parts[1]) else PackageName(file.removeSuffix(".ipk"), null)
        }
    }
}
