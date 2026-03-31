package com.example.aicclab.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "messages", indexes = {
    @Index(name = "idx_message_user_id", columnList = "userId"),
    @Index(name = "idx_message_conversation_id", columnList = "conversationId")
})
public class Message {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String userId;

    @Column(length = 100)
    private String conversationId;

    @Column(length = 50)
    private String personaId;

    @Column(nullable = false, length = 20)
    private String role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(length = 50)
    private String emotionTag;

    @Column(nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean hasCoreInsight = false;

    @Column(columnDefinition = "TEXT")
    private String coreInsightNote;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public Message() {
    }

    public Message(String userId, String conversationId, String personaId, String role, String content) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.personaId = personaId;
        this.role = role;
        this.content = content;
        this.createdAt = LocalDateTime.now();
    }

    public Message(String userId, String conversationId, String personaId, String role, String content,
                   String emotionTag, Boolean hasCoreInsight, String coreInsightNote) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.personaId = personaId;
        this.role = role;
        this.content = content;
        this.emotionTag = emotionTag;
        this.hasCoreInsight = hasCoreInsight != null ? hasCoreInsight : false;
        this.coreInsightNote = coreInsightNote;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public String getPersonaId() {
        return personaId;
    }

    public void setPersonaId(String personaId) {
        this.personaId = personaId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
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
        this.hasCoreInsight = hasCoreInsight != null ? hasCoreInsight : false;
    }

    public String getCoreInsightNote() {
        return coreInsightNote;
    }

    public void setCoreInsightNote(String coreInsightNote) {
        this.coreInsightNote = coreInsightNote;
    }
}

