package com.example.aicclab.dto;

public class AnonymousAuthResponse {
    private String userId;

    public AnonymousAuthResponse() {
    }

    public AnonymousAuthResponse(String userId) {
        this.userId = userId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }
}

