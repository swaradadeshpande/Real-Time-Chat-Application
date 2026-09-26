package com.chatapp.server;

import com.chatapp.common.ChatMessage;
import com.chatapp.common.Frame;
import com.chatapp.db.MessageDao;
import com.chatapp.db.RoomDao;
import com.chatapp.db.UserDao;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.sql.SQLException;
import java.util.List;

/**
 * One instance per accepted connection, running on its own thread from the
 * server's fixed thread pool. Everything here is blocking I/O — that's the
 * deliberate simplicity of milestone 1; the NIO/Selector rewrite that
 * replaces this per-thread model comes in milestone 2.
 *
 * Protocol (see README for full spec), fields separated by '|':
 *   Client -> Server: LOGIN|user   JOIN|room   MSG|room|text   HISTORY|room|limit   QUIT
 *   Server -> Client: OK|...   ERR|code|message   JOINED|room|count
 *                     MSG|room|sender|epochMillis|text   HISTORY_END|room|count   SYSTEM|text
 */
public class ClientHandler implements Runnable {

    private final Socket socket;
    private final RoomRegistry roomRegistry;
    private final SessionManager sessionManager;

    private DataInputStream in;
    private DataOutputStream out;

    private volatile String username;
    private volatile String currentRoom;

    public ClientHandler(Socket socket, RoomRegistry roomRegistry, SessionManager sessionManager) {
        this.socket = socket;
        this.roomRegistry = roomRegistry;
        this.sessionManager = sessionManager;
    }

    @Override
    public void run() {
        try {
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            while (!socket.isClosed()) {
                String frame;
                try {
                    frame = Frame.read(in);
                } catch (EOFException | SocketException disconnected) {
                    break;
                }
                handleFrame(frame);
            }
        } catch (IOException e) {
            System.err.println("[" + safeName() + "] connection error: " + e.getMessage());
        } finally {
            cleanup();
        }
    }

    private void handleFrame(String frame) throws IOException {
        String[] parts = frame.split("\\|", 3);
        String command = parts[0];
        try {
            switch (command) {
                case "LOGIN" -> handleLogin(parts);
                case "JOIN" -> handleJoin(parts);
                case "MSG" -> handleMsg(parts);
                case "HISTORY" -> handleHistory(parts);
                case "QUIT" -> socket.close();
                default -> send("ERR|UNKNOWN_COMMAND|" + command);
            }
        } catch (SQLException e) {
            System.err.println("[" + safeName() + "] DB error on " + command + ": " + e.getMessage());
            send("ERR|SERVER_ERROR|database error, please retry");
        }
    }

    private void handleLogin(String[] parts) throws IOException, SQLException {
        if (username != null) {
            send("ERR|ALREADY_LOGGED_IN|" + username);
            return;
        }
        if (parts.length < 2 || parts[1].isBlank()) {
            send("ERR|BAD_LOGIN|username required");
            return;
        }
        String requested = parts[1].trim();
        if (!sessionManager.tryRegister(requested, this)) {
            send("ERR|USERNAME_TAKEN|" + requested);
            return;
        }
        UserDao.findOrCreate(requested);
        this.username = requested;
        send("OK|LOGIN|" + requested);
    }

    private void handleJoin(String[] parts) throws IOException, SQLException {
        if (username == null) {
            send("ERR|NOT_LOGGED_IN|");
            return;
        }
        if (parts.length < 2 || parts[1].isBlank()) {
            send("ERR|BAD_JOIN|room required");
            return;
        }
        String room = parts[1].trim();

        if (currentRoom != null) {
            roomRegistry.unsubscribe(currentRoom, this);
        }

        int userId = UserDao.findOrCreate(username);
        int roomId = RoomDao.findOrCreate(room);
        RoomDao.joinRoom(userId, roomId);

        currentRoom = room;
        roomRegistry.subscribe(room, this);

        send("JOINED|" + room + "|" + roomRegistry.memberCount(room));

        List<ChatMessage> history = MessageDao.recentMessages(roomId, 50);
        for (ChatMessage m : history) {
            send("MSG|" + room + "|" + m.sender() + "|" + m.timestampMillis() + "|" + m.content());
        }
        send("HISTORY_END|" + room + "|" + history.size());

        roomRegistry.broadcast(room, "SYSTEM|" + username + " joined " + room, this);
    }

    private void handleMsg(String[] parts) throws IOException, SQLException {
        if (username == null) {
            send("ERR|NOT_LOGGED_IN|");
            return;
        }
        if (currentRoom == null) {
            send("ERR|NOT_IN_ROOM|");
            return;
        }
        if (parts.length < 3) {
            send("ERR|BAD_MSG|room and content required");
            return;
        }
        String room = parts[1];
        String content = parts[2];
        if (!room.equals(currentRoom)) {
            send("ERR|WRONG_ROOM|" + room);
            return;
        }

        int userId = UserDao.findOrCreate(username);
        int roomId = RoomDao.findOrCreate(room);
        long timestampMillis = MessageDao.insert(roomId, userId, content);

        String payload = "MSG|" + room + "|" + username + "|" + timestampMillis + "|" + content;
        send(payload);
        roomRegistry.broadcast(room, payload, this);
    }

    private void handleHistory(String[] parts) throws IOException, SQLException {
        if (username == null) {
            send("ERR|NOT_LOGGED_IN|");
            return;
        }
        String room = parts.length > 1 && !parts[1].isBlank() ? parts[1] : currentRoom;
        if (room == null) {
            send("ERR|BAD_HISTORY|room required");
            return;
        }
        int limit = 50;
        if (parts.length > 2) {
            try {
                limit = Math.min(200, Integer.parseInt(parts[2]));
            } catch (NumberFormatException ignored) {
                // keep default
            }
        }
        int roomId = RoomDao.findOrCreate(room);
        List<ChatMessage> history = MessageDao.recentMessages(roomId, limit);
        for (ChatMessage m : history) {
            send("MSG|" + room + "|" + m.sender() + "|" + m.timestampMillis() + "|" + m.content());
        }
        send("HISTORY_END|" + room + "|" + history.size());
    }

    /** Called by OTHER threads during a broadcast. Never throws — a slow/dead peer must not break the sender's flow. */
    void trySend(String payload) {
        try {
            send(payload);
        } catch (IOException e) {
            System.err.println("[" + safeName() + "] failed to deliver broadcast: " + e.getMessage());
        }
    }

    private void send(String payload) throws IOException {
        Frame.write(out, payload);
    }

    private void cleanup() {
        if (currentRoom != null) {
            roomRegistry.unsubscribe(currentRoom, this);
            roomRegistry.broadcast(currentRoom, "SYSTEM|" + safeName() + " left " + currentRoom, this);
        }
        if (username != null) {
            sessionManager.unregister(username);
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // already closed
        }
        System.out.println("[" + safeName() + "] disconnected");
    }

    private String safeName() {
        return username != null ? username : String.valueOf(socket.getRemoteSocketAddress());
    }
}
