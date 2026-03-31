package com.example.aicclab.dto;

import java.time.LocalDateTime;

public class ConversationCreateResponse {
    private String userId;
    private String conversationId;
    private String title;
    private LocalDateTime createdAt;

    public ConversationCreateResponse() {
    }

    public ConversationCreateResponse(String userId, String conversationId, String title, LocalDateTime createdAt) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.title = title;
        this.createdAt = createdAt;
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

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

