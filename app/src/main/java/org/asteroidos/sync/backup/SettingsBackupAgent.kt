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
package org.asteroidos.sync.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Key/value backup: Android asks it also while the app runs, does not end the app for it, and deletes what
 * it is told to. A backup of whole files would wait for ever for an app that is always in the foreground.
 */
class SettingsBackupAgent : BackupAgent() {
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput, newState: ParcelFileDescriptor) {
        val step = SettingsBackup(this).step(read(oldState))
        val bytes = step.send?.toByteArray()
        if (step.send == SettingsBackup.DELETE) data.writeEntityHeader(KEY, -1)
        else if (bytes != null) {
            data.writeEntityHeader(KEY, bytes.size)
            data.writeEntityData(bytes, bytes.size)
        }
        write(newState, step.state)
    }

    override fun onRestore(data: BackupDataInput, appVersionCode: Int, newState: ParcelFileDescriptor) {
        var state = SettingsBackup.OFF
        while (data.readNextHeader()) {
            if (data.key != KEY || data.dataSize < 0) {
                data.skipEntityData()
                continue
            }
            val bytes = ByteArray(data.dataSize)
            data.readEntityData(bytes, 0, bytes.size)
            state = String(bytes)
            SettingsBackup(this).restore(state)
        }
        write(newState, state)
    }

    /** No files, whoever asks for them */
    override fun onFullBackup(data: FullBackupDataOutput) = Unit

    private fun read(state: ParcelFileDescriptor?) = state?.let { String(FileInputStream(it.fileDescriptor).readBytes()) }

    private fun write(state: ParcelFileDescriptor, text: String) = FileOutputStream(state.fileDescriptor).write(text.toByteArray())

    private companion object {
        const val KEY = "settings"
    }
}
