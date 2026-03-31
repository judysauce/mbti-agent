package com.example.aicclab.dto;

import java.util.List;

public class ChatSendRequest {
    private String userId;
    private String conversationId; // 会话 ID
    private String message;
    private String mode; // 'single', 'group', 'all'
    private List<String> selectedPersonaIds; // 用于 single 或 group 模式

    public ChatSendRequest() {
    }

    public ChatSendRequest(String userId, String message) {
        this.userId = userId;
        this.message = message;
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

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public List<String> getSelectedPersonaIds() {
        return selectedPersonaIds;
    }

    public void setSelectedPersonaIds(List<String> selectedPersonaIds) {
        this.selectedPersonaIds = selectedPersonaIds;
    }
}

