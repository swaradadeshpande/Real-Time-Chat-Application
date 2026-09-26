package com.chatapp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;

public final class RoomDao {

    private RoomDao() {
    }

    public static int findOrCreate(String name) throws SQLException {
        try (Connection conn = Database.getDataSource().getConnection()) {
            Integer existing = findId(conn, name);
            if (existing != null) {
                return existing;
            }
            try (PreparedStatement insert = conn.prepareStatement(
                    "INSERT INTO rooms (name, created_at) VALUES (?, NOW())",
                    Statement.RETURN_GENERATED_KEYS)) {
                insert.setString(1, name);
                insert.executeUpdate();
                try (ResultSet keys = insert.getGeneratedKeys()) {
                    keys.next();
                    return keys.getInt(1);
                }
            } catch (SQLIntegrityConstraintViolationException raceLost) {
                Integer id = findId(conn, name);
                if (id != null) {
                    return id;
                }
                throw raceLost;
            }
        }
    }

    private static Integer findId(Connection conn, String name) throws SQLException {
        try (PreparedStatement select = conn.prepareStatement("SELECT id FROM rooms WHERE name = ?")) {
            select.setString(1, name);
            try (ResultSet rs = select.executeQuery()) {
                return rs.next() ? rs.getInt("id") : null;
            }
        }
    }

    /**
     * Adds the user to the room if they're not already a member, and stamps
     * last_seen either way — in a single explicit transaction. This is the
     * "join room + update last_seen atomically" requirement: without the
     * transaction boundary, a crash between the insert and the timestamp
     * update could leave a member row with a stale last_seen forever.
     */
    public static void joinRoom(int userId, int roomId) throws SQLException {
        Connection conn = null;
        try {
            conn = Database.getDataSource().getConnection();
            conn.setAutoCommit(false);
            try (PreparedStatement upsert = conn.prepareStatement(
                    "INSERT INTO memberships (user_id, room_id, joined_at, last_seen) "
                            + "VALUES (?, ?, NOW(), NOW()) "
                            + "ON DUPLICATE KEY UPDATE last_seen = NOW()")) {
                upsert.setInt(1, userId);
                upsert.setInt(2, roomId);
                upsert.executeUpdate();
            }
            conn.commit();
        } catch (SQLException e) {
            if (conn != null) {
                conn.rollback();
            }
            throw e;
        } finally {
            if (conn != null) {
                conn.setAutoCommit(true);
                conn.close();
            }
        }
    }
}
