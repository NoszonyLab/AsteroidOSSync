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
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

/**
 * Numbered records over one byte pipe or, for a while, over a second and faster
 * one. Every record is delivered once and in order, whichever way it came.
 * Not thread-safe.
 */
final class Session {
    static final int PATH_LE = 0;
    static final int PATH_FAST = 1;

    interface Control {
        /** Data is what follows the type; the first byte is the number of the attempt */
        void onControl(int path, int type, byte[] data) throws ProtocolException;
    }

    private static final int MAX_UNACKED = 65536;
    private static final int ACK_AFTER = 16384;

    private enum Fast {OFF, ON, RESUMING}

    /** A record that was sent on the fast path and is not confirmed yet */
    private static final class Sent {
        final int seq;
        final byte[] data;

        Sent(int seq, byte[] data) {
            this.seq = seq;
            this.data = data;
        }
    }

    /** What has come in on one path and is not a whole record yet */
    private static final class Input {
        final byte[] buf = new byte[RECORD_HEADER + RECORD_MAX];
        int len;
    }

    final Mux mux;
    private final Control mControl;
    private final byte[] mOut;
    private final Input[] mIn = {new Input(), new Input()};
    private final List<ArrayDeque<byte[]>> mControls = Arrays.asList(new ArrayDeque<>(), new ArrayDeque<>());
    private int mTxSeq;
    private int mRxSeq;
    private Fast mFast = Fast.OFF;
    private int mAttempt;
    private final ArrayDeque<Sent> mUnacked = new ArrayDeque<>();
    private int mUnackedBytes;
    private boolean mResend;
    private int mRxUnacked;
    /** Came on the fast path ahead of what is still on its way on the other one; by distance, see {@link #ahead} */
    private final TreeMap<Integer, byte[]> mStash = new TreeMap<>();
    private int mStashBytes;
    private int mDelivered;
    private long mConfirmed;
    int resent;

    /** mtu: of the packets of the LE path */
    Session(int mtu, int features, Mux.Events events, Control control) {
        int max = Math.min(mtu - RECORD_HEADER, RECORD_SEND);
        mOut = new byte[RECORD_HEADER + max];
        mux = new Mux(max, features, events);
        mControl = control;
    }

    boolean isFast() {
        return mFast == Fast.ON;
    }

    boolean isResuming() {
        return mFast == Fast.RESUMING;
    }

    /** The number of the watch's attempt to get a fast path */
    void setAttempt(int attempt) {
        mAttempt = attempt;
    }

    int attempt() {
        return mAttempt;
    }

    /** A new connection for the fast path: nothing of an older one is left */
    void fastOpen() {
        mIn[PATH_FAST].len = 0;
        mControls.get(PATH_FAST).clear();
    }

    void fastUp() {
        mFast = Fast.ON;
        mux.setWindow(WINDOW_FAST);
        mRxUnacked = 0;
    }

    /** The fast path is gone, for whatever reason */
    void fastDown() {
        if (mFast != Fast.ON) return;
        mFast = Fast.RESUMING;
        mux.setWindow(WINDOW_SIZE);
        fastOpen();
        mStash.clear();
        mStashBytes = 0;
        control(PATH_LE, CONTROL_RESUME, (byte) mAttempt);
    }

    void control(int path, int type, byte... data) {
        byte[] r = new byte[RECORD_HEADER + 1 + data.length];
        put16(r, 0, RECORD_CONTROL | (1 + data.length));
        put16(r, 2, mRxSeq);
        r[RECORD_HEADER] = (byte) type;
        System.arraycopy(data, 0, r, RECORD_HEADER + 1, data.length);
        mControls.get(path).add(r);
    }

    private static int distance(int seq, int from) {
        return (short) (seq - from);
    }

    private void acked(int next) {
        while (!mUnacked.isEmpty() && distance(mUnacked.getFirst().seq, next) < 0) {
            int n = mUnacked.removeFirst().data.length;
            mUnackedBytes -= n;
            mConfirmed += n;
        }
    }

    private void resume(int next) {
        fastDown();
        if (mFast == Fast.OFF) {
            // it never was one here, the watch wants to be sure
            control(PATH_LE, CONTROL_RESUME, (byte) mAttempt);
            return;
        }
        acked(next);
        resent += mUnacked.size();
        mResend = true;
        mFast = Fast.OFF;
    }

    private void controlRecord(int path, byte[] p, int len, int next) throws ProtocolException {
        int type = p[RECORD_HEADER] & 255;
        // Anybody may have connected there, only the watch can greet
        if (path == PATH_FAST && mFast != Fast.ON && type != CONTROL_HELLO)
            throw new ProtocolException("no greeting");
        if (((mTxSeq - next) & 0xffff) > 0x4000) throw new ProtocolException("bad confirmation");
        if (type == CONTROL_ACK) {
            acked(next);
            return;
        }
        if (len < 2) throw new ProtocolException("bad control");
        byte[] data = Arrays.copyOfRange(p, RECORD_HEADER + 1, RECORD_HEADER + len);
        if (type == CONTROL_RESUME && (data[0] & 255) != mAttempt) return;
        mControl.onControl(path, type, data);
        if (type == CONTROL_RESUME) resume(next);
    }

    private void deliver(byte[] p, int off, int len) throws ProtocolException {
        mRxSeq = (mRxSeq + 1) & 0xffff;
        mDelivered++;
        mux.input(p, off, len);
    }

    /** Confirms what came on the fast path, if there is anything */
    void confirm() {
        if (mRxUnacked == 0 || mFast != Fast.ON) return;
        mRxUnacked = 0;
        control(PATH_FAST, CONTROL_ACK);
    }

    /** Bytes sent on the fast path and not confirmed */
    int unacked() {
        return mUnackedBytes;
    }

    /** Bytes of the fast path that have been */
    long confirmed() {
        return mConfirmed;
    }

    private void record(int path, byte[] p, int len, int seq) throws ProtocolException {
        int ahead = distance(seq, mRxSeq);
        if (path == PATH_FAST && mFast != Fast.ON) throw new ProtocolException("data on a path that is not open");
        if (ahead < 0 && mAttempt != 0) return; // sent again although it had come
        if (ahead < 0 || (ahead > 0 && path == PATH_LE)) throw new ProtocolException("record lost");
        if (ahead > 0) {
            // by the number of records from the first one on, which does not come round
            int key = mDelivered + ahead;
            if (mStashBytes + len > 2 * MAX_UNACKED) throw new ProtocolException("too much ahead");
            if (mStash.put(key, Arrays.copyOfRange(p, RECORD_HEADER, RECORD_HEADER + len)) == null) mStashBytes += len;
            return;
        }
        // counted when it is delivered: only then a confirmation says something
        if (path == PATH_FAST) mRxUnacked += RECORD_HEADER + len;
        deliver(p, RECORD_HEADER, len);
        while (!mStash.isEmpty() && mStash.firstKey() == mDelivered) {
            byte[] r = mStash.pollFirstEntry().getValue();
            mStashBytes -= r.length;
            mRxUnacked += RECORD_HEADER + r.length;
            deliver(r, 0, r.length);
        }
        if (mRxUnacked >= ACK_AFTER) confirm();
    }

    void input(int path, byte[] data, int len) throws ProtocolException {
        Input in = mIn[path];
        int at = 0;
        while (at < len) {
            int want = RECORD_HEADER, size = 0, seq = 0;
            if (in.len >= RECORD_HEADER) {
                size = get16(in.buf, 0);
                seq = get16(in.buf, 2);
                int n = size & ~RECORD_CONTROL;
                if (n == 0 || n > RECORD_MAX) throw new ProtocolException("bad record length");
                want += n;
            }
            int n = Math.min(want - in.len, len - at);
            System.arraycopy(data, at, in.buf, in.len, n);
            in.len += n;
            at += n;
            if (want == RECORD_HEADER || in.len < want) continue;
            in.len = 0;
            if ((size & RECORD_CONTROL) != 0) controlRecord(path, in.buf, want - RECORD_HEADER, seq);
            else record(path, in.buf, want - RECORD_HEADER, seq);
        }
    }

    private boolean sendsOn(int path) {
        return mFast != Fast.RESUMING && path == (mFast == Fast.ON ? PATH_FAST : PATH_LE)
                && (path == PATH_LE || mUnackedBytes < MAX_UNACKED);
    }

    boolean isPending(int path) {
        return !mControls.get(path).isEmpty() || (path == PATH_LE && mResend && !mUnacked.isEmpty())
                || (sendsOn(path) && mux.isPending());
    }

    /** The next record for a path, or null */
    byte[] output(int path) throws ProtocolException {
        if (!mControls.get(path).isEmpty()) return mControls.get(path).removeFirst();
        if (path == PATH_LE && mResend) {
            if (!mUnacked.isEmpty()) {
                Sent s = mUnacked.removeFirst();
                mUnackedBytes -= s.data.length;
                return s.data;
            }
            mResend = false;
        }
        if (!sendsOn(path)) return null;
        int n = mux.fill(mOut, RECORD_HEADER);
        if (n == RECORD_HEADER) return null;
        put16(mOut, 0, n - RECORD_HEADER);
        put16(mOut, 2, mTxSeq);
        byte[] r = Arrays.copyOf(mOut, n);
        if (path == PATH_FAST) {
            mUnacked.add(new Sent(mTxSeq, r));
            mUnackedBytes += n;
        }
        mTxSeq = (mTxSeq + 1) & 0xffff;
        return r;
    }
}
