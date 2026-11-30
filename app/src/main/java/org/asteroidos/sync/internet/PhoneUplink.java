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

package org.asteroidos.sync.internet;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.DnsResolver;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicLong;

/** The network that the phone's apps use by default */
public class PhoneUplink extends ConnectivityManager.NetworkCallback implements Uplink, AddressPolicy.Settings {
    /** Megabytes a day over metered networks, 0 for no limit */
    public static final String PREF_METERED_LIMIT = "meteredLimit";
    public static final int PREF_METERED_LIMIT_DEFAULT = 0;
    /** Connections to private addresses, such as those of the home network */
    public static final String PREF_ALLOW_LAN = "allowLan";
    private static final String PREF_USED = "meteredUsed";
    private static final String PREF_USED_DAY = "meteredUsedDay";
    private static final long DAY_MS = 24 * 60 * 60 * 1000;

    private final ConnectivityManager mConnectivity;
    private final SharedPreferences mPrefs;
    private final AtomicLong mUsed;
    private long mDay;
    private volatile Network mNetwork;
    private volatile boolean mOnline;
    private volatile boolean mMetered = true;
    private volatile LinkProperties mLink;

    public PhoneUplink(Context ctx, SharedPreferences prefs) {
        mConnectivity = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        mPrefs = prefs;
        mDay = mPrefs.getLong(PREF_USED_DAY, 0);
        mUsed = new AtomicLong(mPrefs.getLong(PREF_USED, 0));
    }

    public void start() {
        mConnectivity.registerDefaultNetworkCallback(this);
    }

    public void stop() {
        mConnectivity.unregisterNetworkCallback(this);
        mNetwork = null;
        mOnline = false;
    }

    /** Writes the counter, which is not done for every packet */
    public void save() {
        mPrefs.edit().putLong(PREF_USED, mUsed.get()).putLong(PREF_USED_DAY, mDay).apply();
    }

    @Override
    public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
        mNetwork = network;
        mMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        mOnline = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    @Override
    public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties link) {
        mLink = link;
    }

    @Override
    public void onLost(@NonNull Network network) {
        if (network.equals(mNetwork)) mOnline = false;
    }

    @Override
    public boolean isOnline() {
        return mOnline;
    }

    @Override
    public boolean isMetered() {
        return mMetered;
    }

    @Override
    public long remaining() {
        long day = System.currentTimeMillis() / DAY_MS;
        if (day != mDay) {
            mDay = day;
            mUsed.set(0);
        }
        int limit = mPrefs.getInt(PREF_METERED_LIMIT, PREF_METERED_LIMIT_DEFAULT);
        return limit <= 0 ? Long.MAX_VALUE : limit * 1000000L - mUsed.get();
    }

    @Override
    public void used(int bytes, boolean metered) {
        if (metered) mUsed.addAndGet(bytes);
    }

    @Override
    public void resolve(byte[] query, Answer answer) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) query(query, answer);
        else answer.onAnswer(null);
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void query(byte[] query, Answer answer) {
        try {
            DnsResolver.getInstance().rawQuery(mNetwork, query, DnsResolver.FLAG_EMPTY, Runnable::run, null,
                    new DnsResolver.Callback<byte[]>() {
                        @Override
                        public void onAnswer(@NonNull byte[] data, int rcode) {
                            answer.onAnswer(data);
                        }

                        @Override
                        public void onError(@NonNull DnsResolver.DnsException error) {
                            answer.onAnswer(null);
                        }
                    });
        } catch (RuntimeException e) {
            answer.onAnswer(null);
        }
    }

    @Override
    public boolean allowLan() {
        return mPrefs.getBoolean(PREF_ALLOW_LAN, false);
    }

    @Override
    public boolean isOwn(InetAddress address) {
        LinkProperties link = mLink;
        if (link != null)
            for (LinkAddress a : link.getLinkAddresses())
                if (a.getAddress().equals(address)) return true;
        try {
            return NetworkInterface.getByInetAddress(address) != null;
        } catch (SocketException e) {
            return false;
        }
    }
}
