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

import java.io.Closeable;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opens connections for the watch. One thread owns the protocol and the
 * sockets, two more do the blocking reads and writes of the transport.
 */
public final class InternetProxy implements Mux.Events {
    public interface Listener {
        void onOnline();

        /** Traffic, or none for a while */
        void onActive(boolean active);

        /** Last call; null after stop() */
        void onEnded(Throwable cause);
    }

    public interface PingResult {
        void onPing(long micros);
    }

    public interface SpeedResult {
        /** -1 bytes when the test failed */
        void onSpeed(long bytes, long millis);
    }

    private static final int HELLO_MS = 10000;
    private static final int QUIET_MS = 4000;
    private static final int CONNECT_MS = 15000;
    private static final int TCP_IDLE_MS = 600000;
    private static final int UDP_IDLE_MS = 60000;
    private static final int PING_MS = 30000;
    private static final int SOCKET_BUFFER = 65536;
    private static final int MAX_QUERIES = 32;
    private static final long TEST_MAX = 16 << 20;

    private final Transport mTransport;
    private final Uplink mUplink;
    private final AddressPolicy mPolicy;
    private final Listener mListener;
    private final Selector mSelector;
    private final Mux mMux;
    private final ArrayBlockingQueue<byte[]> mIncoming = new ArrayBlockingQueue<>(16);
    private final ArrayBlockingQueue<byte[]> mOutgoing = new ArrayBlockingQueue<>(2);
    private final ConcurrentLinkedQueue<Runnable> mTasks = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean mStopping = new AtomicBoolean();
    private volatile Throwable mCause;
    private final Thread mLoop = new Thread(this::run, "internet");
    private final Thread mReader = new Thread(this::readLoop, "internet-rx");
    private final Thread mWriter = new Thread(this::writeLoop, "internet-tx");

    private final long mStarted = now();
    private long mLastTraffic;
    private boolean mActive;
    private int mQueries;
    private int mSentPolicy = -1;
    private long mCookie;
    private final HashMap<Long, Ping> mPings = new HashMap<>();

    private static final class Ping {
        final long sent = System.nanoTime();
        final PingResult result;

        Ping(PingResult result) {
            this.result = result;
        }
    }

    public InternetProxy(Transport transport, Uplink uplink, AddressPolicy policy, Listener listener) throws IOException {
        mTransport = transport;
        mUplink = uplink;
        mPolicy = policy;
        mListener = listener;
        mSelector = Selector.open();
        mMux = new Mux(transport.mtu(), this);
    }

    public void start() {
        mReader.setDaemon(true);
        mWriter.setDaemon(true);
        mLoop.start();
        mReader.start();
        mWriter.start();
    }

    /** From any thread; returns at once */
    public void stop() {
        stop(null);
    }

    private void stop(Throwable cause) {
        if (!mStopping.compareAndSet(false, true)) return;
        mCause = cause;
        mSelector.wakeup();
    }

    private void post(Runnable task) {
        mTasks.add(task);
        mSelector.wakeup();
    }

    private static long now() {
        return System.nanoTime() / 1000000;
    }

    private static void closeQuietly(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    private void readLoop() {
        byte[] buf = new byte[8192];
        try {
            while (!mStopping.get()) {
                int n = mTransport.read(buf);
                if (n < 0) throw new IOException("disconnected");
                mIncoming.put(Arrays.copyOf(buf, n));
                mSelector.wakeup();
            }
        } catch (IOException e) {
            stop(e);
        } catch (InterruptedException ignored) {
        }
    }

    private void writeLoop() {
        try {
            while (!mStopping.get()) {
                mTransport.write(mOutgoing.take());
                mSelector.wakeup();
            }
        } catch (IOException e) {
            stop(e);
        } catch (InterruptedException ignored) {
        }
    }

    private void run() {
        try {
            while (!mStopping.get()) step();
        } catch (IOException | RuntimeException e) {
            stop(e);
        }
        mMux.shutdown(LINK);
        for (SelectionKey key : mSelector.keys()) closeQuietly(key.channel());
        closeQuietly(mSelector);
        closeQuietly(mTransport);
        mReader.interrupt();
        mWriter.interrupt();
        if (mActive) mListener.onActive(false);
        mListener.onEnded(mCause);
    }

    private void step() throws IOException {
        for (Runnable task; (task = mTasks.poll()) != null; ) task.run();
        for (byte[] data; (data = mIncoming.poll()) != null; ) mMux.input(data, data.length);
        while (mOutgoing.remainingCapacity() > 0) {
            byte[] data = mMux.output();
            if (data == null) break;
            mOutgoing.add(data);
        }
        long now = now();
        if (!mMux.isOnline() && now - mStarted > HELLO_MS) throw new IOException("no hello");
        boolean connecting = expire(now);
        if (mActive && !connecting && mQueries == 0 && now - mLastTraffic >= QUIET_MS) {
            mActive = false;
            mListener.onActive(false);
        }
        for (MuxStream s : mMux.streams())
            if (s.end instanceof SocketEnd) ((SocketEnd) s.end).arm();

        if (!mTasks.isEmpty() || !mIncoming.isEmpty() || (mMux.isPending() && mOutgoing.remainingCapacity() > 0))
            mSelector.selectNow();
        else if (!mMux.isOnline() || mActive)
            mSelector.select(500);
        else if (!mMux.streams().isEmpty())
            mSelector.select(30000);
        else
            mSelector.select(); // nothing has a deadline
        Iterator<SelectionKey> it = mSelector.selectedKeys().iterator();
        while (it.hasNext()) {
            SelectionKey key = it.next();
            it.remove();
            if (key.isValid()) ((SocketEnd) key.attachment()).ready(key);
        }
    }

    /** True while a connection is being made */
    private boolean expire(long now) {
        boolean connecting = false;
        for (MuxStream s : new ArrayList<>(mMux.streams())) {
            if (!(s.end instanceof SocketEnd)) continue;
            SocketEnd e = (SocketEnd) s.end;
            if (now >= e.deadline) {
                e.close();
                if (s.answered) s.reset(TIMEOUT);
                else s.refuse(TIMEOUT);
            } else if (!s.answered) {
                connecting = true;
            }
        }
        return connecting;
    }

    private void traffic() {
        mLastTraffic = now();
        if (!mActive) {
            mActive = true;
            mListener.onActive(true);
        }
    }

    private void sendPolicy() {
        boolean metered = mUplink.isMetered();
        int flags = (mUplink.isOnline() ? POLICY_ONLINE : 0) | (metered ? POLICY_METERED : 0);
        if (flags == mSentPolicy) return;
        mSentPolicy = flags;
        mMux.policy(flags, metered ? (int) Math.max(0, Math.min(Integer.MAX_VALUE, mUplink.remaining() / 1024)) : -1);
    }

    /** Counts; false when the limit is reached */
    private boolean spend(int bytes) {
        boolean metered = mUplink.isMetered();
        traffic();
        mUplink.used(bytes, metered);
        return !metered || mUplink.remaining() > 0;
    }

    private int refusal() {
        if (!mUplink.isOnline()) return UNREACHABLE;
        return mUplink.isMetered() && mUplink.remaining() <= 0 ? QUOTA : OK;
    }

    // From the watch

    @Override
    public void online() {
        sendPolicy();
        mListener.onOnline();
    }

    @Override
    public void incoming(MuxStream stream, byte[] address, int port, long bytes) {
        traffic();
        sendPolicy();
        if (address == null) {
            if (bytes > TEST_MAX) {
                stream.refuse(DENIED);
                return;
            }
            stream.end = new TestEnd(stream, stream.kind == KIND_SOURCE ? bytes : 0);
            stream.accept();
            if (stream.kind == KIND_SOURCE) stream.readable();
            return;
        }
        try {
            InetAddress target = InetAddress.getByAddress(address);
            int code = mPolicy.isAllowed(target) ? refusal() : DENIED;
            if (code != OK) {
                stream.refuse(code);
                return;
            }
            InetSocketAddress to = new InetSocketAddress(target, port);
            SocketEnd end = stream.kind == KIND_TCP ? new TcpEnd(stream) : new UdpEnd(stream);
            stream.end = end;
            end.connect(to);
        } catch (UnknownHostException e) {
            stream.refuse(DENIED);
        } catch (IOException | RuntimeException e) {
            if (stream.end instanceof SocketEnd) ((SocketEnd) stream.end).close();
            stream.refuse(codeOf(e));
        }
    }

    private static int codeOf(Exception e) {
        String m = String.valueOf(e.getMessage());
        return e instanceof ConnectException && !m.contains("unreach") && !m.contains("route") ? REFUSED : UNREACHABLE;
    }

    @Override
    public void dns(int id, byte[] query) {
        traffic();
        sendPolicy();
        if (query.length < 12) return;
        if (refusal() != OK || mQueries >= MAX_QUERIES) {
            failDns(id, query);
            return;
        }
        mQueries++;
        spend(query.length);
        AtomicBoolean once = new AtomicBoolean();
        mUplink.resolve(query, answer -> {
            if (!once.compareAndSet(false, true)) return;
            post(() -> {
                mQueries--;
                if (answer == null || answer.length < 12) {
                    failDns(id, query);
                } else {
                    spend(answer.length);
                    mMux.dnsReply(id, fit(query, answer));
                }
            });
        });
    }

    private void failDns(int id, byte[] query) {
        byte[] a = Arrays.copyOf(query, 12);
        a[2] = (byte) (0x80 | query[2] & 0x79);
        a[3] = (byte) 0x82; // SERVFAIL
        Arrays.fill(a, 4, 12, (byte) 0);
        mMux.dnsReply(id, a);
    }

    /** The watch's id, and a truncated answer instead of one that is too long for a packet */
    private static byte[] fit(byte[] query, byte[] answer) {
        byte[] a = Arrays.copyOf(answer, answer.length <= MAX_DGRAM ? answer.length : 12);
        if (answer.length > MAX_DGRAM) {
            a[2] |= 2;
            Arrays.fill(a, 4, 12, (byte) 0);
        }
        a[0] = query[0];
        a[1] = query[1];
        return a;
    }

    @Override
    public void pong(long cookie) {
        Ping p = mPings.remove(cookie);
        if (p != null) p.result.onPing((System.nanoTime() - p.sent) / 1000);
    }

    // Tests that the phone starts

    public void ping(PingResult result) {
        post(() -> {
            long old = System.nanoTime() - PING_MS * 1000000L;
            mPings.values().removeIf(p -> p.sent < old);
            traffic();
            if (mMux.ping(++mCookie)) mPings.put(mCookie, new Ping(result));
        });
    }

    public void speed(boolean toWatch, int bytes, SpeedResult result) {
        post(() -> {
            traffic();
            SpeedEnd end = new SpeedEnd(toWatch ? bytes : 0, result);
            end.stream = mMux.openTest(toWatch ? KIND_SINK : KIND_SOURCE, bytes, end);
            if (end.stream == null) result.onSpeed(-1, 0);
        });
    }

    private final class SpeedEnd implements StreamEnd {
        private final long mStart = now();
        private final SpeedResult mResult;
        private long mBytes;
        private int mLeft;
        MuxStream stream;

        SpeedEnd(int left, SpeedResult result) {
            mLeft = left;
            mResult = result;
        }

        @Override
        public void opened(int code) {
            if (code == OK) stream.readable();
            else mResult.onSpeed(-1, 0);
        }

        @Override
        public int write(byte[] data, int off, int len) {
            traffic();
            mBytes += len;
            return len;
        }

        @Override
        public int read(byte[] out, int off, int len) {
            if (mLeft == 0) return -1;
            traffic();
            int n = Math.min(len, mLeft);
            mLeft -= n;
            mBytes += n;
            return n;
        }

        @Override
        public void closed(int code) {
            mResult.onSpeed(code == OK ? mBytes : -1, now() - mStart);
        }
    }

    /** The watch's speed test */
    private final class TestEnd implements StreamEnd {
        private final MuxStream mStream;
        private long mLeft;
        private boolean mFinished;

        TestEnd(MuxStream stream, long left) {
            mStream = stream;
            mLeft = left;
        }

        @Override
        public int write(byte[] data, int off, int len) {
            traffic();
            return len;
        }

        @Override
        public int read(byte[] out, int off, int len) {
            if (mStream.kind == KIND_SINK && !mFinished) return 0;
            if (mLeft == 0) return -1;
            traffic();
            int n = (int) Math.min(len, mLeft);
            mLeft -= n;
            return n;
        }

        @Override
        public void fin() {
            mFinished = true;
            mStream.readable();
        }
    }

    // Sockets

    private abstract class SocketEnd implements StreamEnd {
        final MuxStream stream;
        SelectionKey key;
        long deadline;

        SocketEnd(MuxStream stream) {
            this.stream = stream;
        }

        abstract void connect(InetSocketAddress to) throws IOException;

        abstract void ready(SelectionKey key);

        abstract void arm();

        abstract void close();

        void interest(int ops) {
            if (key != null && key.isValid() && key.interestOps() != ops) key.interestOps(ops);
        }

        @Override
        public void closed(int code) {
            close();
        }
    }

    private final class TcpEnd extends SocketEnd {
        private final SocketChannel mChannel;

        TcpEnd(MuxStream stream) throws IOException {
            super(stream);
            mChannel = SocketChannel.open();
            deadline = now() + CONNECT_MS;
        }

        @Override
        void connect(InetSocketAddress to) throws IOException {
            mChannel.configureBlocking(false);
            mChannel.socket().setTcpNoDelay(true);
            // what is in here has been paid for
            mChannel.socket().setReceiveBufferSize(SOCKET_BUFFER);
            key = mChannel.register(mSelector, SelectionKey.OP_CONNECT, this);
            if (mChannel.connect(to)) established();
        }

        private void established() {
            deadline = now() + TCP_IDLE_MS;
            stream.accept();
        }

        @Override
        void ready(SelectionKey key) {
            if (!stream.answered) {
                traffic();
                try {
                    if (mChannel.finishConnect()) established();
                } catch (IOException e) {
                    close();
                    stream.refuse(codeOf(e));
                }
                return;
            }
            if (key.isWritable()) stream.writable();
            if (key.isValid() && key.isReadable()) stream.readable();
        }

        @Override
        void arm() {
            if (!stream.answered) return;
            interest((stream.wantsRead() ? SelectionKey.OP_READ : 0) | (stream.wantsWrite() ? SelectionKey.OP_WRITE : 0));
        }

        @Override
        public int write(byte[] data, int off, int len) {
            try {
                int n = mChannel.write(ByteBuffer.wrap(data, off, len));
                return n > 0 && !paid(n) ? -1 : n;
            } catch (IOException e) {
                return -1;
            }
        }

        @Override
        public int read(byte[] out, int off, int len) {
            try {
                int n = mChannel.read(ByteBuffer.wrap(out, off, len));
                return n > 0 && !paid(n) ? -2 : n;
            } catch (IOException e) {
                return -2;
            }
        }

        private boolean paid(int n) {
            deadline = now() + TCP_IDLE_MS;
            return spend(n);
        }

        @Override
        public void fin() {
            try {
                mChannel.socket().shutdownOutput();
            } catch (IOException ignored) {
            }
        }

        @Override
        public void closed(int code) {
            // the server is told the difference
            if (code != OK) {
                try {
                    mChannel.socket().setSoLinger(true, 0);
                } catch (IOException ignored) {
                }
            }
            close();
        }

        @Override
        void close() {
            closeQuietly(mChannel);
        }
    }

    private final class UdpEnd extends SocketEnd {
        private final DatagramChannel mChannel;
        private final ByteBuffer mBuf = ByteBuffer.allocate(MAX_DGRAM + 1);

        UdpEnd(MuxStream stream) throws IOException {
            super(stream);
            mChannel = DatagramChannel.open();
            deadline = now() + UDP_IDLE_MS;
        }

        @Override
        void connect(InetSocketAddress to) throws IOException {
            mChannel.configureBlocking(false);
            mChannel.connect(to);
            key = mChannel.register(mSelector, SelectionKey.OP_READ, this);
            stream.accept();
        }

        @Override
        void arm() {
        }

        @Override
        void ready(SelectionKey key) {
            for (int i = 0; i < 8; i++) {
                int n;
                mBuf.clear();
                try {
                    n = mChannel.read(mBuf);
                } catch (IOException e) {
                    close();
                    stream.reset(REFUSED);
                    return;
                }
                if (n <= 0 || !paid(n)) return;
                // larger than the watch's packets: dropped
                if (n <= MAX_DGRAM) stream.datagram(mBuf.array(), n);
            }
        }

        @Override
        public void datagram(byte[] data) {
            if (!paid(data.length)) return;
            try {
                mChannel.write(ByteBuffer.wrap(data));
            } catch (IOException ignored) {
                // the answer, if any, says more
            }
        }

        private boolean paid(int n) {
            deadline = now() + UDP_IDLE_MS;
            if (spend(n)) return true;
            close();
            stream.reset(QUOTA);
            return false;
        }

        @Override
        void close() {
            closeQuietly(mChannel);
        }
    }
}
