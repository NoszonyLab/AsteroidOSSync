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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Streams, datagrams and DNS queries in frames. The phone's side of the
 * protocol, without any input or output of its own. Not thread-safe.
 */
final class Mux {
    interface Events {
        void online();

        /**
         * Set the stream's end, then accept() or refuse() it, now or later.
         * address and port for TCP and UDP, bytes for the tests.
         */
        void incoming(MuxStream stream, byte[] address, int port, long bytes);

        void dns(int id, byte[] query);

        void pong(long cookie);
    }

    private static final int QUEUE = 65536;
    private static final int MAX_WINDOW = 1 << 24;

    private final Events mEvents;
    private final LinkedHashMap<Integer, MuxStream> mStreams = new LinkedHashMap<>();
    private final ArrayDeque<byte[]> mQueue = new ArrayDeque<>();
    private int mQueued;
    private boolean mOverflow;
    private int mNextId = 2;
    private int mPeerWindow;
    private int mPeerStreams;
    private int mTurn;
    private boolean mOnline;

    private int mWindow = WINDOW_SIZE;
    private int mPeerFeatures;
    private final int mMax;

    /** max: what {@link #fill} is given room for */
    Mux(int max, int features, Events events) {
        mEvents = events;
        mMax = max;
        byte[] hello = new byte[8];
        hello[0] = VERSION;
        put32(hello, 1, WINDOW_SIZE);
        put16(hello, 5, STREAMS);
        hello[7] = (byte) features;
        queue(HELLO, 0, hello, hello.length, false);
    }

    int peerFeatures() {
        return mPeerFeatures;
    }

    /** What a stream may have under way to the phone */
    void setWindow(int window) {
        mWindow = window;
    }

    boolean isOnline() {
        return mOnline;
    }

    Collection<MuxStream> streams() {
        return mStreams.values();
    }

    // To the watch

    private boolean queue(int type, int id, byte[] data, int len, boolean bulk) {
        int size = FRAME_HEADER + len;
        if (size > mMax || mQueued + size > (bulk ? QUEUE * 3 / 4 : QUEUE)) {
            if (!bulk) mOverflow = true;
            return false;
        }
        byte[] frame = new byte[size];
        head(frame, 0, type, id, len);
        System.arraycopy(data, 0, frame, FRAME_HEADER, len);
        mQueue.add(frame);
        mQueued += size;
        return true;
    }

    void control(int type, int id, byte... data) {
        queue(type, id, data, data.length, false);
    }

    /** May be dropped when the link is slow */
    boolean bulk(int type, int id, byte[] data, int len) {
        return queue(type, id, data, len, true);
    }

    boolean dnsReply(int id, byte[] answer) {
        return mOnline && answer.length <= MAX_DGRAM && bulk(DNS_REPLY, id, answer, answer.length);
    }

    void policy(int flags, int kib) {
        byte[] p = new byte[5];
        p[0] = (byte) flags;
        put32(p, 1, kib);
        if (mOnline) bulk(POLICY, 0, p, p.length);
    }

    boolean ping(long cookie) {
        byte[] p = new byte[8];
        put32(p, 0, (int) (cookie >> 32));
        put32(p, 4, (int) cookie);
        return mOnline && bulk(PING, 0, p, p.length);
    }

    /** null when there are too many streams */
    MuxStream openTest(int kind, int bytes, StreamEnd end) {
        if (!mOnline || mStreams.size() >= Math.min(mPeerStreams, STREAMS)) return null;
        while (mStreams.containsKey(mNextId)) advance();
        byte[] p = new byte[5];
        p[0] = (byte) kind;
        put32(p, 1, bytes);
        MuxStream s = new MuxStream(this, mNextId, kind, mPeerWindow);
        s.end = end;
        s.answered = true;
        if (!bulk(OPEN, s.id, p, p.length)) return null;
        advance();
        mStreams.put(s.id, s);
        return s;
    }

    private void advance() {
        mNextId = mNextId >= 65534 ? 2 : mNextId + 2;
    }

    // Ends of streams

    void drop(MuxStream s) {
        s.live = false;
        s.waiting.clear();
        s.waitingBytes = 0;
        mStreams.remove(s.id);
    }

    private void close(MuxStream s, int code) {
        if (!s.live) return;
        drop(s);
        s.end.closed(code);
    }

    private void abort(MuxStream s) {
        control(RESET, s.id, (byte) ABORT);
        close(s, ABORT);
    }

    void shutdown(int code) {
        mOnline = false;
        for (MuxStream s : new ArrayList<>(mStreams.values())) close(s, code);
    }

    private void finished(MuxStream s) {
        if (s.rxFin && s.waiting.isEmpty() && !s.finTold) {
            s.finTold = true;
            s.end.fin();
        }
        if (s.finTold && s.txFin) close(s, OK);
    }

    void flush(MuxStream s) {
        while (s.live && !s.waiting.isEmpty()) {
            byte[] first = s.waiting.getFirst();
            int n = s.end.write(first, s.waitingOff, first.length - s.waitingOff);
            if (n < 0) {
                abort(s);
                return;
            }
            if (n == 0) return;
            s.waitingBytes -= n;
            s.waitingOff += n;
            if (s.waitingOff == first.length) {
                s.waiting.removeFirst();
                s.waitingOff = 0;
            }
        }
        if (s.live) finished(s);
    }

    // From the watch

    private void data(MuxStream s, byte[] p, int off, int len) throws ProtocolException {
        if (s.kind == KIND_UDP) throw new ProtocolException("data on a datagram stream");
        if (s.rxFin) throw new ProtocolException("data after the end");
        if (len > s.rxWindow) throw new ProtocolException("window exceeded");
        s.rxWindow -= len;
        int done = 0;
        if (s.waiting.isEmpty()) {
            done = s.end.write(p, off, len);
            if (done < 0) {
                abort(s);
                return;
            }
        }
        if (done < len) {
            s.waiting.add(Arrays.copyOfRange(p, off + done, off + len));
            s.waitingBytes += len - done;
        }
    }

    private void open(int id, byte[] p, int off, int len) throws ProtocolException {
        if (id % 2 == 0 || mStreams.containsKey(id)) throw new ProtocolException("bad stream id");
        int kind = len > 0 ? p[off] : 0;
        int port = 0;
        long bytes = 0;
        byte[] address = null;
        boolean valid = false;
        if ((kind == KIND_TCP || kind == KIND_UDP) && len >= 4) {
            port = get16(p, off + 1);
            int alen = p[off + 3];
            valid = port != 0 && (alen == 4 || alen == 16) && len == 4 + alen;
            if (valid) address = Arrays.copyOfRange(p, off + 4, off + len);
        } else if ((kind == KIND_SOURCE || kind == KIND_SINK) && len == 5) {
            bytes = get32(p, off + 1) & 0xffffffffL;
            valid = true;
        }
        if (!valid || mStreams.size() >= STREAMS) {
            control(OPEN_FAIL, id, (byte) (valid ? LIMIT : DENIED));
            return;
        }
        MuxStream s = new MuxStream(this, id, kind, mPeerWindow);
        mStreams.put(id, s);
        mEvents.incoming(s, address, port, bytes);
    }

    private static void need(boolean ok) throws ProtocolException {
        if (!ok) throw new ProtocolException("bad length");
    }

    private void frame(int type, int id, byte[] p, int off, int len) throws ProtocolException {
        if (!mOnline) {
            if (type != HELLO || len < 7 || id != 0) throw new ProtocolException("no hello");
            if (p[off] != VERSION) throw new ProtocolException("other version");
            mPeerWindow = get32(p, off + 1);
            mPeerStreams = get16(p, off + 5);
            mPeerFeatures = len > 7 ? p[off + 7] : 0;
            if (mPeerWindow < 1 || mPeerWindow > MAX_WINDOW || mPeerStreams == 0)
                throw new ProtocolException("bad hello");
            mOnline = true;
            mEvents.online();
            return;
        }
        // Lengths first: frames that crossed a RESET are fine, malformed ones are not
        switch (type) {
            case OPEN:
                open(id, p, off, len);
                return;
            case DNS:
                need(len <= MAX_DGRAM);
                mEvents.dns(id, Arrays.copyOfRange(p, off, off + len));
                return;
            case PING:
                need(len == 8);
                bulk(PONG, 0, Arrays.copyOfRange(p, off, off + len), len);
                return;
            case PONG:
                need(len == 8);
                mEvents.pong((long) get32(p, off) << 32 | get32(p, off + 4) & 0xffffffffL);
                return;
            case CLOSE:
                throw new ProtocolException("closed by the watch");
            case OPEN_OK:
            case FIN:
                need(len == 0);
                break;
            case OPEN_FAIL:
            case RESET:
                need(len == 1);
                break;
            case WINDOW:
                need(len == 4);
                break;
            case DATA:
                need(len >= 1 && len <= MAX_DATA);
                break;
            case DGRAM:
                need(len <= MAX_DGRAM);
                break;
            default:
                if (type >= FIRST_OPTIONAL) return;
                throw new ProtocolException("unknown frame");
        }
        MuxStream s = mStreams.get(id);
        if (s == null) return;
        if (!s.open && id % 2 == 0) {
            if (type == OPEN_OK) {
                s.open = true;
                s.end.opened(OK);
            } else if (type == OPEN_FAIL || type == RESET) {
                drop(s);
                s.end.opened(p[off] != 0 ? p[off] : ABORT);
            } else {
                throw new ProtocolException("data before the stream is open");
            }
            return;
        }
        switch (type) {
            case DATA:
                if (!s.open) throw new ProtocolException("data before the stream is open");
                data(s, p, off, len);
                break;
            case WINDOW:
                int n = get32(p, off);
                if (n < 0 || n > MAX_WINDOW || s.txWindow + n > 2 * MAX_WINDOW)
                    throw new ProtocolException("window overflow");
                s.txWindow += n;
                break;
            case FIN:
                if (s.rxFin || s.kind == KIND_UDP || !s.open) throw new ProtocolException("bad end");
                s.rxFin = true;
                finished(s);
                break;
            case RESET:
                close(s, p[off] != 0 ? p[off] : ABORT);
                break;
            case DGRAM:
                if (s.kind != KIND_UDP) throw new ProtocolException("datagram on a stream");
                s.end.datagram(Arrays.copyOfRange(p, off, off + len));
                break;
            default:
                throw new ProtocolException("opened twice");
        }
    }

    /** The frames of one record */
    void input(byte[] p, int off, int len) throws ProtocolException {
        while (len > 0) {
            int n = len < FRAME_HEADER ? -1 : get16(p, off + 3);
            if (n < 0 || n > len - FRAME_HEADER) throw new ProtocolException("truncated frame");
            frame(p[off] & 255, get16(p, off + 1), p, off + FRAME_HEADER, n);
            if (mOverflow) throw new ProtocolException("control queue full");
            off += FRAME_HEADER + n;
            len -= FRAME_HEADER + n;
        }
    }

    // What to send

    /** What can be granted: the window without what is under way or waits here */
    private int windowDue(MuxStream s) {
        int n = mWindow - s.rxWindow - s.waitingBytes;
        return !s.open || s.rxFin || s.kind == KIND_UDP || n < mWindow / 2 ? 0 : n;
    }

    private static boolean dataDue(MuxStream s) {
        return s.live && s.open && s.ready && !s.txFin && s.txWindow > 0;
    }

    boolean isPending() {
        if (!mQueue.isEmpty()) return true;
        for (MuxStream s : mStreams.values())
            if (windowDue(s) > 0 || dataDue(s)) return true;
        return false;
    }

    /** Something to send, and the watch has no window for it */
    boolean isStarved() {
        for (MuxStream s : mStreams.values())
            if (s.open && s.ready && !s.txFin && s.txWindow <= 0) return true;
        return false;
    }

    private static void head(byte[] out, int at, int type, int id, int len) {
        out[at] = (byte) type;
        put16(out, at + 1, id);
        put16(out, at + 3, len);
    }

    /** One frame of a stream; 0 when there was nothing to send after all */
    private int fillStream(MuxStream s, byte[] out, int at, int end) {
        int room = Math.min(Math.min(end - at - FRAME_HEADER, MAX_DATA), s.txWindow);
        int n = s.end.read(out, at + FRAME_HEADER, room);
        if (n == 0) {
            s.ready = false;
            return 0;
        }
        if (n > 0) {
            s.txWindow -= n;
            head(out, at, DATA, s.id, n);
            return FRAME_HEADER + n;
        }
        if (n == -1) {
            s.txFin = true;
            head(out, at, FIN, s.id, 0);
            finished(s);
            return FRAME_HEADER;
        }
        head(out, at, RESET, s.id, 1);
        out[at + FRAME_HEADER] = ABORT;
        close(s, ABORT);
        return FRAME_HEADER + 1;
    }

    /** Frames to send now, from at on; returns where they end */
    int fill(byte[] out, int at) throws ProtocolException {
        if (mOverflow) throw new ProtocolException("control queue full");
        int end = at + mMax;
        while (!mQueue.isEmpty()) {
            byte[] f = mQueue.getFirst();
            if (at + f.length > end) return at;
            System.arraycopy(f, 0, out, at, f.length);
            at += f.length;
            mQueued -= f.length;
            mQueue.removeFirst();
        }
        List<MuxStream> due = null;
        for (MuxStream s : mStreams.values()) {
            int n = windowDue(s);
            if (n > 0) {
                if (at + FRAME_HEADER + 4 > end) return at;
                head(out, at, WINDOW, s.id, 4);
                put32(out, at + FRAME_HEADER, n);
                at += FRAME_HEADER + 4;
                s.rxWindow += n;
            }
            if (dataDue(s)) {
                if (due == null) due = new ArrayList<>();
                due.add(s);
            }
        }
        if (due == null) return at;
        int idle = 0;
        while (idle < due.size()) {
            // not worth a frame of a few bytes
            if (end - at < FRAME_HEADER + 256) return at;
            MuxStream s = due.get((mTurn++ & Integer.MAX_VALUE) % due.size());
            int n = dataDue(s) ? fillStream(s, out, at, end) : 0;
            at += n;
            idle = n > 0 ? 0 : idle + 1;
        }
        return at;
    }
}
