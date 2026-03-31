package com.example.aicclab.dto;

import java.time.LocalDateTime;

public class ChatMessageDTO {
    private String role;
    private String personaId;
    private String content;
    private String emotionTag;
    private Boolean hasCoreInsight;
    private String coreInsightNote;
    private LocalDateTime timestamp;

    public ChatMessageDTO() {
    }

    public ChatMessageDTO(String role, String personaId, String content, LocalDateTime timestamp) {
        this.role = role;
        this.personaId = personaId;
        this.content = content;
        this.timestamp = timestamp;
    }

    public ChatMessageDTO(String role, String personaId, String content, String emotionTag,
                         Boolean hasCoreInsight, String coreInsightNote, LocalDateTime timestamp) {
        this.role = role;
        this.personaId = personaId;
        this.content = content;
        this.emotionTag = emotionTag;
        this.hasCoreInsight = hasCoreInsight;
        this.coreInsightNote = coreInsightNote;
        this.timestamp = timestamp;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getPersonaId() {
        return personaId;
    }

    public void setPersonaId(String personaId) {
        this.personaId = personaId;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(LocalDateTime timestamp) {
        this.timestamp = timestamp;
    }

    public String getEmotionTag() {
        return emotionTag;
    }

    public void setEmotionTag(String emotionTag) {
        this.emotionTag = emotionTag;
    }

    public Boolean getHasCoreInsight() {
        return hasCoreInsight;
    }

    public void setHasCoreInsight(Boolean hasCoreInsight) {
        this.hasCoreInsight = hasCoreInsight;
    }

    public String getCoreInsightNote() {
        return coreInsightNote;
    }

    public void setCoreInsightNote(String coreInsightNote) {
        this.coreInsightNote = coreInsightNote;
    }
}

