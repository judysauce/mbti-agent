package com.example.aicclab.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * 群聊会话（人格锁定）
 */
@Entity
@Table(name = "group_chat_sessions",
       indexes = {
           @Index(name = "idx_group_chat_user_conversation", columnList = "userId,conversationId"),
           @Index(name = "idx_group_chat_user_id", columnList = "userId")
       },
       uniqueConstraints = {
           @UniqueConstraint(name = "uk_group_chat_user_conversation", columnNames = {"userId", "conversationId"})
       })
public class GroupChatSession {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String userId;

    @Column(nullable = false, length = 100)
    private String conversationId;

    @Column(nullable = false, length = 500)
    private String lockedPersonaIds; // JSON 数组字符串或逗号分隔

    @Column(nullable = false)
    private LocalDateTime lockedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (lockedAt == null) {
            lockedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // Constructors
    public GroupChatSession() {
    }

    public GroupChatSession(String userId, String conversationId, String lockedPersonaIds) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.lockedPersonaIds = lockedPersonaIds;
        LocalDateTime now = LocalDateTime.now();
        this.lockedAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    // Getters and Setters
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getConversationId() {
        return conversationId;
    }

    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }

    public String getLockedPersonaIds() {
        return lockedPersonaIds;
    }

    public void setLockedPersonaIds(String lockedPersonaIds) {
        this.lockedPersonaIds = lockedPersonaIds;
    }

    public LocalDateTime getLockedAt() {
        return lockedAt;
    }

    public void setLockedAt(LocalDateTime lockedAt) {
        this.lockedAt = lockedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}

