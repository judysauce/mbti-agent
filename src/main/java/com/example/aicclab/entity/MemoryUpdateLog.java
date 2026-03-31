package com.example.aicclab.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * 记忆更新日志（审计用）
 */
@Entity
@Table(name = "memory_update_logs",
       indexes = {
           @Index(name = "idx_memory_user_conversation", columnList = "userId,conversationId"),
           @Index(name = "idx_memory_user_id", columnList = "userId"),
           @Index(name = "idx_memory_source_summary", columnList = "sourceSummaryId")
       })
public class MemoryUpdateLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String userId;

    @Column(nullable = false, length = 100)
    private String conversationId;

    @Column(nullable = false, length = 20)
    private String trigger; // "AUTO" / "MANUAL"

    @Column
    private Long sourceSummaryId; // 引用 ConversationSummary.id

    @Column(nullable = false, length = 50)
    private String updateType; // "CORE_PROFILE" / "PERSONA"

    @Column(length = 50)
    private String targetPersonaId; // nullable，updateType=PERSONA时必填

    @Column(columnDefinition = "TEXT")
    private String requestPayload; // 发送给 Coze 的 JSON

    @Column(columnDefinition = "TEXT")
    private String cozeRawOutput; // Coze 返回原文

    @Column(columnDefinition = "TEXT")
    private String appliedPatchJson; // 实际写入的 patch

    @Column
    private Double confidence; // 置信度

    @Column(nullable = false, length = 20)
    private String decision; // "APPLIED" / "SKIPPED" / "FAILED"

    @Column(columnDefinition = "TEXT")
    private String reason; // 跳过/失败原因

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    // Constructors
    public MemoryUpdateLog() {
    }

    public MemoryUpdateLog(String userId, String conversationId, String trigger, String updateType) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.trigger = trigger;
        this.updateType = updateType;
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

    public String getTrigger() {
        return trigger;
    }

    public void setTrigger(String trigger) {
        this.trigger = trigger;
    }

    public Long getSourceSummaryId() {
        return sourceSummaryId;
    }

    public void setSourceSummaryId(Long sourceSummaryId) {
        this.sourceSummaryId = sourceSummaryId;
    }

    public String getUpdateType() {
        return updateType;
    }

    public void setUpdateType(String updateType) {
        this.updateType = updateType;
    }

    public String getTargetPersonaId() {
        return targetPersonaId;
    }

    public void setTargetPersonaId(String targetPersonaId) {
        this.targetPersonaId = targetPersonaId;
    }

    public String getRequestPayload() {
        return requestPayload;
    }

    public void setRequestPayload(String requestPayload) {
        this.requestPayload = requestPayload;
    }

    public String getCozeRawOutput() {
        return cozeRawOutput;
    }

    public void setCozeRawOutput(String cozeRawOutput) {
        this.cozeRawOutput = cozeRawOutput;
    }

    public String getAppliedPatchJson() {
        return appliedPatchJson;
    }

    public void setAppliedPatchJson(String appliedPatchJson) {
        this.appliedPatchJson = appliedPatchJson;
    }

    public Double getConfidence() {
        return confidence;
    }

    public void setConfidence(Double confidence) {
        this.confidence = confidence;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

