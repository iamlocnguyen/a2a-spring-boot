package dev.a2a.dto;

/**
 * Normalized reply returned by an outbound A2A {@code message/send} or {@code SendMessage} call.
 *
 * @param taskId    Remote A2A task identifier (nullable if peer returned a bare Message).
 * @param contextId Remote A2A context identifier (nullable).
 * @param state     Normalized lowercase task state (e.g. {@code completed}, {@code input-required}, {@code working}).
 * @param text      Extracted plain-text reply content from the peer.
 */
public record PeerReply(String taskId, String contextId, String state, String text) {}
