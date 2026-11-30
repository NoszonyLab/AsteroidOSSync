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

import static org.asteroidos.sync.internet.Protocol.*;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Records as the watch writes them, frames as it reads them */
final class Watch {
    static final class Frame {
        /** Negative for what is for the session */
        int type, id;
        byte[] data;
    }

    private final ByteArrayOutputStream mFrames = new ByteArrayOutputStream();
    private final ByteArrayOutputStream mIn = new ByteArrayOutputStream();
    private int mSeq, mRxSeq;
    /** All that has come, of all streams */
    final ByteArrayOutputStream data = new ByteArrayOutputStream();
    /** Records may come twice */
    boolean again;

    Watch frame(int type, int id, byte... data) {
        mFrames.write(type);
        mFrames.write(id >> 8);
        mFrames.write(id);
        mFrames.write(data.length >> 8);
        mFrames.write(data.length);
        mFrames.write(data, 0, data.length);
        return this;
    }

    Watch hello(int window, int streams) {
        byte[] p = new byte[7];
        p[0] = VERSION;
        put32(p, 1, window);
        put16(p, 5, streams);
        return frame(HELLO, 0, p);
    }

    Watch window(int id, int n) {
        byte[] p = new byte[4];
        put32(p, 0, n);
        return frame(WINDOW, id, p);
    }

    Watch open(int kind, int id, int port, int... address) {
        byte[] p = new byte[4 + address.length];
        p[0] = (byte) kind;
        put16(p, 1, port);
        p[3] = (byte) address.length;
        for (int i = 0; i < address.length; i++) p[4 + i] = (byte) address[i];
        return frame(OPEN, id, p);
    }

    Watch openTest(int kind, int id, int bytes) {
        byte[] p = new byte[5];
        p[0] = (byte) kind;
        put32(p, 1, bytes);
        return frame(OPEN, id, p);
    }

    /** A record for the session itself; confirms everything so far */
    byte[] control(int type, byte... data) {
        byte[] r = new byte[5 + data.length];
        put16(r, 0, RECORD_CONTROL | (1 + data.length));
        put16(r, 2, mRxSeq);
        r[4] = (byte) type;
        System.arraycopy(data, 0, r, 5, data.length);
        return r;
    }

    /** One record with the frames so far */
    byte[] record() {
        byte[] f = mFrames.toByteArray();
        byte[] r = new byte[4 + f.length];
        mFrames.reset();
        put16(r, 0, f.length);
        put16(r, 2, mSeq++);
        System.arraycopy(f, 0, r, 4, f.length);
        return r;
    }

    boolean isEmpty() {
        return mFrames.size() == 0;
    }

    int size() {
        return mFrames.size();
    }

    /** The frames of the records that are complete */
    List<Frame> read(byte[] data, int len) {
        List<Frame> out = new ArrayList<>();
        mIn.write(data, 0, len);
        byte[] p = mIn.toByteArray();
        int at = 0;
        while (p.length - at >= 4 && p.length - at >= 4 + (get16(p, at) & ~RECORD_CONTROL)) {
            int end = at + 4 + (get16(p, at) & ~RECORD_CONTROL);
            if ((get16(p, at) & RECORD_CONTROL) != 0) {
                Frame f = new Frame();
                f.type = -p[at + 4];
                f.data = java.util.Arrays.copyOfRange(p, at + 5, end);
                out.add(f);
                at = end;
                continue;
            }
            if (get16(p, at + 2) != (mRxSeq & 0xffff) && again) {
                at = end;
                continue;
            }
            assertEquals(mRxSeq++ & 0xffff, get16(p, at + 2));
            for (at += 4; at < end; ) {
                Frame f = new Frame();
                f.type = p[at];
                f.id = get16(p, at + 1);
                f.data = java.util.Arrays.copyOfRange(p, at + 5, at + 5 + get16(p, at + 3));
                at += 5 + f.data.length;
                out.add(f);
                if (f.type == DATA) this.data.write(f.data, 0, f.data.length);
            }
            assertEquals(end, at);
        }
        mIn.reset();
        mIn.write(p, at, p.length - at);
        return out;
    }
}
