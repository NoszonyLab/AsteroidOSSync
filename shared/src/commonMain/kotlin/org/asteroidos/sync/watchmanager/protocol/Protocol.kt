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

object Type {
    const val HELLO = 0x01
    const val SCHEMA = 0x02
    const val SET = 0x03
    const val ITEMS = 0x04
    const val PREVIEW = 0x05
    const val BEGIN = 0x10
    const val STATUS = 0x11
    const val END = 0x12
    const val ABORT = 0x13
    const val LIST = 0x20
    const val INSTALL = 0x21
    const val REMOVE = 0x22
    const val RESULT_ACK = 0x23

    const val CHANGED = 0x40
    const val ACK = 0x41
    const val PROGRESS = 0x42
    const val RESULT = 0x43

    const val REPLY = 0x80
    const val ERROR = 0xFF
}

/** The watch refused a request */
class WatchException(val code: String, val body: Map<String, Any?> = emptyMap()) :
    Exception(listOfNotNull(code, body["key"], body["msg"]).joinToString(": ")) {

    val key get() = body["key"] as? String

    companion object {
        fun of(body: Map<String, Any?>) = WatchException(body["code"] as? String ?: "failed", body)
    }
}

/** The connection was lost, or the service went away */
class LinkException(message: String) : Exception(message)

/** The watch did not answer in time */
class NoReplyException(message: String) : Exception(message)

/** The watch answered with something else than the protocol says */
class BadReplyException(message: String) : Exception(message)

internal typealias Body = Map<String, Any?>

internal fun Body.int(key: String): Long = this[key] as? Long ?: throw BadReplyException("no number $key")
internal fun Body.text(key: String): String = this[key] as? String ?: throw BadReplyException("no text $key")
internal fun Body.bool(key: String): Boolean = this[key] as? Boolean ?: false
internal fun Body.list(key: String): List<*> = this[key] as? List<*> ?: throw BadReplyException("no list $key")
internal fun Body.more(): Boolean = this["more"] as? Boolean ?: throw BadReplyException("no more")

@Suppress("UNCHECKED_CAST")
internal fun Any?.map(): Body? = this as? Map<String, Any?>

/** For what runs on its own: the failures of a watch are no failures of the app */
internal suspend fun <T> runCatchingWatch(block: suspend () -> T): T? = try {
    block()
} catch (_: WatchException) {
    null
} catch (_: LinkException) {
    null
} catch (_: NoReplyException) {
    null
} catch (_: BadReplyException) {
    null
}
