package com.chatapp.db;

import com.chatapp.common.ChatMessage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MessageDao {

    private MessageDao() {
    }

    /**
     * Persists a message and returns the timestamp (epoch millis) it was
     * stored with, so the caller can broadcast the exact same timestamp
     * instead of re-querying the row it just inserted.
     */
    public static long insert(int roomId, int userId, String content) throws SQLException {
        long timestampMillis = System.currentTimeMillis();
        String sql = "INSERT INTO messages (room_id, user_id, content, created_at) VALUES (?, ?, ?, ?)";
        try (Connection conn = Database.getDataSource().getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, roomId);
            stmt.setInt(2, userId);
            stmt.setString(3, content);
            stmt.setTimestamp(4, new Timestamp(timestampMillis));
            stmt.executeUpdate();
        }
        return timestampMillis;
    }

    /**
     * The most recent {@code limit} messages for a room, returned oldest
     * first (ready to print top-to-bottom). Sorts and filters entirely
     * through the (room_id, created_at) composite index defined in
     * schema.sql — this is the query that index exists for.
     */
    public static List<ChatMessage> recentMessages(int roomId, int limit) throws SQLException {
        String sql = """
                SELECT u.username, m.content, m.created_at
                FROM messages m
                JOIN users u ON u.id = m.user_id
                WHERE m.room_id = ?
                ORDER BY m.created_at DESC
                LIMIT ?
                """;
        List<ChatMessage> results = new ArrayList<>();
        try (Connection conn = Database.getDataSource().getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, roomId);
            stmt.setInt(2, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(new ChatMessage(
                            rs.getString("username"),
                            rs.getTimestamp("created_at").getTime(),
                            rs.getString("content")));
                }
            }
        }
        Collections.reverse(results);
        return results;
    }
}
