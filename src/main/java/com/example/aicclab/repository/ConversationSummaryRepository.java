package com.example.aicclab.repository;

import com.example.aicclab.entity.ConversationSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ConversationSummaryRepository extends JpaRepository<ConversationSummary, Long> {
    /**
     * 根据 userId 和 conversationId 查找摘要
     */
    Optional<ConversationSummary> findByUserIdAndConversationId(String userId, String conversationId);
    
    /**
     * 删除会话的摘要
     */
    void deleteByUserIdAndConversationId(String userId, String conversationId);
}

