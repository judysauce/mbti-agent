package com.example.aicclab.dto;

import java.util.List;
import java.util.Map;

public class PersonaGenerateResponse {
    private String userId;
    private Map<String, Object> profile; // core_profile
    private int count;
    private List<PersonaDTO> personas;
    private String raw; // 可选：Coze 原始文本/JSON，便于 debug

    public PersonaGenerateResponse() {
    }

    public PersonaGenerateResponse(String userId, int count, List<PersonaDTO> personas) {
        this.userId = userId;
        this.count = count;
        this.personas = personas;
    }
    
    public PersonaGenerateResponse(String userId, Map<String, Object> profile, int count, List<PersonaDTO> personas) {
        this.userId = userId;
        this.profile = profile;
        this.count = count;
        this.personas = personas;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public List<PersonaDTO> getPersonas() {
        return personas;
    }

    public void setPersonas(List<PersonaDTO> personas) {
        this.personas = personas;
    }

    public Map<String, Object> getProfile() {
        return profile;
    }

    public void setProfile(Map<String, Object> profile) {
        this.profile = profile;
    }

    public String getRaw() {
        return raw;
    }

    public void setRaw(String raw) {
        this.raw = raw;
    }
}

