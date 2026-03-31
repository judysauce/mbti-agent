package com.example.aicclab.repository;

import com.example.aicclab.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MessageRepository extends JpaRepository<Message, Long> {
    List<Message> findByUserIdOrderByCreatedAtAsc(String userId);
    
    List<Message> findByUserIdAndConversationIdOrderByCreatedAtAsc(String userId, String conversationId);
    
    List<Message> findByUserIdAndConversationIdOrderByCreatedAtDesc(String userId, String conversationId, Pageable pageable);
    
    @Query("SELECT m FROM Message m WHERE m.userId = :userId AND m.conversationId = :conversationId ORDER BY m.createdAt ASC")
    List<Message> findRecentMessagesByConversation(@Param("userId") String userId, 
                                                    @Param("conversationId") String conversationId, 
                                                    Pageable pageable);
    
    /**
     * 统计会话中的消息总数
     */
    long countByUserIdAndConversationId(String userId, String conversationId);
    
    /**
     * 删除会话的所有消息
     */
    void deleteByUserIdAndConversationId(String userId, String conversationId);
}

