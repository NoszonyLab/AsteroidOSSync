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

package org.asteroidos.sync.connectivity;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;

import github.vatsal.easyweather.retrofit.models.ForecastResponseModel;
import github.vatsal.easyweather.retrofit.models.List;
import github.vatsal.easyweather.retrofit.models.Main;
import github.vatsal.easyweather.retrofit.models.Weather;
import github.vatsal.easyweather.retrofit.models.WeatherResponseModel;

/**
 * The current weather and the 3-hour steps, as the watch reads them. Big endian, each value at most
 * 20 bytes so that it fits the smallest MTU:
 * <pre>
 * now:  version u8, is-day u8, timestamp u32, id u16, temp u16, feels-like u16, uv u16
 * step: version u8, index u8, is-day u8, timestamp u32, id u16, temp u16, feels-like u16
 * </pre>
 * Temperatures are in 0.1 K, uv in 0.1. All bits set is a value that is not there, a timestamp of 0
 * a step that is not there. The watch takes longer values of the same version and ignores the rest.
 */
final class WeatherMessages {
    static final int STEPS = 8;
    static final long STEP_S = 3 * 3600;

    private static final byte VERSION = 1;
    private static final int NONE = 0xFFFF;
    private static final int NO_DAY = 0xFF;
    private static final int NOW_SIZE = 14;
    private static final int STEP_SIZE = 13;
    /** 0.1 K: -123 to 77 degrees Celsius */
    private static final int TEMP_MIN = 1500;
    private static final int TEMP_MAX = 3500;

    /** What was parsed of one point in time */
    private static final class Point {
        final long timestamp;
        final int id, isDay, temp, feelsLike;

        Point(long timestamp, int id, int isDay, int temp, int feelsLike) {
            this.timestamp = timestamp;
            this.id = id;
            this.isDay = isDay;
            this.temp = temp;
            this.feelsLike = feelsLike;
        }

        Point at(long timestamp) {
            return new Point(timestamp, id, isDay, temp, feelsLike);
        }
    }

    private WeatherMessages() {
    }

    /** Null if it does not say what time it is of */
    @Nullable
    static byte[] now(@Nullable WeatherResponseModel response) {
        Point p = point(response);
        if (p == null)
            return null;
        return ByteBuffer.allocate(NOW_SIZE).put(VERSION).put((byte) p.isDay).putInt((int) p.timestamp)
                .putShort((short) p.id).putShort((short) p.temp).putShort((short) p.feelsLike)
                .putShort((short) NONE) // OWM's current weather has no uv
                .array();
    }

    /**
     * The steps that have not ended, always {@link #STEPS} of them, those that are not there at the end.
     * The forecast begins with the next step; the one that is running has the values of now.
     */
    static byte[][] hours(@Nullable ForecastResponseModel forecast, @Nullable WeatherResponseModel now, long nowS) {
        Point[] steps = new Point[STEPS];
        int count = 0;
        List[] list = forecast == null ? null : forecast.getList();
        if (list != null) {
            for (List entry : list) {
                Point p = point(entry);
                if (p == null || p.timestamp + STEP_S <= nowS || count == STEPS)
                    continue;
                if (count == 0) {
                    Point current = point(now);
                    if (current != null && p.timestamp > nowS && p.timestamp - STEP_S <= nowS
                            && current.timestamp + STEP_S > nowS)
                        steps[count++] = current.at(p.timestamp - STEP_S);
                } else if (p.timestamp <= steps[count - 1].timestamp) {
                    continue;
                }
                steps[count++] = p;
            }
        }
        byte[][] values = new byte[STEPS][];
        for (int i = 0; i < STEPS; i++) {
            Point p = steps[i] != null ? steps[i] : new Point(0, NONE, NO_DAY, NONE, NONE);
            values[i] = ByteBuffer.allocate(STEP_SIZE).put(VERSION).put((byte) i).put((byte) p.isDay)
                    .putInt((int) p.timestamp).putShort((short) p.id).putShort((short) p.temp)
                    .putShort((short) p.feelsLike).array();
        }
        return values;
    }

    @Nullable
    private static Point point(@Nullable WeatherResponseModel r) {
        long dt = r == null ? 0 : seconds(r.getDt());
        if (dt == 0)
            return null;
        long sunrise = r.getSys() == null ? 0 : seconds(r.getSys().getSunrise());
        long sunset = r.getSys() == null ? 0 : seconds(r.getSys().getSunset());
        int isDay = sunrise != 0 && sunset > sunrise ? (dt >= sunrise && dt < sunset ? 1 : 0) : dayOfIcon(r.getWeather());
        return point(dt, isDay, r.getWeather(), r.getMain());
    }

    @Nullable
    private static Point point(@Nullable List entry) {
        long dt = entry == null ? 0 : seconds(entry.getDt());
        if (dt == 0)
            return null;
        String pod = entry.getSys() == null ? null : entry.getSys().getPod();
        int isDay = "d".equals(pod) ? 1 : "n".equals(pod) ? 0 : dayOfIcon(entry.getWeather());
        return point(dt, isDay, entry.getWeather(), entry.getMain());
    }

    private static Point point(long dt, int isDay, @Nullable Weather[] weather, @Nullable Main main) {
        Weather first = weather == null || weather.length == 0 ? null : weather[0];
        return new Point(dt, first == null ? NONE : scaled(first.getId(), 1, 200, 999), isDay,
                main == null ? NONE : scaled(main.getTemp(), 10, TEMP_MIN, TEMP_MAX),
                main == null ? NONE : scaled(main.getFeels_like(), 10, TEMP_MIN, TEMP_MAX));
    }

    /** 10d, 10n */
    private static int dayOfIcon(@Nullable Weather[] weather) {
        String icon = weather == null || weather.length == 0 || weather[0] == null ? null : weather[0].getIcon();
        if (icon == null)
            return NO_DAY;
        return icon.endsWith("d") ? 1 : icon.endsWith("n") ? 0 : NO_DAY;
    }

    /** 0 if it is not a time that the watch can keep as an int */
    private static long seconds(@Nullable String text) {
        try {
            long value = text == null ? 0 : Long.parseLong(text);
            return value > 0 && value <= Integer.MAX_VALUE ? value : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int scaled(@Nullable String text, int factor, int min, int max) {
        try {
            double value = text == null ? Double.NaN : Double.parseDouble(text) * factor;
            return value >= min && value <= max ? (int) Math.round(value) : NONE;
        } catch (NumberFormatException e) {
            return NONE;
        }
    }
}
