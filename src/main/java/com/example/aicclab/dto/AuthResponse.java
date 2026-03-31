package com.example.aicclab.dto;

public class AuthResponse {
    private boolean ok;
    private String userId;
    private String username;
    private String error;
    private String message;

    public AuthResponse() {
    }

    public AuthResponse(boolean ok) {
        this.ok = ok;
    }

    public AuthResponse(boolean ok, String userId, String username) {
        this.ok = ok;
        this.userId = userId;
        this.username = username;
    }
    
    // 便捷构造方法：只有错误消息
    public static AuthResponse error(String error, String message) {
        AuthResponse response = new AuthResponse(false);
        response.setError(error);
        response.setMessage(message);
        return response;
    }

    public boolean isOk() {
        return ok;
    }

    public void setOk(boolean ok) {
        this.ok = ok;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}

