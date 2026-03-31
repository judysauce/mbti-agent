package com.example.aicclab.dto;

import java.time.LocalDateTime;

public class ChatSendResponse {
    private String userId;
    private String conversationId;  // 修复：添加 conversationId 字段
    private String reply;
    private LocalDateTime timestamp;
    // 单聊锁定状态
    private boolean selectionLocked;  // 是否已锁定
    private String lockedPersonaId;   // 锁定的人格ID（单聊模式）

    public ChatSendResponse() {
    }

    public ChatSendResponse(String userId, String conversationId, String reply, LocalDateTime timestamp) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.reply = reply;
        this.timestamp = timestamp;
        this.selectionLocked = false;
        this.lockedPersonaId = null;
    }
    
    public ChatSendResponse(String userId, String conversationId, String reply, LocalDateTime timestamp, 
                           boolean selectionLocked, String lockedPersonaId) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.reply = reply;
        this.timestamp = timestamp;
        this.selectionLocked = selectionLocked;
        this.lockedPersonaId = lockedPersonaId;
    }
    
    // 兼容旧构造方法
    public ChatSendResponse(String userId, String reply, LocalDateTime timestamp) {
        this.userId = userId;
        this.conversationId = null;
        this.reply = reply;
        this.timestamp = timestamp;
        this.selectionLocked = false;
        this.lockedPersonaId = null;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getReply() {
        return reply;
    }

    public void setReply(String reply) {
        this.reply = reply;
    }

    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(LocalDateTime timestamp) {
        this.timestamp = timestamp;
    }

    public String getConversationId() {
        return conversationId;
    }

    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }

    public boolean isSelectionLocked() {
        return selectionLocked;
    }

    public void setSelectionLocked(boolean selectionLocked) {
        this.selectionLocked = selectionLocked;
    }

    public String getLockedPersonaId() {
        return lockedPersonaId;
    }

    public void setLockedPersonaId(String lockedPersonaId) {
        this.lockedPersonaId = lockedPersonaId;
    }
}

