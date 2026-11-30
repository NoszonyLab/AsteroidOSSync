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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class MuxTest {
    private final Random mRandom = new Random(1);
    private final List<MuxStream> mIncoming = new ArrayList<>();
    private final List<String> mLog = new ArrayList<>();
    private Watch mWatch = new Watch();
    private Session mSession = session(2048);
    private Mux mMux = mSession.mux;

    private Session session(int mtu) {
        return new Session(mtu, 0, new Mux.Events() {
            @Override
            public void online() {
                mLog.add("online");
            }

            @Override
            public void incoming(MuxStream stream, byte[] address, int port, long bytes) {
                mIncoming.add(stream);
                mLog.add("incoming " + stream.kind + " " + (address == null ? bytes : Arrays.toString(address) + ":" + port));
                stream.end = new LogEnd();
            }

            @Override
            public void dns(int id, byte[] query) {
                mLog.add("dns " + id + " " + query.length);
            }

            @Override
            public void pong(long cookie) {
                mLog.add("pong " + cookie);
            }
        }, (path, type, data) -> mLog.add("control " + type));
    }

    private void reset(int mtu) {
        mSession = session(mtu);
        mMux = mSession.mux;
    }

    private class LogEnd implements StreamEnd {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        int take = Integer.MAX_VALUE;

        @Override
        public int write(byte[] data, int off, int len) {
            int n = take < 0 ? -1 : Math.min(take, len);
            if (n > 0) got.write(data, off, n);
            return n;
        }

        @Override
        public void fin() {
            mLog.add("fin");
        }

        @Override
        public void datagram(byte[] data) {
            mLog.add("datagram " + data.length);
        }

        @Override
        public void opened(int code) {
            mLog.add("opened " + code);
        }

        @Override
        public void closed(int code) {
            mLog.add("closed " + code);
        }
    }

    private void input() throws ProtocolException {
        byte[] r = mWatch.record();
        mSession.input(Session.PATH_LE, r, r.length);
    }

    private List<Watch.Frame> output() throws ProtocolException {
        List<Watch.Frame> out = new ArrayList<>();
        for (byte[] r; (r = mSession.output(Session.PATH_LE)) != null; ) out.addAll(mWatch.read(r, r.length));
        return out;
    }

    private void fresh() throws ProtocolException {
        mWatch = new Watch();
        reset(2048);
        mIncoming.clear();
        mWatch.hello(65536, 32);
        input();
        output();
        mLog.clear();
    }

    private MuxStream opened() throws ProtocolException {
        fresh();
        mWatch.open(KIND_TCP, 1, 80, 1, 2, 3, 4);
        input();
        MuxStream s = mIncoming.get(0);
        s.accept();
        assertEquals(OPEN_OK, output().get(0).type);
        return s;
    }

    private void dies(String why) {
        try {
            input();
            fail("survived, not: " + why);
        } catch (ProtocolException e) {
            assertEquals(why, e.getMessage());
        }
    }

    private static byte pattern(int i, int salt) {
        return (byte) (i * 7 + (i >> 8) + salt);
    }

    /** Streams in both directions, with ends and a watch of random speed */
    @Test
    public void transfers() throws Exception {
        for (int round = 0; round < 10; round++) {
            fresh();
            int n = 20, size = 20000 + mRandom.nextInt(60000);
            int[] sent = new int[n], got = new int[n], window = new int[n], unacked = new int[n], local = new int[n];
            boolean[] finSent = new boolean[n], finGot = new boolean[n], closed = new boolean[n];
            for (int i = 0; i < n; i++) mWatch.open(KIND_TCP, 2 * i + 1, 80, 1, 2, 3, 4);
            input();
            Arrays.fill(window, WINDOW_SIZE);
            int[] received = new int[n];
            for (int i = 0; i < n; i++) {
                int k = i;
                MuxStream s = mIncoming.get(i);
                s.end = new StreamEnd() {
                    @Override
                    public int write(byte[] data, int off, int len) {
                        int w = mRandom.nextInt(len + 1);
                        for (int j = 0; j < w; j++) assertEquals(pattern(received[k]++, 3), data[off + j]);
                        return w;
                    }

                    @Override
                    public int read(byte[] out, int off, int len) {
                        if (local[k] == size) return -1;
                        if (mRandom.nextInt(4) == 0) return 0;
                        int r = 1 + mRandom.nextInt(Math.min(len, size - local[k]));
                        for (int j = 0; j < r; j++) out[off + j] = pattern(local[k]++, 5);
                        return r;
                    }

                    @Override
                    public void closed(int code) {
                        assertEquals(OK, code);
                        assertFalse(closed[k]);
                        closed[k] = true;
                    }
                };
                s.accept();
            }
            int left = n, steps = 0;
            while (left > 0) {
                assertTrue(++steps < 100000);
                byte[] r = mSession.output(Session.PATH_LE);
                if (r != null)
                    for (Watch.Frame f : mWatch.read(r, r.length)) {
                        int k = f.id / 2;
                        if (f.type == DATA) {
                            assertTrue(f.data.length <= MAX_DATA);
                            for (byte b : f.data) assertEquals(pattern(got[k]++, 5), b);
                            unacked[k] += f.data.length;
                            assertTrue(unacked[k] <= 65536);
                        } else if (f.type == WINDOW) {
                            window[k] += get32(f.data, 0);
                            assertTrue(window[k] <= WINDOW_SIZE);
                        } else if (f.type == FIN) {
                            assertFalse(finGot[k]);
                            finGot[k] = true;
                        } else {
                            assertEquals(OPEN_OK, f.type);
                        }
                    }
                for (int k = 0; k < n && mWatch.size() < 900; k++) {
                    if (unacked[k] > 0 && mRandom.nextInt(3) == 0) {
                        mWatch.window(2 * k + 1, unacked[k]);
                        unacked[k] = 0;
                    }
                    int len = Math.min(Math.min(1 + mRandom.nextInt(900), window[k]), size - sent[k]);
                    if (len > 0) {
                        byte[] d = new byte[len];
                        for (int j = 0; j < len; j++) d[j] = pattern(sent[k]++, 3);
                        window[k] -= len;
                        mWatch.frame(DATA, 2 * k + 1, d);
                    } else if (sent[k] == size && !finSent[k]) {
                        finSent[k] = true;
                        mWatch.frame(FIN, 2 * k + 1);
                    }
                }
                if (!mWatch.isEmpty()) input();
                left = 0;
                for (MuxStream s : new ArrayList<>(mMux.streams())) {
                    left++;
                    s.readable();
                    s.writable();
                }
            }
            for (int k = 0; k < n; k++) {
                assertTrue(closed[k] && finGot[k]);
                assertEquals(size, received[k]);
                assertEquals(size, got[k]);
            }
        }
    }

    @Test
    public void violations() throws Exception {
        mWatch.frame(PING, 0, new byte[8]);
        dies("no hello");
        mWatch = new Watch();
        reset(2048);
        mWatch.frame(HELLO, 0, (byte) 2, (byte) 0, (byte) 1, (byte) 0, (byte) 0, (byte) 0, (byte) 1);
        dies("other version");
        mWatch = new Watch();
        reset(2048);
        mWatch.hello(0, 1);
        dies("bad hello");
        fresh();
        mWatch.hello(1, 1);
        dies("unknown frame");
        opened();
        ((LogEnd) mIncoming.get(0).end).take = 0;
        for (int i = 0; i < WINDOW_SIZE; i += 1024) {
            mWatch.frame(DATA, 1, new byte[1024]);
            input();
        }
        mWatch.frame(DATA, 1, new byte[1]);
        dies("window exceeded");
        fresh();
        mWatch.open(KIND_TCP, 1, 80, 1, 2, 3, 4).frame(DATA, 1, new byte[1]);
        dies("data before the stream is open");
        opened();
        mWatch.frame(FIN, 1).frame(FIN, 1);
        dies("bad end");
        opened();
        mWatch.window(1, -1);
        dies("window overflow");
        opened();
        mWatch.frame(DATA, 1);
        dies("bad length");
        opened();
        mWatch.frame(DATA, 1, new byte[1025]);
        dies("bad length");
        opened();
        mWatch.frame(DGRAM, 1, new byte[10]);
        dies("datagram on a stream");
        opened();
        mWatch.frame(OPEN_OK, 1);
        dies("opened twice");
        opened();
        mWatch.open(KIND_TCP, 1, 80, 1, 2, 3, 4);
        dies("bad stream id");
        fresh();
        mWatch.open(KIND_TCP, 2, 80, 1, 2, 3, 4);
        dies("bad stream id");
        fresh();
        mWatch.frame(0x50, 0);
        dies("unknown frame");
        fresh();
        mWatch.frame(0x80, 0, new byte[3]);
        input();
        mWatch.frame(CLOSE, 0, new byte[1]);
        dies("closed by the watch");
        fresh();
        byte[] r = mWatch.frame(PING, 0, new byte[8]).record();
        r[0] = 0;
        r[1] = 12;
        try {
            mSession.input(Session.PATH_LE, r, 16);
            fail();
        } catch (ProtocolException e) {
            assertEquals("truncated frame", e.getMessage());
        }
    }

    /** A larger window is granted to streams that are open, and to no others */
    @Test
    public void windowGrows() throws Exception {
        fresh();
        mMux.setWindow(WINDOW_FAST);
        mWatch.open(KIND_TCP, 1, 80, 1, 2, 3, 4).open(KIND_UDP, 3, 80, 1, 2, 3, 4);
        input();
        assertTrue(output().isEmpty());
        mIncoming.get(0).accept();
        mIncoming.get(1).accept();
        List<Watch.Frame> f = output();
        assertEquals(3, f.size());
        assertEquals(WINDOW, f.get(2).type);
        assertEquals(WINDOW_FAST - WINDOW_SIZE, get32(f.get(2).data, 0));
        // and shrinks by not being granted again
        mMux.setWindow(WINDOW_SIZE);
        for (int i = 0; i < 50; i++) {
            mWatch.frame(DATA, 1, new byte[1024]);
            input();
        }
        assertTrue(output().isEmpty());
        for (int i = 0; i < 6; i++) {
            mWatch.frame(DATA, 1, new byte[1024]);
            input();
        }
        f = output();
        assertEquals(WINDOW_SIZE / 2, get32(f.get(0).data, 0));
    }

    @Test
    public void lostRecord() throws Exception {
        fresh();
        mWatch.frame(PING, 0, new byte[8]).record();
        mWatch.frame(PING, 0, new byte[8]);
        dies("record lost");
    }

    @Test
    public void opens() throws Exception {
        fresh();
        mWatch.open(KIND_TCP, 1, 443, 1, 2, 3, 4).open(KIND_UDP, 3, 53, 0x20, 1, 0xd, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
                .openTest(KIND_SOURCE, 5, -1);
        input();
        assertEquals(Arrays.asList("incoming 1 [1, 2, 3, 4]:443",
                "incoming 2 [32, 1, 13, -72, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]:53", "incoming 3 4294967295"), mLog);
        // no port, no such kind, odd addresses
        fresh();
        mWatch.open(KIND_TCP, 1, 0, 1, 2, 3, 4).open(9, 3, 80, 1, 2, 3, 4).open(KIND_TCP, 5, 80, 1, 2, 3)
                .frame(OPEN, 7).frame(OPEN, 9, (byte) KIND_SINK);
        input();
        assertTrue(mLog.isEmpty());
        List<Watch.Frame> f = output();
        assertEquals(5, f.size());
        for (Watch.Frame x : f) assertTrue(x.type == OPEN_FAIL && x.data[0] == DENIED);
        // the limit
        fresh();
        for (int i = 0; i < STREAMS + 1; i++) mWatch.open(KIND_UDP, 2 * i + 1, 80, 1, 2, 3, 4);
        input();
        f = output();
        assertEquals(1, f.size());
        assertEquals(LIMIT, f.get(0).data[0]);
    }

    @Test
    public void endings() throws Exception {
        MuxStream s = opened();
        mWatch.frame(RESET, 1, (byte) ABORT).frame(DATA, 1, new byte[3]);
        input();
        assertEquals(Arrays.asList("incoming 1 [1, 2, 3, 4]:80", "closed 7"), mLog);
        s.reset(ABORT);
        assertTrue(output().isEmpty());

        opened();
        ((LogEnd) mIncoming.get(0).end).take = -1;
        mWatch.frame(DATA, 1, new byte[3]).frame(DATA, 1, new byte[3]);
        input();
        assertEquals("closed 7", mLog.get(1));
        assertEquals(2, mLog.size());
        assertEquals(RESET, output().get(0).type);

        s = opened();
        s.refuse(REFUSED); // too late
        assertTrue(s.live);
        mMux.shutdown(LINK);
        assertEquals("closed 8", mLog.get(mLog.size() - 1));
        assertTrue(mMux.streams().isEmpty());
        assertNull(mMux.openTest(KIND_SINK, 1, new LogEnd()));

        fresh();
        MuxStream t = mMux.openTest(KIND_SINK, 5, new LogEnd());
        assertNotNull(t);
        assertEquals(0, t.id % 2);
        assertEquals(OPEN, output().get(0).type);
        mWatch.frame(OPEN_FAIL, t.id, (byte) DENIED);
        input();
        assertEquals("opened 4", mLog.get(0));
        assertFalse(t.live);
    }

    @Test
    public void smallMtu() throws Exception {
        mWatch = new Watch();
        reset(512);
        mWatch.hello(65536, 32);
        input();
        output();
        assertFalse(mMux.dnsReply(1, new byte[504]));
        assertTrue(mMux.dnsReply(2, new byte[503]));
        byte[] r = mSession.output(Session.PATH_LE);
        assertEquals(512, r.length);
        assertNull(mSession.output(Session.PATH_LE));
    }

    /** What nobody reads must not grow without end */
    @Test
    public void floods() throws Exception {
        fresh();
        for (int i = 0; i < 20000; i++) {
            mWatch.frame(PING, 0, new byte[8]);
            input();
        }
        int n = output().size();
        assertTrue("" + n, n > 100 && n < 5000);
        fresh();
        try {
            for (int i = 0; i < 20000; i++) {
                mWatch.frame(OPEN, 1);
                input();
            }
            fail();
        } catch (ProtocolException e) {
            assertEquals("control queue full", e.getMessage());
        }
    }

    /** Anything at all ends in an exception or not at all */
    @Test
    public void fuzz() throws Exception {
        for (int round = 0; round < 60000; round++) {
            fresh();
            for (int i = 0; i < 4; i++) {
                int type = mRandom.nextInt(18);
                byte[] d = new byte[mRandom.nextInt(mRandom.nextBoolean() ? 10 : 1100)];
                mRandom.nextBytes(d);
                if (type == OPEN && d.length > 3) {
                    d[0] = (byte) mRandom.nextInt(5);
                    d[3] = 4;
                }
                mWatch.frame(type, mRandom.nextInt(6), d);
                if (mRandom.nextInt(3) == 0 && !mIncoming.isEmpty())
                    mIncoming.get(mRandom.nextInt(mIncoming.size())).accept();
            }
            byte[] r = mWatch.record();
            for (int i = mRandom.nextInt(3); i > 0; i--) r[mRandom.nextInt(r.length)] = (byte) mRandom.nextInt();
            try {
                for (int at = 0, n; at < r.length; at += n) {
                    n = Math.min(1 + mRandom.nextInt(400), r.length - at);
                    mSession.input(Session.PATH_LE, Arrays.copyOfRange(r, at, at + n), n);
                    for (MuxStream s : new ArrayList<>(mMux.streams())) {
                        if (mRandom.nextBoolean()) s.readable();
                        if (mRandom.nextBoolean()) s.writable();
                    }
                    while (mSession.output(Session.PATH_LE) != null) ;
                }
            } catch (ProtocolException ignored) {
            }
            mMux.shutdown(LINK);
        }
    }
}
