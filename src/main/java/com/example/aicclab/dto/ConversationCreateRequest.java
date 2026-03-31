package com.example.aicclab.dto;

import java.util.List;

public class ConversationCreateRequest {
    private String userId; // 可选，后端从 session 获取
    private String type; // "single" or "group"
    private List<String> personaIds;

    public ConversationCreateRequest() {
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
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
}

