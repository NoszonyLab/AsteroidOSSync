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

import android.app.Application
import android.content.Context
import android.net.LinkAddress
import android.net.LinkProperties
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PhoneUplinkTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("test", Context.MODE_PRIVATE)
    private val uplink = PhoneUplink(app, prefs, MeteredUse(prefs))
    private val own = InetAddress.getByName("203.0.113.7")

    private fun link() = LinkProperties().apply {
        val address = ReflectionHelpers.callConstructor(LinkAddress::class.java,
            ClassParameter.from(InetAddress::class.java, own), ClassParameter.from(Int::class.javaPrimitiveType, 24))
        ReflectionHelpers.callInstanceMethod<Boolean>(this, "addLinkAddress", ClassParameter.from(LinkAddress::class.java, address))
    }

    /** The addresses of a network are the phone's for as long as there is the network */
    @Test
    fun lostNetwork() {
        val network = ShadowNetwork.newInstance(1)
        val caps = ShadowNetworkCapabilities.newInstance()
        assertFalse(uplink.isOwn(own))
        uplink.onCapabilitiesChanged(network, caps)
        uplink.onLinkPropertiesChanged(network, link())
        assertTrue(uplink.isOwn(own))
        // another one that is gone says nothing about it
        uplink.onLost(ShadowNetwork.newInstance(2))
        assertTrue(uplink.isOwn(own))
        uplink.onLost(network)
        assertFalse(uplink.isOwn(own))
    }
}
