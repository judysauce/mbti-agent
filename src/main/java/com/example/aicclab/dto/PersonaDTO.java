package com.example.aicclab.dto;

public class PersonaDTO {
    private String personaId;
    private String mbti;
    private Object personaJson; // 可以是 String 或 Map

    public PersonaDTO() {
    }

    public PersonaDTO(String personaId, String mbti, Object personaJson) {
        this.personaId = personaId;
        this.mbti = mbti;
        this.personaJson = personaJson;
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

    public Object getPersonaJson() {
        return personaJson;
    }

    public void setPersonaJson(Object personaJson) {
        this.personaJson = personaJson;
    }
}

