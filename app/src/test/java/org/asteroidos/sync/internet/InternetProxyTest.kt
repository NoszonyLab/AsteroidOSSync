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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The proxy with real sockets, and a watch at the other end of a pipe */
public class InternetProxyTest {
    private final Watch mWatch = new Watch();
    private final PipedInputStream mToPhone = new PipedInputStream(1 << 16);
    private final LinkedBlockingQueue<byte[]> mFromPhone = new LinkedBlockingQueue<>();
    private final List<Watch.Frame> mFrames = new ArrayList<>();
    private final CountDownLatch mEnded = new CountDownLatch(1);
    private final LinkedBlockingQueue<Boolean> mActivity = new LinkedBlockingQueue<>();
    private PipedOutputStream mPipe;
    private ServerSocket mServer;
    private InternetProxy mProxy;
    private volatile boolean mAllowed = true, mNet = true, mMetered;
    private volatile long mRemaining = 1 << 20;
    private volatile byte[] mAnswer;
    private volatile Throwable mCause;
    private volatile boolean mFastAllowed = true, mSaving;
    private volatile FastPath.Listener mFastListener;
    private final FastPath mFastPath = new FastPath() {
        @Override
        public boolean isAllowed() {
            return mFastAllowed;
        }

        @Override
        public boolean isPowerSaving() {
            return mSaving;
        }

        @Override
        public boolean open(Listener listener) {
            mFastListener = listener;
            return true;
        }

        @Override
        public int channel() {
            return 7;
        }

        @Override
        public void close() {
            mFastListener = null;
        }
    };

    @Before
    public void start() throws Exception {
        mPipe = new PipedOutputStream(mToPhone);
        mServer = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        mProxy = new InternetProxy(new Transport() {
            @Override
            public int read(byte[] buf) throws IOException {
                return mToPhone.read(buf);
            }

            @Override
            public void write(byte[] data) {
                mFromPhone.add(data);
            }

            @Override
            public int mtu() {
                return 2048;
            }

            @Override
            public void close() throws IOException {
                mPipe.close();
            }
        }, new Uplink() {
            @Override
            public boolean isOnline() {
                return mNet;
            }

            @Override
            public boolean isMetered() {
                return mMetered;
            }

            @Override
            public long remaining() {
                return mRemaining;
            }

            @Override
            public synchronized void used(int bytes, boolean metered) {
                if (metered) mRemaining -= bytes;
            }

            @Override
            public void resolve(byte[] query, Answer answer) {
                answer.onAnswer(mAnswer);
                answer.onAnswer(mAnswer); // a resolver that calls twice does no harm
            }
        }, new AddressPolicy(new AddressPolicy.Settings() {
            @Override
            public boolean allowLan() {
                return false;
            }

            @Override
            public boolean isOwn(InetAddress address) {
                return false;
            }
        }) {
            @Override
            public boolean isAllowed(InetAddress a) {
                return mAllowed;
            }
        }, mFastPath, new InternetProxy.Listener() {
            @Override
            public void onOnline() {
            }

            @Override
            public void onActive(boolean active) {
                mActivity.add(active);
            }

            @Override
            public void onEnded(Throwable cause) {
                mCause = cause;
                mEnded.countDown();
            }
        });
        mProxy.start();
        mWatch.hello(65536, 32);
        send();
        assertNotNull(next(HELLO));
    }

    @After
    public void stop() throws Exception {
        mProxy.stop();
        assertTrue(mEnded.await(5, TimeUnit.SECONDS));
        mServer.close();
    }

    private void send() throws IOException {
        mPipe.write(mWatch.record());
        mPipe.flush();
    }

    /** The next frame of this type; null if it does not come */
    private Watch.Frame next(int type) throws Exception {
        return next(type, 5);
    }

    private Watch.Frame next(int type, int seconds) throws Exception {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (true) {
            while (!mFrames.isEmpty()) {
                Watch.Frame f = mFrames.remove(0);
                if (f.type == type) return f;
            }
            byte[] r = mFromPhone.poll(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (r == null) return null;
            mFrames.addAll(mWatch.read(r, r.length));
        }
    }

    private Socket connect(int id) throws Exception {
        mWatch.open(KIND_TCP, id, mServer.getLocalPort(), 127, 0, 0, 1);
        send();
        Socket s = mServer.accept();
        assertNotNull(next(OPEN_OK));
        return s;
    }

    @Test
    public void bothWays() throws Exception {
        Socket s = connect(1);
        mWatch.frame(DATA, 1, "question".getBytes()).frame(FIN, 1);
        send();
        byte[] buf = new byte[100];
        assertEquals(8, s.getInputStream().read(buf));
        assertEquals(-1, s.getInputStream().read(buf));
        byte[] big = new byte[200000];
        new java.util.Random(1).nextBytes(big);
        Thread t = new Thread(() -> {
            try {
                s.getOutputStream().write(big);
                s.close();
            } catch (IOException ignored) {
            }
        });
        t.start();
        ByteArrayOutputStream got = new ByteArrayOutputStream();
        while (got.size() < big.length) {
            Watch.Frame f = next(DATA);
            assertNotNull(f);
            got.write(f.data);
            mWatch.window(1, f.data.length);
            send();
        }
        assertNotNull(next(FIN));
        org.junit.Assert.assertArrayEquals(big, got.toByteArray());
        t.join();
        assertEquals(Boolean.TRUE, mActivity.poll());
        // the radio is let go of when nothing happens any more
        assertEquals(Boolean.FALSE, mActivity.poll(8, TimeUnit.SECONDS));
    }

    /** A server that sends more than the watch takes waits */
    @Test
    public void window() throws Exception {
        Socket s = connect(1);
        new Thread(() -> {
            try {
                s.getOutputStream().write(new byte[4 << 20]);
            } catch (IOException ignored) {
            }
        }).start();
        Thread.sleep(1500);
        int n = 0;
        for (byte[] r; (r = mFromPhone.poll()) != null; )
            for (Watch.Frame f : mWatch.read(r, r.length))
                if (f.type == DATA) n += f.data.length;
        assertEquals(65536, n);
    }

    @Test
    public void refusals() throws Exception {
        int port;
        try (ServerSocket unused = new ServerSocket(0)) {
            port = unused.getLocalPort();
        }
        mWatch.open(KIND_TCP, 1, port, 127, 0, 0, 1);
        send();
        assertEquals(REFUSED, next(OPEN_FAIL).data[0]);
        mAllowed = false;
        mWatch.open(KIND_TCP, 3, port, 127, 0, 0, 1).open(KIND_UDP, 5, port, 127, 0, 0, 1);
        send();
        assertEquals(DENIED, next(OPEN_FAIL).data[0]);
        assertEquals(DENIED, next(OPEN_FAIL).data[0]);
        mAllowed = true;
        mNet = false;
        mWatch.open(KIND_TCP, 7, port, 127, 0, 0, 1);
        send();
        assertEquals(UNREACHABLE, next(OPEN_FAIL).data[0]);
        mNet = true;
        mMetered = true;
        mRemaining = 0;
        mWatch.open(KIND_TCP, 9, port, 127, 0, 0, 1);
        send();
        assertEquals(POLICY_ONLINE | POLICY_METERED, next(POLICY).data[0]);
        assertEquals(QUOTA, next(OPEN_FAIL).data[0]);
    }

    /** The limit counts in the middle of a transfer as well */
    @Test
    public void quota() throws Exception {
        mMetered = true;
        mRemaining = 20000;
        Socket s = connect(1);
        new Thread(() -> {
            try {
                s.getOutputStream().write(new byte[1 << 20]);
            } catch (IOException ignored) {
            }
        }).start();
        assertNotNull(next(RESET));
        assertTrue("" + mRemaining, mRemaining > -MAX_DATA);
    }

    @Test
    public void serverGoesAway() throws Exception {
        Socket s = connect(1);
        s.setSoLinger(true, 0);
        s.close();
        assertNotNull(next(RESET));
    }

    /** Servers are told when the link to the watch breaks */
    @Test
    public void linkDrops() throws Exception {
        Socket s = connect(1);
        mPipe.close();
        assertTrue(mEnded.await(5, TimeUnit.SECONDS));
        assertNotNull(mCause);
        s.setSoTimeout(5000);
        try {
            assertEquals(-1, s.getInputStream().read());
        } catch (java.net.SocketException ignored) {
            // reset
        }
    }

    @Test
    public void protocolErrorEnds() throws Exception {
        mWatch.frame(0x50, 0);
        send();
        assertTrue(mEnded.await(5, TimeUnit.SECONDS));
        assertEquals("unknown frame", mCause.getMessage());
    }

    @Test
    public void dns() throws Exception {
        byte[] query = new byte[30];
        query[0] = 0x12;
        query[1] = 0x34;
        mAnswer = new byte[300];
        mWatch.frame(DNS, 9, query);
        send();
        Watch.Frame f = next(DNS_REPLY);
        assertEquals(9, f.id);
        assertEquals(300, f.data.length);
        assertEquals(0x12, f.data[0]);
        // too long for a packet
        mAnswer = new byte[3000];
        mWatch.frame(DNS, 10, query);
        send();
        f = next(DNS_REPLY);
        assertEquals(12, f.data.length);
        assertEquals(2, f.data[2] & 2);
        // no answer
        mAnswer = null;
        mWatch.frame(DNS, 11, query);
        send();
        f = next(DNS_REPLY);
        assertEquals(11, f.id);
        assertEquals(2, f.data[3] & 15);
        assertEquals(0x34, f.data[1]);
    }

    @Test
    public void speedTests() throws Exception {
        mWatch.openTest(KIND_SOURCE, 1, 5000);
        send();
        int n = 0;
        while (n < 5000) n += next(DATA).data.length;
        assertNotNull(next(FIN));
        mWatch.frame(FIN, 1).openTest(KIND_SINK, 3, 3000);
        send();
        assertNotNull(next(OPEN_OK));
        mWatch.frame(DATA, 3, new byte[1000]).frame(FIN, 3);
        send();
        assertNotNull(next(FIN));
        mWatch.openTest(KIND_SOURCE, 5, -1);
        send();
        assertEquals(DENIED, next(OPEN_FAIL).data[0]);

        LinkedBlockingQueue<Long> result = new LinkedBlockingQueue<>();
        mProxy.speed(true, 2500, (bytes, ms) -> result.add(bytes));
        Watch.Frame open = next(OPEN);
        mWatch.frame(OPEN_OK, open.id);
        send();
        assertNotNull(next(FIN));
        mWatch.frame(FIN, open.id);
        send();
        assertEquals(Long.valueOf(2500), result.poll(5, TimeUnit.SECONDS));
        mProxy.ping(result::add);
        mWatch.frame(PONG, 0, next(PING).data);
        send();
        assertNotNull(result.poll(5, TimeUnit.SECONDS));
        assertNull(result.poll());
    }

    /** The other end of a fast path */
    private final class Classic implements Transport {
        private final PipedInputStream mIn = new PipedInputStream(1 << 16);
        private final PipedOutputStream mOut = new PipedOutputStream(mIn);
        final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
        volatile boolean closed;

        Classic() throws IOException {
        }

        void send(byte[] record) throws IOException {
            mOut.write(record);
            mOut.flush();
        }

        Watch.Frame next(int type) throws Exception {
            long end = System.nanoTime() + 3_000_000_000L;
            while (true) {
                byte[] r = out.poll(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (r == null) return null;
                for (Watch.Frame f : mWatch.read(r, r.length)) {
                    if (f.type == type) return f;
                    mFrames.add(f);
                }
            }
        }

        @Override
        public int read(byte[] buf) throws IOException {
            return mIn.read(buf);
        }

        @Override
        public void write(byte[] data) throws IOException {
            if (closed) throw new IOException("closed");
            out.add(data);
        }

        @Override
        public int mtu() {
            return 1000;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            mOut.close();
        }
    }

    private byte[] ask(int attempt) throws Exception {
        mPipe.write(mWatch.control(CONTROL_REQUEST, (byte) attempt));
        mPipe.flush();
        Watch.Frame f = next(-CONTROL_OFFER);
        assertNotNull(f);
        assertEquals(attempt, f.data[0]);
        assertEquals(2 + TOKEN, f.data.length);
        assertEquals(7, f.data[1 + TOKEN]);
        return java.util.Arrays.copyOf(f.data, 1 + TOKEN);
    }

    private Classic fast(int attempt) throws Exception {
        byte[] offer = ask(attempt);
        Classic c = new Classic();
        mFastListener.onAccepted(c);
        c.send(mWatch.control(CONTROL_HELLO, offer));
        assertNotNull(c.next(-CONTROL_READY));
        return c;
    }

    private void waitClosed(Classic c) throws Exception {
        for (int i = 0; i < 50 && !c.closed; i++) Thread.sleep(50);
        assertTrue(c.closed);
    }

    /** A transfer goes on over the fast path, and after it has broken over the old one, with every byte once */
    @Test
    public void fastAndBack() throws Exception {
        Socket s = connect(1);
        byte[] big = new byte[600000];
        new java.util.Random(2).nextBytes(big);
        Thread t = new Thread(() -> {
            try {
                s.getOutputStream().write(big);
                s.close();
            } catch (IOException ignored) {
            }
        });
        t.start();
        drain(mFromPhone, 40000);
        Classic c = fast(1);
        Thread.sleep(300); // the last of the old path
        drain(mFromPhone, 0);
        mWatch.window(1, 250000);
        c.send(mWatch.record());
        long le = mWatch.data.size();
        // no more than that is sent without a confirmation
        drain(c.out, (int) le + 60000);
        Thread.sleep(300);
        drain(c.out, 0);
        assertTrue("" + (mWatch.data.size() - le), mWatch.data.size() <= le + 65536 + RECORD_SEND);
        while (mWatch.data.size() < 200000) {
            c.send(mWatch.control(CONTROL_ACK));
            drain(c.out, mWatch.data.size() + 1);
        }
        assertTrue(mFromPhone.isEmpty() && mWatch.data.size() > le + 100000);
        // breaks; some of what was sent on it never arrives
        mWatch.again = true;
        c.close();
        int lost = c.out.size();
        c.out.clear();
        mPipe.write(mWatch.control(CONTROL_RESUME, (byte) 1));
        mWatch.window(1, 400000);
        send();
        drain(mFromPhone, big.length);
        org.junit.Assert.assertArrayEquals(big, mWatch.data.toByteArray());
        assertTrue("" + lost, lost >= 0);
        t.join();
    }

    private void drain(LinkedBlockingQueue<byte[]> from, int until) throws Exception {
        while (until == 0 ? !from.isEmpty() : mWatch.data.size() < until) {
            byte[] r = from.poll(5, TimeUnit.SECONDS);
            assertNotNull("" + mWatch.data.size(), r);
            mWatch.read(r, r.length);
        }
    }

    /** Others may connect, and say what they want */
    @Test
    public void fastStrangers() throws Exception {
        byte[] offer = ask(1);
        FastPath.Listener listener = mFastListener;
        Classic silent = new Classic(), junk = new Classic(), guess = new Classic(), control = new Classic();
        listener.onAccepted(silent);
        listener.onAccepted(junk); // takes its place
        waitClosed(silent);
        junk.send("GET / HTTP/1.0\r\n\r\n".getBytes());
        waitClosed(junk);
        byte[] wrong = offer.clone();
        wrong[5] ^= 1;
        listener.onAccepted(guess);
        guess.send(mWatch.control(CONTROL_HELLO, wrong));
        waitClosed(guess);
        assertTrue(guess.out.isEmpty());
        listener.onAccepted(control);
        control.send(mWatch.control(CONTROL_REQUEST, (byte) 7));
        waitClosed(control);
        // the session has not suffered and the watch still gets through
        Classic c = new Classic();
        listener.onAccepted(c);
        c.send(mWatch.control(CONTROL_HELLO, offer));
        assertNotNull(c.next(-CONTROL_READY));
        // the same token a second time is nothing
        Classic again = new Classic();
        listener.onAccepted(again);
        waitClosed(again);
        assertEquals(1, mEnded.getCount());
    }

    @Test
    public void fastRefused() throws Exception {
        mSaving = true;
        mPipe.write(mWatch.control(CONTROL_REQUEST, (byte) 1));
        mPipe.flush();
        Watch.Frame f = next(-CONTROL_REFUSE);
        assertEquals(REFUSE_POWER_SAVING, f.data[1]);
        mSaving = false;
        mFastAllowed = false;
        mPipe.write(mWatch.control(CONTROL_REQUEST, (byte) 2));
        mPipe.flush();
        assertEquals(REFUSE_OFF, next(-CONTROL_REFUSE).data[1]);
        assertNull(mFastListener);
    }

    /** Given up when the phone begins to save power */
    @Test
    public void fastSaving() throws Exception {
        Classic c = fast(3);
        mSaving = true;
        Watch.Frame f = next(-CONTROL_RESUME);
        assertEquals(3, f.data[0]);
        waitClosed(c);
        // nothing new is sent before the watch has confirmed
        mWatch.frame(PING, 0, new byte[8]);
        send();
        Thread.sleep(300);
        assertTrue(mFromPhone.isEmpty());
        mPipe.write(mWatch.control(CONTROL_RESUME, (byte) 3));
        mPipe.flush();
        assertNotNull(next(PONG));
    }

    /** The watch gave up and wants to know that the phone knows */
    @Test
    public void fastCancelled() throws Exception {
        ask(4);
        mPipe.write(mWatch.control(CONTROL_CANCEL, (byte) 4));
        mPipe.write(mWatch.control(CONTROL_RESUME, (byte) 4));
        mPipe.write(mWatch.control(CONTROL_RESUME, (byte) 3)); // not of this attempt
        mPipe.flush();
        assertNotNull(next(-CONTROL_RESUME));
        Thread.sleep(200);
        assertNull(mFastListener);
        assertTrue(mFromPhone.isEmpty() && mFrames.isEmpty());
        fast(5);
    }

    /** Takes what is sent and confirms nothing: given up, and everything comes over LE */
    @Test
    public void fastStalls() throws Exception {
        mWatch.again = true;
        Socket s = connect(1);
        byte[] big = new byte[150000];
        new java.util.Random(3).nextBytes(big);
        Classic c = fast(1);
        mWatch.window(1, 200000);
        c.send(mWatch.record());
        new Thread(() -> {
            try {
                s.getOutputStream().write(big);
                s.close();
            } catch (IOException ignored) {
            }
        }).start();
        long start = System.nanoTime();
        assertNotNull(next(-CONTROL_RESUME, 15));
        assertTrue((System.nanoTime() - start) / 1000000 < 12000);
        waitClosed(c);
        mPipe.write(mWatch.control(CONTROL_RESUME, (byte) 1));
        mPipe.flush();
        drain(mFromPhone, big.length);
        org.junit.Assert.assertArrayEquals(big, mWatch.data.toByteArray());
    }

    /** Nothing moves, and the watch sleeps instead of closing it */
    @Test
    public void fastQuiet() throws Exception {
        Classic c = fast(1);
        long start = System.nanoTime();
        assertNotNull(next(-CONTROL_RESUME, 25));
        assertTrue((System.nanoTime() - start) / 1000000 > 15000);
        waitClosed(c);
        assertEquals(1, mEnded.getCount());
    }

    /** Somebody who connects at the very end */
    @Test
    public void fastAcceptedTooLate() throws Exception {
        ask(1);
        FastPath.Listener listener = mFastListener;
        mProxy.stop();
        assertTrue(mEnded.await(5, TimeUnit.SECONDS));
        Classic c = new Classic();
        listener.onAccepted(c);
        waitClosed(c);
    }

    /** The end of a transfer is confirmed as well, without more to come */
    @Test
    public void fastConfirmsTheRest() throws Exception {
        Classic c = fast(1);
        drain(mFromPhone, 0);
        mWatch.frame(PING, 0, new byte[8]);
        c.send(mWatch.record());
        assertNotNull(c.next(PONG));
        assertNotNull(c.next(-CONTROL_ACK));
    }
}
