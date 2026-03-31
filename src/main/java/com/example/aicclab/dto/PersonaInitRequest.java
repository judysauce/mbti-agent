package com.example.aicclab.dto;

import java.util.List;
import java.util.Map;

public class PersonaInitRequest {
    private String userId;
    private List<PersonaData> personas;

    public PersonaInitRequest() {
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public List<PersonaData> getPersonas() {
        return personas;
    }

    public void setPersonas(List<PersonaData> personas) {
        this.personas = personas;
    }

    public static class PersonaData {
        private String personaId;
        private String mbti;
        private String personaJson;

        public PersonaData() {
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

        public String getPersonaJson() {
            return personaJson;
        }

        public void setPersonaJson(String personaJson) {
            this.personaJson = personaJson;
        }
    }
}

