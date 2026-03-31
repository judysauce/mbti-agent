package com.example.aicclab.dto;

import java.util.List;

public class ChatHistoryResponse {
    private String userId;
    private List<ChatMessageDTO> messages;

    public ChatHistoryResponse() {
    }

    public ChatHistoryResponse(String userId, List<ChatMessageDTO> messages) {
        this.userId = userId;
        this.messages = messages;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public List<ChatMessageDTO> getMessages() {
        return messages;
    }

    public void setMessages(List<ChatMessageDTO> messages) {
        this.messages = messages;
    }
}

