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
package org.asteroidos.sync.watchmanager.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.JsonParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.connectivity.IConnectivityService
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.Packages
import org.asteroidos.sync.watchmanager.model.ResultStore
import org.asteroidos.sync.watchmanager.model.Settings
import org.asteroidos.sync.watchmanager.model.Uploads
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.FilesClient
import org.asteroidos.sync.watchmanager.protocol.JobResult
import org.asteroidos.sync.watchmanager.protocol.SettingsClient
import org.asteroidos.sync.watchmanager.protocol.WatchInfo
import java.io.IOException

/** The watch manager of the app. It outlives the connections, and is used on the main thread only. */
class WatchManager private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settingsAvailable = MutableStateFlow(false)
    private val filesAvailable = MutableStateFlow(false)
    private val settingsConnection = MutableStateFlow<SettingsClient?>(null)
    private val filesConnection = MutableStateFlow<FilesClient?>(null)
    private val uploads = Uploads(filesConnection, SystemClock::elapsedRealtime) { device?.requestHighPriority(this, it) }
    private var device: IAsteroidDevice? = null

    /** What the watch had at the last connection */
    val hasSettings: StateFlow<Boolean> = settingsAvailable.asStateFlow()
    val hasFiles: StateFlow<Boolean> = filesAvailable.asStateFlow()

    /** What the watch told last */
    var info: WatchInfo? = null
        private set

    /** The picture that is being cropped */
    val picture = MutableStateFlow<Bitmap?>(null)

    val picked = PickedFiles(context)
    val settings = Settings(scope, settingsConnection)
    val packages = Packages(scope, filesConnection, uploads, Store(context))
    val wallpapers = Wallpapers(scope, uploads, settingsConnection)

    init {
        scope.launch { filesConnection.collectLatest { files -> files?.info?.collect { if (it != null) info = it } } }
        // Files have whole seconds on older versions
        val now = System.currentTimeMillis() - 1000
        scope.launch(Dispatchers.IO) { picked.clean(now) }
    }

    private var watch: String? = null

    private fun onWatch(address: String) {
        if (watch != null && watch != address) {
            settings.forget()
            picture.value = null
        }
        watch = address
    }

    /** The services for a [device] that was just made */
    fun services(device: IAsteroidDevice): List<IConnectivityService> {
        this.device = device
        return listOf(
            WatchService(
                device, scope, AsteroidUUIDS.SETTINGS_SERVICE_UUID, AsteroidUUIDS.SETTINGS_REQUEST_CHAR, AsteroidUUIDS.SETTINGS_RESPONSE_CHAR,
                null, settingsAvailable, settingsConnection, ::onWatch,
            ) { SettingsClient(it).also { settings -> settings.start() } },
            WatchService(
                device, scope, AsteroidUUIDS.FILES_SERVICE_UUID, AsteroidUUIDS.FILES_REQUEST_CHAR, AsteroidUUIDS.FILES_RESPONSE_CHAR,
                AsteroidUUIDS.FILES_DATA_CHAR, filesAvailable, filesConnection, ::onWatch,
            ) { FilesClient(it).also { files -> files.start() } },
        )
    }

    /** The files stay with the app, not with the screen that they were chosen on */
    fun pickPackage(uri: Uri) {
        scope.launch {
            val limit = info?.maxPackage ?: DEFAULT_MAX_PACKAGE
            try {
                packages.pick(picked.copyPackage(uri, limit))
            } catch (_: PickedFiles.TooLargeException) {
                packages.refuse(picked.name(uri), "too_large")
            } catch (_: PickedFiles.NoPackageException) {
                packages.refuse(picked.name(uri), "bad_file")
            } catch (_: IOException) {
                packages.refuse(picked.name(uri), "read")
            }
        }
    }

    fun pickPicture(uri: Uri) {
        scope.launch {
            try {
                picture.value = Pictures.load(context, uri)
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
        scope.launch {
            try {
                val data = Pictures.wallpaper(chosen, crop, screenWidth, screenHeight, info?.maxWallpaper ?: DEFAULT_MAX_WALLPAPER)
                wallpapers.send(picked.keep("wallpaper.jpg", data))
            } catch (_: PickedFiles.TooLargeException) {
                wallpapers.refuse("too_large")
            } catch (_: IOException) {
                wallpapers.refuse("read")
            }
        }
    }

    private class Store(context: Context) : ResultStore {
        private val prefs = context.getSharedPreferences("WatchManager", Context.MODE_PRIVATE)
        private val disk = Dispatchers.IO.limitedParallelism(1)

        override fun load(): List<JobResult> = try {
            Gson().fromJson(prefs.getString(RESULTS, null), Array<JobResult>::class.java).orEmpty()
                // Gson does not know what must not be null
                .filter { @Suppress("SENSELESS_COMPARISON") (it?.operation != null && it.name != null) }
        } catch (_: JsonParseException) {
            emptyList()
        }

        override suspend fun save(results: List<JobResult>) = withContext(disk) {
            prefs.edit(commit = true) { putString(RESULTS, Gson().toJson(results)) }
        }
    }

    companion object {
        /** When the watch does not know its screen */
        private const val USUAL_SCREEN = 450
        private const val DEFAULT_MAX_PACKAGE = 64L shl 20
        private const val DEFAULT_MAX_WALLPAPER = 8L shl 20
        private const val RESULTS = "results"
        private var instance: WatchManager? = null

        @JvmStatic
        fun of(context: Context): WatchManager = instance ?: WatchManager(context.applicationContext).also { instance = it }
    }
}
