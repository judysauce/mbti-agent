package com.example.aicclab.repository;

import com.example.aicclab.entity.SingleChatSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SingleChatSessionRepository extends JpaRepository<SingleChatSession, Long> {
    /**
     * 根据 userId 和 conversationId 查找单聊会话
     */
    Optional<SingleChatSession> findByUserIdAndConversationId(String userId, String conversationId);
    
    /**
     * 删除单聊会话
     */
    void deleteByUserIdAndConversationId(String userId, String conversationId);
}

