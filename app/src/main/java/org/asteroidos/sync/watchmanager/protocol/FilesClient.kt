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
package org.asteroidos.sync.watchmanager.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class FileKind(val id: String) { PACKAGE("package"), WALLPAPER("wallpaper") }

data class WatchInfo(val maxPackage: Long, val maxWallpaper: Long, val free: Long, val arch: List<String>, val screenWidth: Int, val screenHeight: Int) {
    val screenKnown get() = screenWidth > 0 && screenHeight > 0
}

data class WatchPackage(val name: String, val version: String, val title: String, val icon: String?, val size: Long, val removable: Boolean)

/** A job of the package manager on the watch; [stage] and [percent] while it runs */
data class Job(val id: Long, val operation: String, val name: String, val stage: String?, val percent: Int?)

data class JobResult(
    val id: Long,
    val operation: String,
    val name: String,
    val version: String?,
    val ok: Boolean,
    val error: String?,
    /** More about the error: names of packages, the log of opkg */
    val detail: String?,
)

/** Files and packages over one connection */
class FilesClient(val client: WatchClient) {
    private val mutableJob = MutableStateFlow<Job?>(null)
    private val mutableResult = MutableStateFlow<JobResult?>(null)
    private val mutableInfo = MutableStateFlow<WatchInfo?>(null)

    val info: StateFlow<WatchInfo?> = mutableInfo.asStateFlow()

    /** What the package manager does now */
    val job: StateFlow<Job?> = mutableJob.asStateFlow()

    /** What the watch keeps until [acknowledge] */
    val result: StateFlow<JobResult?> = mutableResult.asStateFlow()

    suspend fun start() {
        val events = client.scope.launch(start = CoroutineStart.UNDISPATCHED) { client.events.collect(::event) }
        var started = false
        try {
            client.hello(::greeted)
            started = true
        } finally {
            if (!started) events.cancel()
        }
    }

    /** Asks again for the running job and the kept result */
    suspend fun refresh() {
        client.refresh()
    }

    private fun greeted(reply: Body) {
        val screen = (reply["screen"] as? List<*>).orEmpty().map { (it as? Long ?: 0).coerceIn(0, MAX_SCREEN).toInt() }
        mutableInfo.value = WatchInfo(
            reply.int("max_package"), reply.int("max_wallpaper"), reply.int("free"),
            (reply["arch"] as? List<*>).orEmpty().filterIsInstance<String>(),
            screen.getOrElse(0) { 0 }, screen.getOrElse(1) { 0 },
        )
        mutableJob.value = reply["job"].map()?.let(::job)
        reply["result"].map()?.let(::result)?.let { mutableResult.value = it }
    }

    private fun event(event: WatchClient.Event) {
        when (event.type) {
            Type.PROGRESS -> job(event.body)?.let { mutableJob.value = it }
            Type.RESULT -> result(event.body)?.let {
                if (mutableJob.value?.id == it.id) mutableJob.value = null
                mutableResult.value = it
            }
        }
    }

    suspend fun packages(): List<WatchPackage> {
        val packages = LinkedHashMap<String, WatchPackage>()
        var after: String? = null
        while (true) {
            val reply = client.request(Type.LIST, if (after == null) emptyMap() else mapOf("after" to after))
            val page = reply.list("packages").map {
                val entry = it.map() ?: throw BadReplyException("no package")
                val name = entry.text("name")
                WatchPackage(
                    name, entry["version"] as? String ?: "", entry["title"] as? String ?: name, entry["icon"] as? String,
                    entry["size"] as? Long ?: 0, entry.bool("removable"),
                )
            }
            val before = packages.size
            page.forEach { packages.putIfAbsent(it.name, it) }
            if (!reply.more()) return packages.values.toList()
            if (packages.size == before || packages.size > MAX_PACKAGES) throw BadReplyException("the list does not end")
            after = page.last().name
        }
    }

    /** The number of the job; what comes of it shows in [job] and [result] */
    suspend fun install(sha256: ByteArray): Long = begin(Type.INSTALL, mapOf("sha256" to sha256))

    suspend fun remove(name: String): Long = begin(Type.REMOVE, mapOf("name" to name))

    private suspend fun begin(type: Int, body: Body): Long = client.request(type, body, repeat = false).int("job")

    suspend fun acknowledge(id: Long) {
        client.request(Type.RESULT_ACK, mapOf("job" to id))
        if (mutableResult.value?.id == id) mutableResult.value = null
    }

    private companion object {
        const val MAX_SCREEN = 4096L
        const val MAX_PACKAGES = 2000

        fun job(body: Body): Job? {
            val id = body["job"] as? Long ?: return null
            return Job(
                id, body["op"] as? String ?: "", body["name"] as? String ?: "", body["stage"] as? String,
                (body["percent"] as? Long)?.coerceIn(0, 100)?.toInt(),
            )
        }

        fun result(body: Body): JobResult? {
            val id = body["job"] as? Long ?: return null
            val ok = body["ok"] as? Boolean ?: return null
            val error = body["error"].map()
            return JobResult(
                id, body["op"] as? String ?: "", body["name"] as? String ?: "", body["version"] as? String, ok,
                if (ok) null else error?.get("code") as? String ?: "failed", error?.let(::errorDetail),
            )
        }
    }
}

/** What a person can use of an error: names of packages, the log of opkg, the version */
fun errorDetail(body: Map<String, Any?>): String? {
    (body["names"] as? List<*>)?.filterIsInstance<String>()?.takeIf { it.isNotEmpty() }?.let { return it.joinToString(", ") }
    return listOf("log", "version", "arch", "msg").firstNotNullOfOrNull { (body[it] as? String)?.trim()?.ifEmpty { null } }
}
