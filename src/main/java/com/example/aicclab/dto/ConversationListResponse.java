package com.example.aicclab.dto;

import java.util.List;

public class ConversationListResponse {
    private String userId;
    private List<ConversationDTO> conversations;

    public ConversationListResponse() {
    }

    public ConversationListResponse(String userId, List<ConversationDTO> conversations) {
        this.userId = userId;
        this.conversations = conversations;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public List<ConversationDTO> getConversations() {
        return conversations;
    }

    public void setConversations(List<ConversationDTO> conversations) {
        this.conversations = conversations;
    }
}

