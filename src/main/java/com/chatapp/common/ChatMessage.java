package com.chatapp.common;

/** A single chat message, as stored and as broadcast over the wire. */
public record ChatMessage(String sender, long timestampMillis, String content) {
}
