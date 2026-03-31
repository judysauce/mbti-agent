package com.example.aicclab.dto;

import java.time.LocalDateTime;
import java.util.List;

public class ConversationDTO {
    private String conversationId;
    private String type; // "single" or "group"
    private String title;
    private List<String> personaIds;
    private LocalDateTime updatedAt;

    public ConversationDTO() {
    }

    public ConversationDTO(String conversationId, String type, String title, List<String> personaIds, LocalDateTime updatedAt) {
        this.conversationId = conversationId;
        this.type = type;
        this.title = title;
        this.personaIds = personaIds;
        this.updatedAt = updatedAt;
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

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public List<String> getPersonaIds() {
        return personaIds;
    }

    public void setPersonaIds(List<String> personaIds) {
        this.personaIds = personaIds;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}

