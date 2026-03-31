package com.example.aicclab.repository;

import com.example.aicclab.entity.CoreProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CoreProfileRepository extends JpaRepository<CoreProfile, Long> {
    @Query("SELECT cp FROM CoreProfile cp WHERE cp.userId = :userId ORDER BY cp.updatedAt DESC")
    List<CoreProfile> findByUserIdOrderByUpdatedAtDesc(String userId);
    
    default Optional<CoreProfile> findLatestByUserId(String userId) {
        List<CoreProfile> profiles = findByUserIdOrderByUpdatedAtDesc(userId);
        return profiles.isEmpty() ? Optional.empty() : Optional.of(profiles.get(0));
    }
}

