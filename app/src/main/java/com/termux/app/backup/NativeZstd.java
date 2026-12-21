package com.termux.app.backup;

import androidx.annotation.Keep;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

@Keep
final class NativeZstd extends OutputStream {
    static {
        System.loadLibrary("droidterm-backup");
    }

    private static native long create() throws IOException;
    private static native long encode(long handle, ByteBuffer input, int offset, int count,
                                      ByteBuffer output, boolean finish) throws IOException;
    private static native void release(long handle);

    private final ByteBuffer input = ByteBuffer.allocateDirect(256 * 1024);
    private final ByteBuffer output = ByteBuffer.allocateDirect(128 * 1024);
    private final byte[] block = new byte[output.capacity()];
    private final OutputStream destination;
    private long handle;

    NativeZstd(OutputStream destination) throws IOException {
        this.destination = destination;
        handle = create();
    }

    @Override public void write(int value) throws IOException {
        input.put((byte) value);
        if (!input.hasRemaining()) drain(false);
    }

    @Override public void write(byte[] data, int offset, int length) throws IOException {
        while (length > 0) {
            int n = Math.min(input.remaining(), length);
            input.put(data, offset, n);
            offset += n;
            length -= n;
            if (!input.hasRemaining()) drain(false);
        }
    }

    private void drain(boolean finish) throws IOException {
        int count = input.position();
        int position = 0;
        do {
            long result = encode(handle, input, position, count, output, finish);
            position = (int) (result >> 32);
            int length = (int) result;
            if (length > 0) {
                output.rewind();
                output.get(block, 0, length);
                destination.write(block, 0, length);
            }
        } while (finish ? position != -1 : position < count);
        input.clear();
    }

    // Only a successful tar write may finalize the checksum. Cancellation just frees the context.
    void finish() throws IOException {
        if (input.position() > 0) drain(false);
        drain(true);
        destination.flush();
    }

    @Override public void close() {
        if (handle != 0) release(handle);
        handle = 0;
    }
}
