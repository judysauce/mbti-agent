package com.example.aicclab.dto;

import java.util.List;
import java.util.Map;

public class PersonaGenerateRequest {
    private String userId;
    private Map<String, Object> profilePatch;

    public PersonaGenerateRequest() {
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Map<String, Object> getProfilePatch() {
        return profilePatch;
    }

    public void setProfilePatch(Map<String, Object> profilePatch) {
        this.profilePatch = profilePatch;
    }
}

