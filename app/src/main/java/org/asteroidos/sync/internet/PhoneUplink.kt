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

package org.asteroidos.sync.internet

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.atomic.AtomicLong

/** The network that the phone's apps use by default */
class PhoneUplink(ctx: Context, private val prefs: SharedPreferences) :
    ConnectivityManager.NetworkCallback(), Uplink, AddressPolicy.Settings {
    private val connectivity = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var day = prefs.getLong(PREF_USED_DAY, 0)
    private val used = AtomicLong(prefs.getLong(PREF_USED, 0))

    @Volatile private var network: Network? = null
    @Volatile private var online = false
    @Volatile private var metered = true
    @Volatile private var link: LinkProperties? = null

    override val isOnline: Boolean
        get() = online

    override val isMetered: Boolean
        get() = metered

    fun start() = connectivity.registerDefaultNetworkCallback(this)

    fun stop() {
        connectivity.unregisterNetworkCallback(this)
        network = null
        online = false
    }

    /** Writes the counter, which is not done for every packet */
    fun save() = prefs.edit().putLong(PREF_USED, used.get()).putLong(PREF_USED_DAY, day).apply()

    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
        this.network = network
        metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
        this.link = link
    }

    override fun onLost(network: Network) {
        if (network == this.network) online = false
    }

    override fun remaining(): Long {
        val today = System.currentTimeMillis() / DAY_MS
        if (today != day) {
            day = today
            used.set(0)
        }
        val limit = prefs.getInt(PREF_METERED_LIMIT, PREF_METERED_LIMIT_DEFAULT)
        return if (limit <= 0) Long.MAX_VALUE else limit * 1000000L - used.get()
    }

    override fun used(bytes: Int, metered: Boolean) {
        if (metered) used.addAndGet(bytes.toLong())
    }

    override fun resolve(query: ByteArray, answer: Uplink.Answer) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) query(query, answer) else answer.onAnswer(null)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun query(query: ByteArray, answer: Uplink.Answer) {
        try {
            DnsResolver.getInstance().rawQuery(network, query, DnsResolver.FLAG_EMPTY, Runnable::run, null,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(data: ByteArray, rcode: Int) = answer.onAnswer(data)

                    override fun onError(error: DnsResolver.DnsException) = answer.onAnswer(null)
                })
        } catch (_: RuntimeException) {
            answer.onAnswer(null)
        }
    }

    override fun allowLan(): Boolean = prefs.getBoolean(PREF_ALLOW_LAN, false)

    override fun isOwn(address: InetAddress): Boolean {
        if (link?.linkAddresses?.any { it.address == address } == true) return true
        return try {
            NetworkInterface.getByInetAddress(address) != null
        } catch (_: SocketException) {
            false
        }
    }

    companion object {
        /** Megabytes a day over metered networks, 0 for no limit */
        const val PREF_METERED_LIMIT = "meteredLimit"
        const val PREF_METERED_LIMIT_DEFAULT = 0

        /** Connections to private addresses, such as those of the home network */
        const val PREF_ALLOW_LAN = "allowLan"
        private const val PREF_USED = "meteredUsed"
        private const val PREF_USED_DAY = "meteredUsedDay"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
