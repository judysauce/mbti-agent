package com.example.aicclab.repository;

import com.example.aicclab.entity.GroupChatSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface GroupChatSessionRepository extends JpaRepository<GroupChatSession, Long> {
    /**
     * 根据 userId 和 conversationId 查找群聊会话
     */
    Optional<GroupChatSession> findByUserIdAndConversationId(String userId, String conversationId);
    
    /**
     * 删除群聊会话
     */
    void deleteByUserIdAndConversationId(String userId, String conversationId);
}

