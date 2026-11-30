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

import static org.asteroidos.sync.internet.Session.PATH_FAST;
import static org.asteroidos.sync.internet.Session.PATH_LE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Random;

/** Two sessions over a slow path and a fast one that breaks at any byte */
public class SessionTest {
    private final Random mRandom = new Random(1);
    private final Session[] mSide = new Session[2];
    private final long[] mNext = new long[2], mExpect = new long[2];
    private final ByteArrayOutputStream[] mLe = new ByteArrayOutputStream[2], mFast = new ByteArrayOutputStream[2];
    private final byte[][] mHeld = new byte[4][];
    private boolean mOpen;

    private Session session(int side) {
        return new Session(1024, 1, new Mux.Events() {
            @Override
            public void online() {
            }

            @Override
            public void incoming(MuxStream stream, byte[] address, int port, long bytes) {
            }

            @Override
            public void dns(int id, byte[] query) {
            }

            @Override
            public void pong(long cookie) {
                assertEquals(mExpect[side]++, cookie); // each once and in order
            }
        }, (path, type, data) -> {
            if (type == Protocol.CONTROL_RESUME) mOpen = false;
        });
    }

    private void send(int side, int path, ByteArrayOutputStream to) throws ProtocolException {
        int slot = 2 * side + path;
        if (mHeld[slot] == null) mHeld[slot] = mSide[side].output(path);
        byte[] r = mHeld[slot];
        if (r == null) return;
        int n = path == PATH_LE ? r.length : 1 + mRandom.nextInt(r.length);
        to.write(r, 0, n);
        mHeld[slot] = n == r.length ? null : Arrays.copyOfRange(r, n, r.length);
    }

    private void receive(int side, int path, ByteArrayOutputStream from) throws ProtocolException {
        byte[] all = from.toByteArray();
        if (all.length == 0) return;
        int n = 1 + mRandom.nextInt(Math.min(all.length, 3000));
        from.reset();
        from.write(all, n, all.length - n);
        mSide[side].input(path, Arrays.copyOf(all, n), n);
    }

    @Test
    public void everyRecordOnce() throws Exception {
        int ups = 0, downs = 0, resent = 0;
        for (int round = 0; round < 8; round++) {
            boolean[] knows = {true, true};
            int attempt = 0;
            mOpen = false;
            Arrays.fill(mHeld, null);
            for (int i = 0; i < 2; i++) {
                mSide[i] = session(i);
                mLe[i] = new ByteArrayOutputStream();
                mFast[i] = new ByteArrayOutputStream();
                mNext[i] = mExpect[i] = 0;
            }
            for (int step = 0; step < 40000 || mExpect[0] < mNext[0] || mExpect[1] < mNext[1]; step++) {
                boolean busy = step < 40000;
                assertTrue(step < 1000000);
                for (int i = 0; i < 2; i++)
                    if (busy && mRandom.nextBoolean() && mSide[i].mux.ping(mNext[i])) mNext[i]++;
                boolean idle = true;
                for (int i = 0; i < 2; i++) idle &= knows[i] && !mSide[i].isFast() && !mSide[i].isResuming();
                if (busy && !mOpen && idle && mRandom.nextInt(300) == 0) {
                    attempt = attempt % 255 + 1;
                    for (int i = 0; i < 2; i++) {
                        mSide[i].setAttempt(attempt);
                        mSide[i].fastOpen();
                        mSide[i].fastUp();
                        mFast[i].reset();
                        mHeld[2 * i + PATH_FAST] = null;
                    }
                    mOpen = true;
                    ups++;
                }
                if (mOpen && mRandom.nextInt(busy ? 1000 : 60) == 0) {
                    mOpen = false;
                    knows[0] = knows[1] = false;
                    downs++;
                }
                for (int i = 0; i < 2; i++)
                    if (!mOpen && !knows[i] && mRandom.nextInt(20) == 0) {
                        knows[i] = true;
                        mSide[i].fastDown();
                    }
                if (mRandom.nextInt(3) == 0)
                    for (int i = 0; i < 2; i++) {
                        send(i, PATH_LE, mLe[i]);
                        receive(1 - i, PATH_LE, mLe[i]);
                    }
                for (int i = 0; i < 2 && mOpen; i++) {
                    send(i, PATH_FAST, mFast[i]);
                    receive(1 - i, PATH_FAST, mFast[i]);
                }
            }
            resent += mSide[0].resent + mSide[1].resent;
        }
        assertTrue(ups > 50 && downs > 50 && resent > 50);
    }

    @Test
    public void tooMuchAhead() throws Exception {
        Session s = session(0);
        s.setAttempt(1);
        s.fastUp();
        byte[] r = new byte[Protocol.RECORD_HEADER + 1000];
        Protocol.put16(r, 0, 1000);
        for (int i = 1; i < 1000; i++) {
            Protocol.put16(r, 2, i);
            try {
                s.input(PATH_FAST, r, r.length);
            } catch (ProtocolException e) {
                assertEquals("too much ahead", e.getMessage());
                assertTrue(i > 100 && i < 200);
                return;
            }
        }
        fail();
    }

    /** Anything on both paths ends in an exception or not at all */
    @Test
    public void fuzz() {
        for (int round = 0; round < 100000; round++) {
            Session s = session(0);
            if (mRandom.nextBoolean()) s.setAttempt(1);
            if (mRandom.nextBoolean()) s.fastUp();
            try {
                for (int i = 0; i < 6; i++) {
                    byte[] r = new byte[4 + 1 + mRandom.nextInt(40)];
                    mRandom.nextBytes(r);
                    Protocol.put16(r, 0, (mRandom.nextBoolean() ? Protocol.RECORD_CONTROL : 0) | (r.length - 4));
                    Protocol.put16(r, 2, mRandom.nextInt(3));
                    r[4] = (byte) mRandom.nextInt(20);
                    s.input(mRandom.nextInt(2), r, mRandom.nextInt(8) == 0 ? mRandom.nextInt(r.length) : r.length);
                    if (mRandom.nextInt(5) == 0) s.fastDown();
                    s.output(mRandom.nextInt(2));
                }
            } catch (ProtocolException ignored) {
            }
        }
    }
}
