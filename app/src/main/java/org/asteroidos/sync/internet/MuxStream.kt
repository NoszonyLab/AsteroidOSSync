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

import java.util.ArrayDeque;

/** A stream of the {@link Mux} */
final class MuxStream {
    private final Mux mMux;
    final int id;
    final int kind;
    StreamEnd end = new StreamEnd() {
    };

    boolean open;
    boolean answered;
    boolean live = true;
    boolean ready;
    boolean txFin;
    boolean rxFin;
    boolean finTold;
    int txWindow;
    int rxWindow = Protocol.WINDOW_SIZE;
    /** What the far end has not taken yet; never more than a window */
    final ArrayDeque<byte[]> waiting = new ArrayDeque<>();
    int waitingOff;
    int waitingBytes;

    MuxStream(Mux mux, int id, int kind, int txWindow) {
        mMux = mux;
        this.id = id;
        this.kind = kind;
        this.txWindow = txWindow;
    }

    boolean wantsRead() {
        return live && open && !txFin && !ready && txWindow > 0;
    }

    boolean wantsWrite() {
        return !waiting.isEmpty();
    }

    /** Accepts a stream that the watch has opened */
    void accept() {
        if (!live || answered) return;
        answered = true;
        open = true;
        mMux.control(Protocol.OPEN_OK, id);
    }

    void refuse(int code) {
        if (!live || answered) return;
        answered = true;
        mMux.control(Protocol.OPEN_FAIL, id, (byte) code);
        mMux.drop(this);
    }

    /** {@link StreamEnd#read} has something to say */
    void readable() {
        ready = true;
    }

    void writable() {
        mMux.flush(this);
    }

    boolean datagram(byte[] data, int len) {
        return live && open && len <= Protocol.MAX_DGRAM && mMux.bulk(Protocol.DGRAM, id, data, len);
    }

    void reset(int code) {
        if (!live) return;
        mMux.control(Protocol.RESET, id, (byte) code);
        mMux.drop(this);
    }
}
