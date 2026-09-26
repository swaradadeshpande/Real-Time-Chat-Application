package com.chatapp.server;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Which ClientHandlers are currently subscribed to each room, kept in
 * memory for fast fan-out. This is deliberately separate from the DBMS
 * membership table: memberships in MySQL are the durable "who has ever
 * joined this room" record, while this registry is "who is connected and
 * listening right now" — it's rebuilt from scratch every time the server
 * restarts.
 *
 * CopyOnWriteArraySet is the right call here: broadcasts (reads) happen far
 * more often than joins/leaves (writes), so paying a copy cost on the rare
 * write buys lock-free, safe iteration on every broadcast.
 */
public final class RoomRegistry {

    private final ConcurrentHashMap<String, Set<ClientHandler>> roomsToClients = new ConcurrentHashMap<>();

    public void subscribe(String room, ClientHandler client) {
        roomsToClients.computeIfAbsent(room, r -> new CopyOnWriteArraySet<>()).add(client);
    }

    public void unsubscribe(String room, ClientHandler client) {
        Set<ClientHandler> clients = roomsToClients.get(room);
        if (clients != null) {
            clients.remove(client);
        }
    }

    /** Sends payload to every subscriber of room except exclude (typically the sender, who already got their own echo). */
    public void broadcast(String room, String payload, ClientHandler exclude) {
        Set<ClientHandler> clients = roomsToClients.get(room);
        if (clients == null) {
            return;
        }
        for (ClientHandler client : clients) {
            if (client != exclude) {
                client.trySend(payload);
            }
        }
    }

    public int memberCount(String room) {
        Set<ClientHandler> clients = roomsToClients.get(room);
        return clients == null ? 0 : clients.size();
    }
}
