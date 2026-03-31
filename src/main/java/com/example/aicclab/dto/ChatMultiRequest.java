package com.example.aicclab.dto;

import java.util.List;

public class ChatMultiRequest {
    private String userId;
    private String conversationId;
    private String message;
    private List<String> selectedPersonaIds;

    public ChatMultiRequest() {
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

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public List<String> getSelectedPersonaIds() {
        return selectedPersonaIds;
    }

    public void setSelectedPersonaIds(List<String> selectedPersonaIds) {
        this.selectedPersonaIds = selectedPersonaIds;
    }
}

