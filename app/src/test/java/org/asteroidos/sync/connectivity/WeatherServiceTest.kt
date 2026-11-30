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

package org.asteroidos.sync.connectivity

import android.app.AlarmManager
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Looper
import com.google.gson.Gson
import github.vatsal.easyweather.Helper.ForecastCallback
import github.vatsal.easyweather.Helper.WeatherCallback
import github.vatsal.easyweather.WeatherMap
import github.vatsal.easyweather.retrofit.models.ForecastResponseModel
import github.vatsal.easyweather.retrofit.models.WeatherResponseModel
import org.asteroidos.sync.asteroid.IAsteroidDevice
import org.asteroidos.sync.utils.AsteroidUUIDS
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSystemClock
import java.nio.ByteBuffer
import java.time.Duration
import java.util.TimeZone
import java.util.UUID

private const val T = 1790000000L / 10800 * 10800 // a boundary of steps
private const val H = 3600L

private fun forecast(json: String): ForecastResponseModel = Gson().fromJson(json, ForecastResponseModel::class.java)
private fun current(json: String): WeatherResponseModel = Gson().fromJson(json, WeatherResponseModel::class.java)

private fun entry(dt: Long, temp: String = "281.34", feels: String = "279.06", pod: String = "d", id: Int = 500) =
    """{"dt":$dt,"main":{"temp":$temp,"feels_like":$feels,"temp_min":280,"temp_max":282,"pressure":1010,"humidity":80},
       "weather":[{"id":$id,"main":"Rain","description":"light rain","icon":"10$pod"}],"clouds":{"all":90},
       "wind":{"speed":4.1,"deg":250,"gust":8},"visibility":10000,"pop":0.4,"rain":{"3h":0.5},"sys":{"pod":"$pod"},"dt_txt":"x"}"""

private fun steps(first: Long, count: Int = 40) =
    forecast("""{"cod":"200","cnt":$count,"list":[${(0 until count).joinToString(",") { entry(first + it * 3 * H) }}],"city":{"name":"Łódź","sunrise":1,"sunset":2}}""")

private fun now(dt: Long = T + 100, sunrise: Long = T - 5 * H, sunset: Long = T + 5 * H) = current(
    """{"weather":[{"id":501,"icon":"10d"}],"base":"stations","main":{"temp":284.2,"feels_like":282.93},"rain":{"1h":2.73},
       "clouds":{"all":83},"dt":$dt,"sys":{"type":1,"id":6736,"country":"PL","sunrise":$sunrise,"sunset":$sunset},"timezone":7200,"name":"x","cod":200}""")

private class Now(b: ByteArray) {
    private val buffer = ByteBuffer.wrap(b)
    val version = buffer.get().toInt()
    val isDay = buffer.get().toInt() and 0xFF
    val timestamp = buffer.int.toLong()
    val id = buffer.short.toInt() and 0xFFFF
    val temp = buffer.short.toInt() and 0xFFFF
    val feels = buffer.short.toInt() and 0xFFFF
    val uv = buffer.short.toInt() and 0xFFFF
    val left = buffer.remaining()
}

private class Step(b: ByteArray) {
    private val buffer = ByteBuffer.wrap(b)
    val version = buffer.get().toInt()
    val index = buffer.get().toInt()
    val isDay = buffer.get().toInt() and 0xFF
    val timestamp = buffer.int.toLong()
    val id = buffer.short.toInt() and 0xFFFF
    val temp = buffer.short.toInt() and 0xFFFF
    val feels = buffer.short.toInt() and 0xFFFF
    val left = buffer.remaining()
}

class WeatherMessagesTest {
    private fun hours(f: ForecastResponseModel?, n: WeatherResponseModel?, s: Long = T + 200) = WeatherMessages.hours(f, n, s).map { Step(it) }

    @Test
    fun theCurrentWeather() {
        val bytes = WeatherMessages.now(now())!!
        assertEquals("01" + "01" + "%08x".format(T + 100) + "01f5" + "0b1a" + "0b0d" + "ffff", bytes.joinToString("") { "%02x".format(it) })
        assertTrue(bytes.size <= 20)
        assertEquals(0, Now(bytes).left)
    }

    @Test
    fun dayIsBetweenSunriseAndSunset() {
        assertEquals(0, Now(WeatherMessages.now(now(T - 5 * H - 1))!!).isDay)
        assertEquals(1, Now(WeatherMessages.now(now(T - 5 * H))!!).isDay)
        assertEquals(0, Now(WeatherMessages.now(now(T + 5 * H))!!).isDay)
        // the polar night and day, where there is neither: the icon
        assertEquals(1, Now(WeatherMessages.now(now(sunrise = 0, sunset = 0))!!).isDay)
        assertEquals(0xFF, Now(WeatherMessages.now(current("""{"dt":$T}"""))!!).isDay)
    }

    @Test
    fun whatIsMissingIsSaidToBe() {
        val n = Now(WeatherMessages.now(current("""{"dt":$T,"main":{"temp":"warm"},"weather":[]}"""))!!)
        assertEquals(listOf(0xFFFF, 0xFFFF, 0xFFFF, 0xFFFF, 0xFF), listOf(n.id, n.temp, n.feels, n.uv, n.isDay))
        for (json in listOf("{}", """{"dt":"x"}""", """{"dt":0}""", """{"dt":-5}""", """{"dt":2147483648}"""))
            assertNull(WeatherMessages.now(current(json)))
        assertNull(WeatherMessages.now(null))
        for (temp in listOf("NaN", "Infinity", "0", "100", "400", "1e300", "-5"))
            assertEquals(0xFFFF, Now(WeatherMessages.now(current("""{"dt":$T,"main":{"temp":"$temp"}}"""))!!).temp)
    }

    @Test
    fun theRunningStepHasTheValuesOfNow() {
        val h = hours(steps(T + 3 * H), now())
        assertEquals((0 until 8).map { T + it * 3 * H }, h.map { it.timestamp })
        assertEquals((0 until 8).toList(), h.map { it.index })
        assertEquals(listOf(501, 2842, 2829), h[0].run { listOf(id, temp, feels) })
        assertEquals(listOf(500, 2813, 2791, 1), h[1].run { listOf(id, temp, feels, isDay) })
        assertTrue(WeatherMessages.hours(steps(T), null, T).all { it.size in 13..20 })
        assertTrue(h.all { it.version == 1 && it.left == 0 })
    }

    @Test
    fun withoutNowTheNextStepIsTheFirst() {
        assertEquals((1..8).map { T + it * 3 * H }, hours(steps(T + 3 * H), null).map { it.timestamp })
        // a current weather of long ago is not the running step
        assertEquals(T + 3 * H, hours(steps(T + 3 * H), now(T - 4 * H))[0].timestamp)
    }

    @Test
    fun aForecastWithTheRunningStepKeepsIt() {
        val h = hours(steps(T), now())
        assertEquals((0 until 8).map { T + it * 3 * H }, h.map { it.timestamp })
        assertEquals(500, h[0].id)
        // steps that have ended are left out
        assertEquals(T, hours(steps(T - 12 * H), now())[0].timestamp)
        assertEquals(T + 3 * H, hours(steps(T), null, T + 3 * H)[0].timestamp)
    }

    @Test
    fun aShortForecastEndsWithStepsThatAreNotThere() {
        val h = hours(steps(T, 3), null)
        assertEquals(listOf(T, T + 3 * H, T + 6 * H, 0L, 0L, 0L, 0L, 0L), h.map { it.timestamp })
        assertEquals(listOf(0xFFFF, 0xFFFF, 0xFFFF, 0xFF), h[3].run { listOf(id, temp, feels, isDay) })
        assertTrue(hours(null, now()).all { it.timestamp == 0L })
        assertTrue(hours(forecast("{}"), now()).all { it.timestamp == 0L })
    }

    @Test
    fun brokenEntriesAreLeftOut() {
        val f = forecast("""{"list":[null,{},{"dt":"x"},${entry(T)},${entry(T)},{"dt":${T + 3 * H},"weather":[null],"main":null,"sys":{}},${entry(T - 3 * H)},${entry(T + 6 * H, pod = "n")}]}""")
        val h = hours(f, null)
        assertEquals(listOf(T, T + 3 * H, T + 6 * H, 0L), h.take(4).map { it.timestamp })
        assertEquals(listOf(0xFFFF, 0xFFFF, 0xFFFF, 0xFF), h[1].run { listOf(id, temp, feels, isDay) })
        assertEquals(0, h[2].isDay)
    }

    @Test
    fun stepsAreInUtcWhateverTheZone() {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
            val change = 1792890000L // 2026-10-25 01:00 UTC
            val first = change / 10800 * 10800
            assertEquals((0 until 8).map { first + it * 3 * H }, hours(steps(first), null, change).map { it.timestamp })
        } finally {
            TimeZone.setDefault(before)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [WeatherServiceTest.Owm::class])
class WeatherServiceTest {
    /** What OWM is asked for, and what it answers when it is let */
    @Implements(WeatherMap::class)
    class Owm {
        @Implementation
        fun getLocationForecast(latitude: String, longitude: String, callback: ForecastCallback) {
            forecasts++
            pending += { answer?.let { callback.success(it) } ?: callback.failure("Failed") }
            if (!hold) flush()
        }

        @Implementation
        fun getLocationWeather(latitude: String, longitude: String, callback: WeatherCallback) {
            currents++
            pending += { currentAnswer?.let { callback.success(it) } ?: callback.failure("Failed") }
            if (!hold) flush()
        }
    }

    private class Watch(var new: Boolean) : IAsteroidDevice {
        var connected = true
        val sent = ArrayList<Pair<UUID, ByteArray>>()
        override fun send(characteristic: UUID, data: ByteArray, service: IConnectivityService) {
            if (connected) sent += characteristic to data
        }

        fun of(uuid: UUID) = sent.filter { it.first == uuid }.map { it.second }
        override fun has(characteristic: UUID) = connected && (new || characteristic !in NEW)
        override fun getConnectionState() = IAsteroidDevice.ConnectionState.STATUS_CONNECTED
        var ready = true
        override fun getBluetoothDevice(): BluetoothDevice? =
            if (ready) BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:00:00:00:00:01") else null
        override fun read(characteristic: UUID, callback: IServiceCallback) = Unit
        override fun requestHighPriority(high: Boolean) = Unit
        override fun requestHighPriority(owner: Any, high: Boolean) = Unit
        override fun write(characteristic: UUID, value: ByteArray, response: Boolean, done: Runnable, fail: Runnable) = Unit
        override fun getChunkSize() = 20
        override fun logSignal() = Unit
        override fun registerBleService(service: IConnectivityService) = Unit
        override fun unregisterBleService(serviceUUID: UUID) = Unit
        override fun registerCallback(characteristicUUID: UUID, callback: IServiceCallback) = Unit
        override fun unregisterCallback(characteristicUUID: UUID) = Unit
        override fun getServiceByUUID(uuid: UUID): IConnectivityService? = null
        override fun getServices() = HashMap<UUID, IConnectivityService>()
    }

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences(WeatherService.PREFS_NAME, Context.MODE_PRIVATE)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))

    private fun service(watch: Watch) = WeatherService(context, watch)
    private fun idle(minutes: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun resend() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))

    @Before
    fun reset() {
        forecasts = 0
        currents = 0
        hold = false
        pending.clear()
        val s = System.currentTimeMillis() / 1000
        answer = steps(s / 10800 * 10800 + 3 * H)
        currentAnswer = now(s, s - H, s + H)
        prefs.edit().clear().putBoolean(WeatherService.PREFS_SYNC_WEATHER, false)
            .putFloat(WeatherService.PREFS_LATITUDE, 1f).putFloat(WeatherService.PREFS_LONGITUDE, 2f).commit()
    }

    @After
    fun noAnswerIsLeft() = assertTrue(pending.isEmpty())

    @Test
    fun aNewWatchGetsDaysNowAndSteps() {
        val watch = Watch(true)
        service(watch).sync()
        assertEquals(OLD + AsteroidUUIDS.WEATHER_NOW_CHAR + List(8) { AsteroidUUIDS.WEATHER_HOURS_CHAR }, watch.sent.map { it.first })
        assertEquals(listOf(1, 1), listOf(forecasts, currents))
    }

    @Test
    fun anOldWatchGetsAndCostsWhatItDid() {
        val watch = Watch(false)
        service(watch).sync()
        assertEquals(OLD, watch.sent.map { it.first })
        assertEquals(listOf(1, 0), listOf(forecasts, currents))
        val new = Watch(true)
        service(new).sync()
        for (uuid in OLD) assertArrayEquals(new.of(uuid)[0], watch.of(uuid)[0])
    }

    @Test
    fun withoutTheCurrentWeatherTheStepsAreSent() {
        currentAnswer = null
        val watch = Watch(true)
        service(watch).sync()
        assertTrue(watch.of(AsteroidUUIDS.WEATHER_NOW_CHAR).isEmpty())
        assertEquals(8, watch.of(AsteroidUUIDS.WEATHER_HOURS_CHAR).size)
    }

    @Test
    fun withoutAForecastNothingIsSent() {
        for (a in listOf(null, forecast("{}"), forecast("""{"list":[]}"""))) {
            answer = a
            val watch = Watch(true)
            service(watch).sync()
            assertTrue(watch.sent.isEmpty())
        }
        assertEquals(0, currents)
    }

    @Test
    fun aWatchThatComesBackGetsTheLastAnswerWithoutARequest() {
        val watch = Watch(true)
        val service = service(watch)
        service.sync()
        val first = watch.sent.toList()
        service.unsync()
        idle(20)
        watch.sent.clear()
        service.sync()
        assertTrue(watch.sent.isEmpty())
        resend()
        assertEquals(first.map { it.first to it.second.toList() }, watch.sent.map { it.first to it.second.toList() })
        assertEquals(listOf(1, 1), listOf(forecasts, currents))
        // the next request is half an hour after the last one, not after the connection
        val alarm = alarms.scheduledAlarms.single()
        assertTrue(alarm.triggerAtMs - android.os.SystemClock.elapsedRealtime() <= 10 * 60000)
        service.unsync()
        idle(11)
        service.sync()
        assertEquals(listOf(2, 2), listOf(forecasts, currents))
    }

    @Test
    fun aWatchThatWasGoneWhenTheAnswerCameGetsIt() {
        hold = true
        val watch = Watch(false)
        val service = service(watch)
        service.sync()
        watch.connected = false
        service.unsync()
        flush()
        assertTrue(watch.sent.isEmpty())
        watch.connected = true
        service.sync()
        resend()
        assertEquals(OLD, watch.sent.map { it.first })
        assertEquals(1, forecasts)
        service.unsync()
    }

    @Test
    fun aWatchThatWentBetweenTheAnswersGetsBothFromTheLastOnes() {
        hold = true
        val watch = Watch(true)
        val service = service(watch)
        service.sync()
        pending.removeFirst()() // the forecast; the current weather is asked for
        assertEquals(OLD, watch.sent.map { it.first })
        watch.connected = false
        service.unsync()
        flush()
        watch.sent.clear()
        watch.connected = true
        service.sync()
        resend()
        assertEquals(13, watch.sent.size)
        assertEquals(listOf(1, 1), listOf(forecasts, currents))
        service.unsync()
    }

    @Test
    fun theResendWaitsUntilTheWatchIsReady() {
        val watch = Watch(true)
        val service = service(watch)
        service.sync()
        service.unsync()
        watch.sent.clear()
        watch.ready = false
        service.sync()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertTrue(watch.sent.isEmpty())
        watch.ready = true
        resend()
        assertEquals(13, watch.sent.size)
        service.unsync()
    }

    @Test
    fun aWatchThatGoesBeforeTheResendGetsNothing() {
        val watch = Watch(true)
        val service = service(watch)
        service.sync()
        service.unsync()
        watch.sent.clear()
        service.sync()
        service.unsync()
        resend()
        assertTrue(watch.sent.isEmpty())
    }

    @Test
    fun anAnswerOfAnotherPlaceKeyDayOrZoneIsNotUsed() {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris")) // the same days as Warsaw
        val watch = Watch(true)
        val service = service(watch)
        service.sync()
        val changes = listOf(
            { prefs.edit().putFloat(WeatherService.PREFS_LATITUDE, 5f).commit() },
            { prefs.edit().putString(WeatherService.PREFS_OWM_API_KEY, "other").commit() },
            { TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw")); true },
        )
        try {
            changes.forEachIndexed { i, change ->
                service.unsync()
                change()
                service.sync()
                assertEquals(i + 2, forecasts)
            }
        } finally {
            TimeZone.setDefault(before)
            service.unsync()
        }
    }

    @Test
    fun aWatchThatHasBeenUpdatedGetsNowAtOnce() {
        val watch = Watch(false)
        val service = service(watch)
        service.sync()
        service.unsync()
        watch.new = true
        service.sync()
        assertEquals(1, currents)
        assertNotNull(watch.of(AsteroidUUIDS.WEATHER_NOW_CHAR).singleOrNull())
        service.unsync()
    }

    @Test
    fun theRequestOfTheSettingsIsAnsweredAtOnce() {
        val service = service(Watch(true))
        service.sync()
        context.sendBroadcast(Intent(WeatherService.WEATHER_SYNC_INTENT).setPackage(context.packageName))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, forecasts)
        service.unsync()
    }

    companion object {
        private val OLD = listOf(AsteroidUUIDS.WEATHER_CITY_CHAR, AsteroidUUIDS.WEATHER_IDS_CHAR,
            AsteroidUUIDS.WEATHER_MAX_TEMPS_CHAR, AsteroidUUIDS.WEATHER_MIN_TEMPS_CHAR)
        private val NEW = setOf(AsteroidUUIDS.WEATHER_NOW_CHAR, AsteroidUUIDS.WEATHER_HOURS_CHAR)
        var forecasts = 0
        var currents = 0
        var hold = false
        var answer: ForecastResponseModel? = null
        var currentAnswer: WeatherResponseModel? = null
        val pending = ArrayDeque<() -> Unit>()
        fun flush() {
            while (pending.isNotEmpty()) pending.removeFirst()()
        }
    }
}
