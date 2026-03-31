package com.example.aicclab.repository;

import com.example.aicclab.entity.Persona;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PersonaRepository extends JpaRepository<Persona, Long> {
    List<Persona> findByUserId(String userId);
    
    Optional<Persona> findByUserIdAndPersonaId(String userId, String personaId);
    
    void deleteByUserId(String userId);
}

