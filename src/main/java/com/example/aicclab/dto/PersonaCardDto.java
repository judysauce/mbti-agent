package com.example.aicclab.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * PersonaCard DTO（用于 API 输出）
 * 包含 Coze 工作流输出的所有字段
 */
public class PersonaCardDto {
    // 必填字段
    private String personaId;           // persona_id (=MBTI)
    private String mbti;                 // mbti (=MBTI)
    private List<String> traits;         // traits：数组（5~8个关键词）
    private String communicationStyle;   // communication_style：字符串（1句，<=25字）
    private List<String> values;         // values：数组（3~5个）
    private List<String> conversationRules; // conversation_rules：数组（3~5条）
    
    // 强烈建议输出字段
    private String roleTitle;            // role_title：字符串（一句话职业定位，<=20字）
    private String identity;             // identity：字符串（更具体的人物身份描述，<=35字）
    private String oneLineTagline;       // one_line_tagline：字符串（人设钩子短句，<=25字）
    private List<String> signatureHabits; // signature_habits：数组（2~4条，具体到行为/口头禅）
    private List<String> strengths;     // strengths：数组（3条）
    private List<String> blindSpots;    // blind_spots：数组（2条）
    private List<String> triggers;      // triggers：数组（2条：喜欢/讨厌的触发点）
    private List<String> topics;         // topics：数组（3~6个擅长话题）
    
    // 兼容字段（向后兼容）
    private String displayName;          // displayName（从 identity 或 role_title 映射）
    private String tagline;              // tagline（从 one_line_tagline 映射）
    private String avatarUrl;            // avatarUrl（头像URL）
    
    private LocalDateTime updatedAt;

    public PersonaCardDto() {
    }

    public PersonaCardDto(String personaId, String displayName, String tagline, 
                         List<String> traits, String communicationStyle, 
                         List<String> topics, LocalDateTime updatedAt) {
        this.personaId = personaId;
        this.displayName = displayName;
        this.tagline = tagline;
        this.traits = traits;
        this.communicationStyle = communicationStyle;
        this.topics = topics;
        this.updatedAt = updatedAt;
    }

    public String getPersonaId() {
        return personaId;
    }

    public void setPersonaId(String personaId) {
        this.personaId = personaId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getTagline() {
        return tagline;
    }

    public void setTagline(String tagline) {
        this.tagline = tagline;
    }

    public List<String> getTraits() {
        return traits;
    }

    public void setTraits(List<String> traits) {
        this.traits = traits;
    }

    public String getCommunicationStyle() {
        return communicationStyle;
    }

    public void setCommunicationStyle(String communicationStyle) {
        this.communicationStyle = communicationStyle;
    }

    public List<String> getTopics() {
        return topics;
    }

    public void setTopics(List<String> topics) {
        this.topics = topics;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    // 必填字段的 getter/setter
    public String getMbti() {
        return mbti;
    }

    public void setMbti(String mbti) {
        this.mbti = mbti;
    }

    public List<String> getValues() {
        return values;
    }

    public void setValues(List<String> values) {
        this.values = values;
    }

    public List<String> getConversationRules() {
        return conversationRules;
    }

    public void setConversationRules(List<String> conversationRules) {
        this.conversationRules = conversationRules;
    }

    // 强烈建议输出字段的 getter/setter
    public String getRoleTitle() {
        return roleTitle;
    }

    public void setRoleTitle(String roleTitle) {
        this.roleTitle = roleTitle;
    }

    public String getIdentity() {
        return identity;
    }

    public void setIdentity(String identity) {
        this.identity = identity;
    }

    public String getOneLineTagline() {
        return oneLineTagline;
    }

    public void setOneLineTagline(String oneLineTagline) {
        this.oneLineTagline = oneLineTagline;
    }

    public List<String> getSignatureHabits() {
        return signatureHabits;
    }

    public void setSignatureHabits(List<String> signatureHabits) {
        this.signatureHabits = signatureHabits;
    }

    public List<String> getStrengths() {
        return strengths;
    }

    public void setStrengths(List<String> strengths) {
        this.strengths = strengths;
    }

    public List<String> getBlindSpots() {
        return blindSpots;
    }

    public void setBlindSpots(List<String> blindSpots) {
        this.blindSpots = blindSpots;
    }

    public List<String> getTriggers() {
        return triggers;
    }

    public void setTriggers(List<String> triggers) {
        this.triggers = triggers;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }
}

