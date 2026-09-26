package com.chatapp.server;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps logged-in username -> the handler serving that connection.
 * ConcurrentHashMap so many client threads can register/look up
 * concurrently without a global lock.
 */
public final class SessionManager {

    private final ConcurrentHashMap<String, ClientHandler> activeSessions = new ConcurrentHashMap<>();

    /** Returns false (and registers nothing) if the username is already taken by a live session. */
    public boolean tryRegister(String username, ClientHandler handler) {
        return activeSessions.putIfAbsent(username, handler) == null;
    }

    public void unregister(String username) {
        activeSessions.remove(username);
    }

    public int activeCount() {
        return activeSessions.size();
    }
}
