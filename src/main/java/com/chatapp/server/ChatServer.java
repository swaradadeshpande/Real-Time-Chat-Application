package com.chatapp.server;

import com.chatapp.db.Database;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Milestone 1: a thread-per-connection server. accept() blocks in a loop on
 * the main thread; every accepted socket is handed to a fixed-size pool so a
 * burst of connections can't spawn unbounded threads and take the JVM down.
 *
 * Configuration is via environment variables (see README) so the same jar
 * runs against any MySQL instance without a rebuild.
 */
public class ChatServer {

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(getEnvOrDefault("CHAT_SERVER_PORT", "5050"));
        String jdbcUrl = getEnvOrDefault("CHAT_DB_URL", "jdbc:mysql://localhost:3306/chatapp");
        String dbUser = getEnvOrDefault("CHAT_DB_USER", "root");
        String dbPassword = getEnvOrDefault("CHAT_DB_PASSWORD", "");
        int poolSize = Integer.parseInt(getEnvOrDefault("CHAT_THREAD_POOL_SIZE", "200"));

        Database.init(jdbcUrl, dbUser, dbPassword);

        RoomRegistry roomRegistry = new RoomRegistry();
        SessionManager sessionManager = new SessionManager();
        ExecutorService pool = Executors.newFixedThreadPool(poolSize);

        try (ServerSocket serverSocket = new ServerSocket(port)) {
            System.out.println("Chat server listening on port " + port + " (thread pool size " + poolSize + ")");
            while (true) {
                Socket clientSocket = serverSocket.accept();
                clientSocket.setTcpNoDelay(true);
                System.out.println("Accepted " + clientSocket.getRemoteSocketAddress()
                        + " (active sessions: " + sessionManager.activeCount() + ")");
                pool.submit(new ClientHandler(clientSocket, roomRegistry, sessionManager));
            }
        }
    }

    private static String getEnvOrDefault(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
