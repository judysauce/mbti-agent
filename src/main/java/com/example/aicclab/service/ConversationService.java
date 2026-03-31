package com.example.aicclab.service;

import com.example.aicclab.dto.ConversationDTO;
import com.example.aicclab.entity.Conversation;
import com.example.aicclab.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ConversationService {
    private static final Logger logger = LoggerFactory.getLogger(ConversationService.class);
    private final ConversationRepository conversationRepository;
    private final UserRepository userRepository;
    private final MessageRepository messageRepository;
    private final ConversationSummaryRepository summaryRepository;
    private final GroupChatSessionRepository groupChatSessionRepository;
    private final SingleChatSessionRepository singleChatSessionRepository;
    private final MemoryUpdateLogRepository memoryUpdateLogRepository;

    public ConversationService(ConversationRepository conversationRepository, UserRepository userRepository,
                               MessageRepository messageRepository, ConversationSummaryRepository summaryRepository,
                               GroupChatSessionRepository groupChatSessionRepository,
                               SingleChatSessionRepository singleChatSessionRepository,
                               MemoryUpdateLogRepository memoryUpdateLogRepository) {
        this.conversationRepository = conversationRepository;
        this.userRepository = userRepository;
        this.messageRepository = messageRepository;
        this.summaryRepository = summaryRepository;
        this.groupChatSessionRepository = groupChatSessionRepository;
        this.singleChatSessionRepository = singleChatSessionRepository;
        this.memoryUpdateLogRepository = memoryUpdateLogRepository;
    }

    /**
     * 创建新会话（旧版本，保持兼容）
     */
    @Transactional
    public Conversation createConversation(String userId) {
        return createConversation(userId, null, null);
    }

    /**
     * 创建新会话（支持 type 和 personaIds）
     */
    @Transactional
    public Conversation createConversation(String userId, String type, List<String> personaIds) {
        // 校验用户存在
        if (!userRepository.findByUserId(userId).isPresent()) {
            throw new IllegalArgumentException("USER_NOT_FOUND: User with userId=" + userId + " does not exist");
        }

        // 校验 type 和 personaIds
        if (type != null) {
            if (!type.equals("single") && !type.equals("group")) {
                throw new IllegalArgumentException("INVALID_TYPE: type must be 'single' or 'group'");
            }
            
            if (personaIds == null || personaIds.isEmpty()) {
                throw new IllegalArgumentException("INVALID_REQUEST: personaIds is required when type is specified");
            }
            
            // 校验 MBTI 列表
            List<String> validMbtiTypes = List.of(
                "INTJ", "INTP", "ENTJ", "ENTP",
                "INFJ", "INFP", "ENFJ", "ENFP",
                "ISTJ", "ISFJ", "ESTJ", "ESFJ",
                "ISTP", "ISFP", "ESTP", "ESFP"
            );
            
            for (String personaId : personaIds) {
                if (!validMbtiTypes.contains(personaId)) {
                    throw new IllegalArgumentException("INVALID_PERSONA_ID: " + personaId + " is not a valid MBTI type");
                }
            }
            
            // 校验数量
            if (type.equals("single") && personaIds.size() != 1) {
                throw new IllegalArgumentException("INVALID_REQUEST: single type requires exactly 1 personaId");
            }
            if (type.equals("group") && personaIds.size() < 2) {
                throw new IllegalArgumentException("INVALID_REQUEST: group type requires at least 2 personaIds");
            }
        }

        // 生成 conversationId
        String conversationId = UUID.randomUUID().toString();
        
        // 生成标题
        String title;
        if (type != null && personaIds != null && !personaIds.isEmpty()) {
            if (type.equals("single")) {
                title = personaIds.get(0) + " 单聊";
            } else {
                title = String.join("+", personaIds) + " 群聊";
            }
        } else {
            title = "新对话";
        }
        
        // 创建会话
        Conversation conversation = new Conversation(userId, conversationId, title);
        if (type != null) {
            conversation.setType(type);
        }
        if (personaIds != null && !personaIds.isEmpty()) {
            // 保存为逗号分隔的字符串
            conversation.setPersonaIds(String.join(",", personaIds));
        }
        conversation = conversationRepository.save(conversation);
        
        // 如果是 group，创建 GroupChatSession
        if (type != null && type.equals("group") && personaIds != null && !personaIds.isEmpty()) {
            try {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                String lockedIdsJson = mapper.writeValueAsString(personaIds);
                com.example.aicclab.entity.GroupChatSession groupSession = 
                    new com.example.aicclab.entity.GroupChatSession(userId, conversationId, lockedIdsJson);
                groupChatSessionRepository.save(groupSession);
                logger.info("Created GroupChatSession: userId={}, conversationId={}, lockedPersonaIds={}", 
                        userId, conversationId, personaIds);
            } catch (Exception e) {
                logger.warn("Failed to create GroupChatSession: {}", e.getMessage());
            }
        }
        
        // 如果是 single，创建 SingleChatSession
        if (type != null && type.equals("single") && personaIds != null && personaIds.size() == 1) {
            try {
                com.example.aicclab.entity.SingleChatSession singleSession = 
                    new com.example.aicclab.entity.SingleChatSession(userId, conversationId, personaIds.get(0));
                singleChatSessionRepository.save(singleSession);
                logger.info("Created SingleChatSession: userId={}, conversationId={}, lockedPersonaId={}", 
                        userId, conversationId, personaIds.get(0));
            } catch (Exception e) {
                logger.warn("Failed to create SingleChatSession: {}", e.getMessage());
            }
        }
        
        logger.info("Created new conversation: userId={}, conversationId={}, type={}, title={}", 
                userId, conversationId, type, title);
        return conversation;
    }

    /**
     * 获取用户的会话列表
     */
    public List<ConversationDTO> getConversationsByUserId(String userId) {
        // 校验用户存在
        if (!userRepository.findByUserId(userId).isPresent()) {
            throw new IllegalArgumentException("USER_NOT_FOUND: User with userId=" + userId + " does not exist");
        }

        List<Conversation> conversations = conversationRepository.findByUserIdOrderByLastMessageAtDesc(userId);
        
        return conversations.stream()
                .map(conv -> {
                    String type = null;
                    List<String> personaIds = null;
                    
                    // 尝试从 SingleChatSession 获取
                    var singleSessionOpt = singleChatSessionRepository.findByUserIdAndConversationId(userId, conv.getConversationId());
                    if (singleSessionOpt.isPresent()) {
                        type = "single";
                        personaIds = List.of(singleSessionOpt.get().getLockedPersonaId());
                    } else {
                        // 尝试从 GroupChatSession 获取
                        var groupSessionOpt = groupChatSessionRepository.findByUserIdAndConversationId(userId, conv.getConversationId());
                        if (groupSessionOpt.isPresent()) {
                            type = "group";
                            String lockedPersonaIds = groupSessionOpt.get().getLockedPersonaIds();
                            if (lockedPersonaIds != null && !lockedPersonaIds.isEmpty()) {
                                // 解析逗号分隔或 JSON 字符串
                                if (lockedPersonaIds.startsWith("[")) {
                                try {
                                    com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                    @SuppressWarnings("unchecked")
                                    List<String> parsedIds = mapper.readValue(lockedPersonaIds, java.util.List.class);
                                    personaIds = parsedIds;
                                    } catch (Exception e) {
                                        personaIds = java.util.Arrays.asList(lockedPersonaIds.split(","));
                                    }
                                } else {
                                    personaIds = java.util.Arrays.asList(lockedPersonaIds.split(","));
                                }
                            }
                        }
                    }
                    
                    // 如果 Conversation 实体本身有 type 和 personaIds，优先使用
                    if (conv.getType() != null) {
                        type = conv.getType();
                    }
                    if (conv.getPersonaIds() != null && !conv.getPersonaIds().isEmpty()) {
                        String idsStr = conv.getPersonaIds();
                        if (idsStr.startsWith("[")) {
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                @SuppressWarnings("unchecked")
                                List<String> parsedIds = mapper.readValue(idsStr, java.util.List.class);
                                personaIds = parsedIds;
                            } catch (Exception e) {
                                personaIds = java.util.Arrays.asList(idsStr.split(","));
                            }
                        } else {
                            personaIds = java.util.Arrays.asList(idsStr.split(","));
                        }
                    }
                    
                    return new ConversationDTO(
                            conv.getConversationId(),
                            type,
                            conv.getTitle(),
                            personaIds != null ? personaIds : java.util.Collections.emptyList(),
                            conv.getUpdatedAt()
                    );
                })
                .collect(Collectors.toList());
    }

    /**
     * 获取会话（校验 userId 和 conversationId 匹配）
     */
    public Conversation getConversation(String userId, String conversationId) {
        return conversationRepository.findByUserIdAndConversationId(userId, conversationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "CONVERSATION_NOT_FOUND: Conversation with userId=" + userId + 
                        " and conversationId=" + conversationId + " does not exist"));
    }

    /**
     * 获取 SingleChatSession
     */
    public Optional<com.example.aicclab.entity.SingleChatSession> getSingleChatSession(String userId, String conversationId) {
        return singleChatSessionRepository.findByUserIdAndConversationId(userId, conversationId);
    }

    /**
     * 获取 GroupChatSession
     */
    public Optional<com.example.aicclab.entity.GroupChatSession> getGroupChatSession(String userId, String conversationId) {
        return groupChatSessionRepository.findByUserIdAndConversationId(userId, conversationId);
    }

    /**
     * 获取会话的消息列表
     */
    public List<com.example.aicclab.dto.ChatMessageDTO> getConversationMessages(String userId, String conversationId) {
        // 校验会话存在
        getConversation(userId, conversationId);
        
        // 获取消息列表
        List<com.example.aicclab.entity.Message> messages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtAsc(userId, conversationId);
        
        // 转换为 DTO
        return messages.stream()
                .map(msg -> new com.example.aicclab.dto.ChatMessageDTO(
                        msg.getRole(),
                        msg.getPersonaId(),
                        msg.getContent(),
                        msg.getEmotionTag(),
                        msg.getHasCoreInsight(),
                        msg.getCoreInsightNote(),
                        msg.getCreatedAt()
                ))
                .collect(Collectors.toList());
    }

    /**
     * 更新会话的最后消息时间
     */
    @Transactional
    public void updateLastMessageAt(String userId, String conversationId) {
        Conversation conversation = conversationRepository.findByUserIdAndConversationId(userId, conversationId)
                .orElse(null);
        
        if (conversation != null) {
            LocalDateTime now = LocalDateTime.now();
            conversation.setLastMessageAt(now);
            conversation.setUpdatedAt(now);
            conversationRepository.save(conversation);
            logger.debug("Updated lastMessageAt for conversation: userId={}, conversationId={}", userId, conversationId);
        }
    }

    /**
     * 删除会话及其所有关联数据
     */
    @Transactional
    public void deleteConversation(String userId, String conversationId) {
        // 校验会话存在且属于该用户
        Conversation conversation = conversationRepository.findByUserIdAndConversationId(userId, conversationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "CONVERSATION_NOT_FOUND: Conversation with userId=" + userId + 
                        " and conversationId=" + conversationId + " does not exist"));
        
        // 删除关联数据（按依赖顺序）
        // 1. 删除消息
        messageRepository.deleteByUserIdAndConversationId(userId, conversationId);
        logger.debug("Deleted messages for conversation: userId={}, conversationId={}", userId, conversationId);
        
        // 2. 删除会话摘要
        summaryRepository.deleteByUserIdAndConversationId(userId, conversationId);
        logger.debug("Deleted summary for conversation: userId={}, conversationId={}", userId, conversationId);
        
        // 3. 删除群聊会话
        groupChatSessionRepository.deleteByUserIdAndConversationId(userId, conversationId);
        logger.debug("Deleted group chat session for conversation: userId={}, conversationId={}", userId, conversationId);
        
        // 4. 删除单聊会话
        singleChatSessionRepository.deleteByUserIdAndConversationId(userId, conversationId);
        logger.debug("Deleted single chat session for conversation: userId={}, conversationId={}", userId, conversationId);
        
        // 5. 删除记忆更新日志
        memoryUpdateLogRepository.deleteByUserIdAndConversationId(userId, conversationId);
        logger.debug("Deleted memory update logs for conversation: userId={}, conversationId={}", userId, conversationId);
        
        // 6. 删除会话本身
        conversationRepository.delete(conversation);
        logger.info("Deleted conversation: userId={}, conversationId={}", userId, conversationId);
    }
}

