package com.example.aicclab.dto;

import java.util.List;

public class PersonaResponse {
    private String userId;
    private List<PersonaDTO> personas;

    public PersonaResponse() {
    }

    public PersonaResponse(String userId, List<PersonaDTO> personas) {
        this.userId = userId;
        this.personas = personas;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public List<PersonaDTO> getPersonas() {
        return personas;
    }

    public void setPersonas(List<PersonaDTO> personas) {
        this.personas = personas;
    }
}

