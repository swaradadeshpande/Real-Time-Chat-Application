package com.chatapp.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * A single, process-wide connection pool. Every DAO borrows a connection from
 * here per call and returns it immediately (try-with-resources) rather than
 * holding one for the lifetime of a client — with hundreds of concurrent
 * client threads, one connection per thread would exhaust MySQL's
 * max_connections almost immediately.
 */
public final class Database {

    private static volatile HikariDataSource dataSource;

    private Database() {
    }

    public static synchronized void init(String jdbcUrl, String user, String password) {
        if (dataSource != null) {
            return;
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(10);
        config.setPoolName("chat-pool");
        dataSource = new HikariDataSource(config);
    }

    public static HikariDataSource getDataSource() {
        if (dataSource == null) {
            throw new IllegalStateException("Database.init() must be called before use");
        }
        return dataSource;
    }
}
