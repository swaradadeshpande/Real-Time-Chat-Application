package com.chatapp.bridge;

import com.chatapp.common.Frame;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A browser cannot open the raw TCP socket that ChatServer speaks on, so this
 * process sits in front of it: it terminates a WebSocket connection from the
 * browser and relays the exact same '|'-delimited protocol text over a plain
 * TCP socket to ChatServer, using the very same {@link Frame} class the
 * terminal client uses. It has zero chat logic of its own — it doesn't know
 * what LOGIN or JOIN mean, it just moves text between two transports. That
 * split is deliberate: ChatServer remains the actual project; this is only a
 * presentation-layer adapter, exactly as described in the milestone 1 README.
 *
 * It also doubles as a tiny static file server for the UI itself (index.html
 * / style.css / app.js, bundled as classpath resources under /web), so a
 * single extra process is all you need to run — no separate web server.
 *
 * WebSocket handshake and framing are implemented directly from RFC 6455;
 * one simplification is noted where it matters (see readWebSocketFrame).
 */
public class WebSocketBridge {

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 64 * 1024;

    public static void main(String[] args) throws IOException {
        int bridgePort = Integer.parseInt(getEnvOrDefault("BRIDGE_PORT", "8081"));
        String chatHost = getEnvOrDefault("CHAT_TCP_HOST", "localhost");
        int chatPort = Integer.parseInt(getEnvOrDefault("CHAT_TCP_PORT", "5050"));

        ExecutorService pool = Executors.newCachedThreadPool();

        try (ServerSocket serverSocket = new ServerSocket(bridgePort)) {
            System.out.println("Web bridge listening on http://localhost:" + bridgePort
                    + "  (forwarding chat traffic to " + chatHost + ":" + chatPort + ")");
            while (true) {
                Socket browserSocket = serverSocket.accept();
                pool.submit(() -> handleConnection(browserSocket, chatHost, chatPort));
            }
        }
    }

    private static String getEnvOrDefault(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    // ---------------------------------------------------------------
    // Connection dispatch: static file request, or WebSocket upgrade
    // ---------------------------------------------------------------

    private static void handleConnection(Socket browserSocket, String chatHost, int chatPort) {
        try {
            InputStream rawIn = new BufferedInputStream(browserSocket.getInputStream());
            OutputStream rawOut = new BufferedOutputStream(browserSocket.getOutputStream());

            List<String> headers = readHttpHeaders(rawIn);
            if (headers.isEmpty()) {
                closeQuietly(browserSocket);
                return;
            }

            String path = extractPath(headers.get(0));
            String wsKey = findHeader(headers, "Sec-WebSocket-Key");

            if (isWebSocketUpgrade(headers) && wsKey != null) {
                performHandshake(rawOut, wsKey);
                bridgeToChat(rawIn, rawOut, browserSocket, chatHost, chatPort);
            } else {
                serveStatic(rawOut, path);
                closeQuietly(browserSocket);
            }
        } catch (IOException e) {
            System.err.println("Bridge connection error: " + e.getMessage());
            closeQuietly(browserSocket);
        }
    }

    // ---------------------------------------------------------------
    // Minimal HTTP request-line/header parsing
    // ---------------------------------------------------------------

    private static List<String> readHttpHeaders(InputStream in) throws IOException {
        List<String> lines = new ArrayList<>();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            lines.add(line);
        }
        return lines;
    }

    /** Reads one CRLF (or bare LF) terminated line without over-reading past it. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] bytes = line.toByteArray();
                int len = bytes.length;
                if (len > 0 && bytes[len - 1] == '\r') {
                    len--;
                }
                return new String(bytes, 0, len, StandardCharsets.ISO_8859_1);
            }
            line.write(b);
        }
        return line.size() == 0 ? null : line.toString(StandardCharsets.ISO_8859_1);
    }

    private static String extractPath(String requestLine) {
        String[] parts = requestLine.split(" ");
        if (parts.length < 2) {
            return "/";
        }
        String path = parts[1];
        int q = path.indexOf('?');
        return q >= 0 ? path.substring(0, q) : path;
    }

    private static String findHeader(List<String> headers, String name) {
        String prefix = name.toLowerCase() + ":";
        for (int i = 1; i < headers.size(); i++) {
            String line = headers.get(i);
            if (line.toLowerCase().startsWith(prefix)) {
                return line.substring(prefix.length()).trim();
            }
        }
        return null;
    }

    private static boolean isWebSocketUpgrade(List<String> headers) {
        String upgrade = findHeader(headers, "Upgrade");
        return upgrade != null && upgrade.equalsIgnoreCase("websocket");
    }

    // ---------------------------------------------------------------
    // Static file serving (the UI itself, bundled under src/main/resources/web)
    // ---------------------------------------------------------------

    private static void serveStatic(OutputStream out, String path) throws IOException {
        String resourcePath = (path == null || path.equals("/")) ? "/web/index.html" : "/web" + path;

        try (InputStream resource = WebSocketBridge.class.getResourceAsStream(resourcePath)) {
            if (resource == null) {
                byte[] body = "404 not found".getBytes(StandardCharsets.UTF_8);
                writeHttpResponse(out, "404 Not Found", "text/plain", body);
                return;
            }
            byte[] data = resource.readAllBytes();
            writeHttpResponse(out, "200 OK", guessContentType(resourcePath), data);
        }
    }

    private static String guessContentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        return "application/octet-stream";
    }

    private static void writeHttpResponse(OutputStream out, String status, String contentType, byte[] body)
            throws IOException {
        String head = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    // ---------------------------------------------------------------
    // WebSocket handshake (RFC 6455 section 4)
    // ---------------------------------------------------------------

    private static void performHandshake(OutputStream out, String key) throws IOException {
        String accept = computeAcceptKey(key);
        String response = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String computeAcceptKey(String key) throws IOException {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] hash = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 not available", e);
        }
    }

    // ---------------------------------------------------------------
    // The actual bridge: browser WebSocket <-> ChatServer TCP socket
    // ---------------------------------------------------------------

    private static void bridgeToChat(InputStream wsIn, OutputStream wsOut, Socket browserSocket,
                                      String chatHost, int chatPort) {
        Socket chatSocket;
        try {
            chatSocket = new Socket(chatHost, chatPort);
        } catch (IOException e) {
            System.err.println("Could not reach chat server at " + chatHost + ":" + chatPort + " — " + e.getMessage());
            closeQuietly(browserSocket);
            return;
        }

        try {
            DataInputStream chatIn = new DataInputStream(new BufferedInputStream(chatSocket.getInputStream()));
            DataOutputStream chatOut = new DataOutputStream(new BufferedOutputStream(chatSocket.getOutputStream()));

            // Chat server -> browser: its own thread, since both directions block independently.
            Thread pump = new Thread(() -> {
                try {
                    while (true) {
                        String payload = Frame.read(chatIn);
                        writeWebSocketTextFrame(wsOut, payload);
                    }
                } catch (IOException e) {
                    // chat server closed the connection or we lost the socket — fall through to cleanup
                } finally {
                    closeQuietly(chatSocket);
                    closeQuietly(browserSocket);
                }
            });
            pump.setDaemon(true);
            pump.start();

            // Browser -> chat server: this thread.
            while (true) {
                String payload = readWebSocketTextFrame(wsIn, wsOut);
                if (payload == null) {
                    break; // browser sent a close frame or disconnected
                }
                Frame.write(chatOut, payload);
            }
        } catch (IOException e) {
            // browser side dropped — normal on tab close
        } finally {
            closeQuietly(chatSocket);
            closeQuietly(browserSocket);
        }
    }

    private static void writeWebSocketTextFrame(OutputStream out, String payload) throws IOException {
        writeWebSocketFrame(out, 0x1, payload.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeWebSocketFrame(OutputStream out, int opcode, byte[] data) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x80 | opcode); // FIN=1, given opcode
        int len = data.length;
        if (len <= 125) {
            frame.write(len);
        } else if (len <= 65535) {
            frame.write(126);
            frame.write((len >>> 8) & 0xFF);
            frame.write(len & 0xFF);
        } else {
            frame.write(127);
            for (int i = 7; i >= 0; i--) {
                frame.write((int) ((((long) len) >>> (8 * i)) & 0xFF));
            }
        }
        frame.write(data); // server-to-client frames are sent unmasked, per spec
        out.write(frame.toByteArray());
        out.flush();
    }

    /**
     * Reads one logical text message, transparently answering pings and
     * skipping other control frames along the way. Returns null on a close
     * frame or a dropped connection.
     *
     * Simplification: this assumes every data frame arrives unfragmented
     * (FIN=1), which is how real browsers send a single {@code ws.send(text)}
     * call for anything short — true for every message this chat protocol
     * produces. A message split across continuation frames (opcode 0x0)
     * would be silently ignored rather than reassembled.
     */
    private static String readWebSocketTextFrame(InputStream in, OutputStream out) throws IOException {
        while (true) {
            int b0 = in.read();
            if (b0 == -1) {
                return null;
            }
            int opcode = b0 & 0x0F;

            int b1 = readByte(in);
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;

            if (len == 126) {
                len = (readByte(in) << 8) | readByte(in);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) {
                    len = (len << 8) | readByte(in);
                }
            }
            if (len < 0 || len > MAX_FRAME_BYTES) {
                throw new IOException("WebSocket frame too large: " + len);
            }

            byte[] mask = new byte[4];
            if (masked) {
                for (int i = 0; i < 4; i++) {
                    mask[i] = (byte) readByte(in);
                }
            }

            byte[] payload = new byte[(int) len];
            readFully(in, payload);
            if (masked) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i % 4];
                }
            }

            switch (opcode) {
                case 0x1: // text
                    return new String(payload, StandardCharsets.UTF_8);
                case 0x8: // close
                    return null;
                case 0x9: // ping -> reply pong, then keep waiting for the real message
                    writeWebSocketFrame(out, 0xA, payload);
                    continue;
                default: // pong, continuation, or binary — not used by this protocol; ignore
                    continue;
            }
        }
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b == -1) {
            throw new EOFException("WebSocket stream closed mid-frame");
        }
        return b;
    }

    private static void readFully(InputStream in, byte[] buffer) throws IOException {
        int total = 0;
        while (total < buffer.length) {
            int read = in.read(buffer, total, buffer.length - total);
            if (read == -1) {
                throw new EOFException("WebSocket stream closed mid-payload");
            }
            total += read;
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}
