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

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.asteroidos.sync.watchmanager.protocol.FileKind
import org.asteroidos.sync.watchmanager.protocol.FileSource
import org.asteroidos.sync.watchmanager.protocol.FilesClient
import org.asteroidos.sync.watchmanager.protocol.Transfer

/** The watch takes one file at a time */
class Uploads(connections: StateFlow<FilesClient?>, clock: () -> Long, highPriority: (Boolean) -> Unit) {
    private val transfer = Transfer(connections, clock, highPriority)
    private val one = Mutex()

    suspend fun send(kind: FileKind, source: FileSource, progress: (Long) -> Unit): Map<String, Any?> =
        one.withLock { transfer.send(kind, source, progress) }
}
