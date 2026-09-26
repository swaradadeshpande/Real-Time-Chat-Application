package com.chatapp.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Length-prefixed message framing over a raw TCP stream.
 *
 * Wire format:  [4-byte big-endian length][UTF-8 payload bytes]
 *
 * This is the whole point of writing the protocol by hand instead of using a
 * library: splitting on newlines breaks the moment a payload legitimately
 * contains one, and most toy chat servers get this wrong. Prefixing every
 * message with its byte length means the reader always knows exactly how
 * many bytes to pull off the socket, regardless of content.
 */
public final class Frame {

    /** Hard cap so a malformed or malicious length prefix can't make us allocate gigabytes. */
    private static final int MAX_FRAME_BYTES = 64 * 1024;

    private Frame() {
    }

    /**
     * Writes one frame. Synchronized on the stream so that a broadcast from
     * one thread and a reply from the client's own handler thread can never
     * interleave their bytes on the wire.
     */
    public static void write(DataOutputStream out, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FRAME_BYTES) {
            throw new IOException("Frame too large: " + bytes.length + " bytes");
        }
        synchronized (out) {
            out.writeInt(bytes.length);
            out.write(bytes);
            out.flush();
        }
    }

    /** Blocks until a full frame has been read, or throws if the connection drops mid-frame. */
    public static String read(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw new IOException("Invalid frame length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
