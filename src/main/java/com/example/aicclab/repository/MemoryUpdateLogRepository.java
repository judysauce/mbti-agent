package com.example.aicclab.repository;

import com.example.aicclab.entity.MemoryUpdateLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MemoryUpdateLogRepository extends JpaRepository<MemoryUpdateLog, Long> {
    /**
     * 根据 userId 和 conversationId 查找日志
     */
    List<MemoryUpdateLog> findByUserIdAndConversationIdOrderByCreatedAtDesc(String userId, String conversationId);
    
    /**
     * 根据 userId 查找日志
     */
    List<MemoryUpdateLog> findByUserIdOrderByCreatedAtDesc(String userId);
    
    /**
     * 删除会话的记忆更新日志
     */
    void deleteByUserIdAndConversationId(String userId, String conversationId);
}

