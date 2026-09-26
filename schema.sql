-- Chat application schema (MySQL 8+ / InnoDB)
--
-- Run once against a fresh MySQL instance:
--   mysql -u root -p < schema.sql

CREATE DATABASE IF NOT EXISTS chatapp
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE chatapp;

-- One row per distinct username. UNIQUE constraint is what UserDao's
-- find-or-create race-recovery logic relies on.
CREATE TABLE users (
    id          INT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(64) NOT NULL,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_users_username (username)
) ENGINE=InnoDB;

-- One row per distinct room name.
CREATE TABLE rooms (
    id          INT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(64) NOT NULL,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_rooms_name (name)
) ENGINE=InnoDB;

-- Who has ever joined which room, and when they were last seen there.
-- The composite primary key (user_id, room_id) IS the uniqueness constraint
-- that makes RoomDao.joinRoom's "ON DUPLICATE KEY UPDATE" behave as an
-- upsert: insert if new, touch last_seen if already a member.
CREATE TABLE memberships (
    user_id     INT NOT NULL,
    room_id     INT NOT NULL,
    joined_at   DATETIME NOT NULL,
    last_seen   DATETIME NOT NULL,
    PRIMARY KEY (user_id, room_id),
    CONSTRAINT fk_membership_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_membership_room FOREIGN KEY (room_id) REFERENCES rooms(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- Every message ever sent. idx_messages_room_created is the index the
-- "recent history for a room" query (MessageDao.recentMessages) depends on
-- — without it, that query would be a full table scan as messages grow.
CREATE TABLE messages (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id     INT NOT NULL,
    user_id     INT NOT NULL,
    content     TEXT NOT NULL,
    created_at  DATETIME(6) NOT NULL,
    CONSTRAINT fk_message_room FOREIGN KEY (room_id) REFERENCES rooms(id) ON DELETE CASCADE,
    CONSTRAINT fk_message_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    KEY idx_messages_room_created (room_id, created_at)
) ENGINE=InnoDB;
