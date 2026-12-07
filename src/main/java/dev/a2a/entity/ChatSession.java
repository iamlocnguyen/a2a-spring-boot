package dev.a2a.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "chat_sessions",
        indexes = @Index(name = "idx_chat_sessions_updated_at", columnList = "updated_at"))
public class ChatSession {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "title", length = 120)
    private String title;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatSession() {}

    public ChatSession(String title, Instant now) {
        this.title = title;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void renameIfUntitled(String generatedTitle, Instant now) {
        if (this.title == null && generatedTitle != null && !generatedTitle.isBlank()) {
            this.title = generatedTitle;
            this.updatedAt = now;
        }
    }

    public void touch(Instant now) {
        this.updatedAt = now;
    }
}
