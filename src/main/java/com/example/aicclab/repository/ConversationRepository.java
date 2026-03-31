package com.example.aicclab.repository;

import com.example.aicclab.entity.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ConversationRepository extends JpaRepository<Conversation, Long> {
    List<Conversation> findByUserIdOrderByLastMessageAtDesc(String userId);
    
    Optional<Conversation> findByUserIdAndConversationId(String userId, String conversationId);
}

