package com.example.aicclab.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class ChatMultiResponse {
    private String userId;
    private String conversationId;
    private String mode;
    private String displayText;
    private Payload payload;
    private String raw; // 可选，用于调试
    private List<PersonaReply> replies;
    private boolean selectionLocked; // 群聊人格是否已锁定
    private List<String> lockedPersonaIds; // 锁定的 personaIds 列表

    public ChatMultiResponse() {
    }

    public ChatMultiResponse(String userId, String conversationId, String mode, 
                            String displayText, Payload payload, String raw,
                            List<PersonaReply> replies, boolean selectionLocked, List<String> lockedPersonaIds) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.mode = mode;
        this.displayText = displayText;
        this.payload = payload;
        this.raw = raw;
        this.replies = replies;
        this.selectionLocked = selectionLocked;
        this.lockedPersonaIds = lockedPersonaIds != null ? lockedPersonaIds : new ArrayList<>();
    }
    
    // 兼容旧构造方法
    public ChatMultiResponse(String userId, String conversationId, String mode, 
                            String cleanedMessage, List<String> selectedPersonaIds, 
                            List<PersonaReply> replies) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.mode = mode;
        this.displayText = "";
        this.payload = new Payload("group_chat", "1.0", cleanedMessage, selectedPersonaIds);
        this.raw = null;
        this.replies = replies;
        this.selectionLocked = false;
        this.lockedPersonaIds = new ArrayList<>();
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

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getDisplayText() {
        return displayText;
    }

    public void setDisplayText(String displayText) {
        this.displayText = displayText;
    }

    public Payload getPayload() {
        return payload;
    }

    public void setPayload(Payload payload) {
        this.payload = payload;
    }

    public String getRaw() {
        return raw;
    }

    public void setRaw(String raw) {
        this.raw = raw;
    }

    public List<PersonaReply> getReplies() {
        return replies;
    }

    public void setReplies(List<PersonaReply> replies) {
        this.replies = replies;
    }

    public boolean isSelectionLocked() {
        return selectionLocked;
    }

    public void setSelectionLocked(boolean selectionLocked) {
        this.selectionLocked = selectionLocked;
    }

    public List<String> getLockedPersonaIds() {
        return lockedPersonaIds;
    }

    public void setLockedPersonaIds(List<String> lockedPersonaIds) {
        this.lockedPersonaIds = lockedPersonaIds != null ? lockedPersonaIds : new ArrayList<>();
    }

    public static class PersonaReply {
        private String personaId;
        private String mbti;
        private String content;
        private String emotionTag;
        private boolean hasCoreInsight;
        private String coreInsightNote;
        private LocalDateTime timestamp;

        public PersonaReply() {
        }

        public PersonaReply(String personaId, String mbti, String content, String emotionTag, 
                           boolean hasCoreInsight, String coreInsightNote, LocalDateTime timestamp) {
            this.personaId = personaId;
            this.mbti = mbti;
            this.content = content;
            this.emotionTag = emotionTag;
            this.hasCoreInsight = hasCoreInsight;
            this.coreInsightNote = coreInsightNote;
            this.timestamp = timestamp;
        }

        public String getPersonaId() {
            return personaId;
        }

        public void setPersonaId(String personaId) {
            this.personaId = personaId;
        }

        public String getMbti() {
            return mbti;
        }

        public void setMbti(String mbti) {
            this.mbti = mbti;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }

        public String getEmotionTag() {
            return emotionTag;
        }

        public void setEmotionTag(String emotionTag) {
            this.emotionTag = emotionTag;
        }

        public boolean isHasCoreInsight() {
            return hasCoreInsight;
        }

        public void setHasCoreInsight(boolean hasCoreInsight) {
            this.hasCoreInsight = hasCoreInsight;
        }

        public String getCoreInsightNote() {
            return coreInsightNote;
        }

        public void setCoreInsightNote(String coreInsightNote) {
            this.coreInsightNote = coreInsightNote;
        }

        public LocalDateTime getTimestamp() {
            return timestamp;
        }

        public void setTimestamp(LocalDateTime timestamp) {
            this.timestamp = timestamp;
        }
    }

    /**
     * Payload 数据结构（双通道的 result_json）
     */
    public static class Payload {
        private String operation;
        private String schemaVersion;
        private String cleanedMessage;
        private List<String> selectedPersonaIds;
        private List<PersonaReply> replies;

        public Payload() {
        }

        public Payload(String operation, String schemaVersion, String cleanedMessage, 
                      List<String> selectedPersonaIds) {
            this.operation = operation;
            this.schemaVersion = schemaVersion;
            this.cleanedMessage = cleanedMessage;
            this.selectedPersonaIds = selectedPersonaIds;
        }

        public String getOperation() {
            return operation;
        }

        public void setOperation(String operation) {
            this.operation = operation;
        }

        public String getSchemaVersion() {
            return schemaVersion;
        }

        public void setSchemaVersion(String schemaVersion) {
            this.schemaVersion = schemaVersion;
        }

        public String getCleanedMessage() {
            return cleanedMessage;
        }

        public void setCleanedMessage(String cleanedMessage) {
            this.cleanedMessage = cleanedMessage;
        }

        public List<String> getSelectedPersonaIds() {
            return selectedPersonaIds;
        }

        public void setSelectedPersonaIds(List<String> selectedPersonaIds) {
            this.selectedPersonaIds = selectedPersonaIds;
        }

        public List<PersonaReply> getReplies() {
            return replies;
        }

        public void setReplies(List<PersonaReply> replies) {
            this.replies = replies;
        }
    }
}

