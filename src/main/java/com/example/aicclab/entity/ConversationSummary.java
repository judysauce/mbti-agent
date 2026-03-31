package com.example.aicclab.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * 会话摘要实体（长期记忆）
 */
@Entity
@Table(name = "conversation_summaries", 
       indexes = {
           @Index(name = "idx_user_conversation", columnList = "userId,conversationId"),
           @Index(name = "idx_user_id", columnList = "userId")
       },
       uniqueConstraints = {
           @UniqueConstraint(name = "uk_user_conversation", columnNames = {"userId", "conversationId"})
       })
public class ConversationSummary {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String userId;

    @Column(nullable = false, length = 100)
    private String conversationId;

    @Column(length = 20)
    private String schemaVersion = "1.0";

    @Column(length = 2000)
    private String summaryText;

    @Column(length = 20000)
    private String summaryJson;

    @Column
    private Long lastSummarizedMessageId;

    @Column
    private Integer messageCountAtSummarize;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Column(length = 20000)
    private String rawModelOutput;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // Constructors
    public ConversationSummary() {
    }

    public ConversationSummary(String userId, String conversationId) {
        this.userId = userId;
        this.conversationId = conversationId;
    }

    // Getters and Setters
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

    public String getSchemaVersion() {
        return schemaVersion;
    }

    public void setSchemaVersion(String schemaVersion) {
        this.schemaVersion = schemaVersion;
    }

    public String getSummaryText() {
        return summaryText;
    }

    public void setSummaryText(String summaryText) {
        this.summaryText = summaryText;
    }

    public String getSummaryJson() {
        return summaryJson;
    }

    public void setSummaryJson(String summaryJson) {
        this.summaryJson = summaryJson;
    }

    public Long getLastSummarizedMessageId() {
        return lastSummarizedMessageId;
    }

    public void setLastSummarizedMessageId(Long lastSummarizedMessageId) {
        this.lastSummarizedMessageId = lastSummarizedMessageId;
    }

    public Integer getMessageCountAtSummarize() {
        return messageCountAtSummarize;
    }

    public void setMessageCountAtSummarize(Integer messageCountAtSummarize) {
        this.messageCountAtSummarize = messageCountAtSummarize;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getRawModelOutput() {
        return rawModelOutput;
    }

    public void setRawModelOutput(String rawModelOutput) {
        this.rawModelOutput = rawModelOutput;
    }
}

