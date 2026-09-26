package com.chatapp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;

public final class UserDao {

    private UserDao() {
    }

    /**
     * Finds a user by username, creating the row if it doesn't exist yet.
     * Two threads can race here (two clients logging in with a new username
     * at the same instant); the UNIQUE constraint on users.username is the
     * actual source of truth, and the catch block just re-reads the row the
     * other thread won the race to insert, instead of failing the request.
     */
    public static int findOrCreate(String username) throws SQLException {
        try (Connection conn = Database.getDataSource().getConnection()) {
            Integer existing = findId(conn, username);
            if (existing != null) {
                return existing;
            }
            try (PreparedStatement insert = conn.prepareStatement(
                    "INSERT INTO users (username, created_at) VALUES (?, NOW())",
                    Statement.RETURN_GENERATED_KEYS)) {
                insert.setString(1, username);
                insert.executeUpdate();
                try (ResultSet keys = insert.getGeneratedKeys()) {
                    keys.next();
                    return keys.getInt(1);
                }
            } catch (SQLIntegrityConstraintViolationException raceLost) {
                Integer id = findId(conn, username);
                if (id != null) {
                    return id;
                }
                throw raceLost;
            }
        }
    }

    private static Integer findId(Connection conn, String username) throws SQLException {
        try (PreparedStatement select = conn.prepareStatement("SELECT id FROM users WHERE username = ?")) {
            select.setString(1, username);
            try (ResultSet rs = select.executeQuery()) {
                return rs.next() ? rs.getInt("id") : null;
            }
        }
    }
}
