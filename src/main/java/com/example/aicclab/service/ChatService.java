package com.example.aicclab.service;

import com.example.aicclab.coze.CozeApiException;
import com.example.aicclab.coze.CozeClient;
import com.example.aicclab.coze.DualChannelResult;
import com.example.aicclab.coze.MultiChatResultExtractor;
import com.example.aicclab.dto.ChatMessageDTO;
import com.example.aicclab.dto.ChatMultiResponse;
import com.example.aicclab.dto.ChatSendResponse;
import com.example.aicclab.entity.GroupChatSession;
import com.example.aicclab.entity.Message;
import com.example.aicclab.entity.Persona;
import com.example.aicclab.entity.SingleChatSession;
import com.example.aicclab.entity.User;
import com.example.aicclab.repository.GroupChatSessionRepository;
import com.example.aicclab.repository.MessageRepository;
import com.example.aicclab.repository.SingleChatSessionRepository;
import com.example.aicclab.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class ChatService {
    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);
    private static final int CONTEXT_MESSAGE_COUNT = 10; // 上下文消息数量
    
    private final UserRepository userRepository;
    private final MessageRepository messageRepository;
    private final CozeClient cozeClient;
    private final ConversationService conversationService;
    private final PersonaService personaService;
    private final MultiChatResultExtractor multiChatExtractor;
    private final SummaryService summaryService;
    private final MemoryEvolutionService memoryEvolutionService;
    private final GroupChatSessionRepository groupChatSessionRepository;
    private final SingleChatSessionRepository singleChatSessionRepository;
    private final ObjectMapper objectMapper;

    public ChatService(UserRepository userRepository, MessageRepository messageRepository, 
                      CozeClient cozeClient, ConversationService conversationService,
                      PersonaService personaService, MultiChatResultExtractor multiChatExtractor,
                      SummaryService summaryService, MemoryEvolutionService memoryEvolutionService,
                      GroupChatSessionRepository groupChatSessionRepository,
                      SingleChatSessionRepository singleChatSessionRepository) {
        this.userRepository = userRepository;
        this.messageRepository = messageRepository;
        this.cozeClient = cozeClient;
        this.conversationService = conversationService;
        this.personaService = personaService;
        this.multiChatExtractor = multiChatExtractor;
        this.summaryService = summaryService;
        this.memoryEvolutionService = memoryEvolutionService;
        this.groupChatSessionRepository = groupChatSessionRepository;
        this.singleChatSessionRepository = singleChatSessionRepository;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 为人格并行调用创建专用线程池
     * 
     * @param personaCount 人格数量
     * @return 专用线程池
     */
    private ExecutorService createPersonaExecutorService(int personaCount) {
        // 核心线程数 = min(8, personaCount)
        int corePoolSize = Math.min(8, personaCount);
        // 最大线程数 = personaCount
        int maximumPoolSize = personaCount;
        // 有界队列，避免 OOM（队列大小为 personaCount * 2）
        int queueCapacity = personaCount * 2;
        
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                corePoolSize,
                maximumPoolSize,
                60L, // 空闲线程存活时间 60 秒
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                r -> {
                    Thread thread = new Thread(r);
                    thread.setName("persona-worker-" + System.currentTimeMillis());
                    thread.setDaemon(false);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy() // 拒绝策略：调用者运行
        );
        
        logger.debug("Created persona executor service: corePoolSize={}, maximumPoolSize={}, queueCapacity={}", 
                corePoolSize, maximumPoolSize, queueCapacity);
        
        return executor;
    }

    /**
     * 安全关闭线程池
     * 
     * @param executor 线程池
     * @param context 上下文信息（用于日志）
     */
    private void shutdownExecutor(ExecutorService executor, String context) {
        if (executor == null) {
            return;
        }
        
        executor.shutdown();
        try {
            // 等待60秒让任务完成
            if (!executor.awaitTermination(60, TimeUnit.SECONDS)) {
                logger.warn("Executor did not terminate gracefully in {} context, forcing shutdown", context);
                executor.shutdownNow();
                // 再等待30秒
                if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                    logger.error("Executor did not terminate in {} context", context);
                }
            } else {
                logger.debug("Executor terminated gracefully in {} context", context);
            }
        } catch (InterruptedException e) {
            logger.warn("Interrupted while shutting down executor in {} context", context, e);
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 验证用户是否存在
     */
    public void validateUser(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new IllegalArgumentException("userId cannot be empty");
        }
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("USER_NOT_FOUND: User with userId=" + userId + " does not exist"));
    }

    /**
     * 发送消息并获取回复（支持会话上下文）
     * 修复：返回 ChatSendResponse 包含 conversationId（如果创建了新会话）
     */
    @Transactional
    public ChatSendResponse sendMessage(String userId, String conversationId, String message, String mode, List<String> selectedPersonaIds) {
        // 校验用户
        validateUser(userId);

        // 修复：如果 conversationId 为空或不存在，自动创建新会话
        if (conversationId == null || conversationId.trim().isEmpty()) {
            logger.info("No conversationId provided, creating new conversation for userId={}", userId);
            var newConversation = conversationService.createConversation(userId);
            conversationId = newConversation.getConversationId();
            logger.info("Created new conversation: userId={}, conversationId={}", userId, conversationId);
        } else {
            // 校验会话是否存在
            try {
                conversationService.getConversation(userId, conversationId);
            } catch (IllegalArgumentException e) {
                if (e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND")) {
                    // 会话不存在，自动创建新会话
                    logger.warn("Conversation not found, creating new one: userId={}, conversationId={}", userId, conversationId);
                    var newConversation = conversationService.createConversation(userId);
                    conversationId = newConversation.getConversationId();
                    logger.info("Created new conversation: userId={}, conversationId={}", userId, conversationId);
                } else {
                    throw e;
                }
            }
        }

        // 校验消息
        if (message == null || message.trim().isEmpty()) {
            throw new IllegalArgumentException("message cannot be empty");
        }

        String trimmedMessage = message.trim();
        
        // Step 2: 单聊人格锁定逻辑
        String finalPersonaId = null;
        boolean singleChatLocked = false;
        if ("single".equals(mode) && selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
            // 单聊模式：检查是否已锁定
            var sessionOpt = singleChatSessionRepository.findByUserIdAndConversationId(userId, conversationId);
            
            if (sessionOpt.isPresent()) {
                // 会话已锁定，使用锁定的人格
                SingleChatSession session = sessionOpt.get();
                finalPersonaId = session.getLockedPersonaId();
                singleChatLocked = true;
                logger.info("Single chat already locked, using locked personaId: userId={}, conversationId={}, lockedPersonaId={}", 
                           userId, conversationId, finalPersonaId);
            } else {
                // 首次锁定：使用本次请求的 selectedPersonaIds（取第一个）
                finalPersonaId = selectedPersonaIds.get(0);
                try {
                    SingleChatSession newSession = new SingleChatSession(userId, conversationId, finalPersonaId);
                    singleChatSessionRepository.save(newSession);
                    singleChatLocked = true;
                    logger.info("Single chat locked: userId={}, conversationId={}, lockedPersonaId={}", 
                               userId, conversationId, finalPersonaId);
                } catch (Exception e) {
                    logger.warn("Failed to save single chat session: {}", e.getMessage());
                    // 继续使用 finalPersonaId，但不标记为锁定
                }
            }
        }

        // 构建上下文（如果提供了 conversationId，在保存用户消息之前构建，避免包含当前消息）
        String contextMessage = trimmedMessage;
        if (conversationId != null && !conversationId.trim().isEmpty()) {
            contextMessage = buildContextMessage(userId, conversationId, trimmedMessage);
        }

        // 构建 Coze 命令（添加 mode 字段用于路由）
        String cozeCommandJson;
        if ("single".equals(mode) && finalPersonaId != null) {
            // 单聊模式：构建包含 mode 的 JSON 命令（使用锁定的人格）
            Map<String, Object> command = buildCozeSingleChatCommand(contextMessage, List.of(finalPersonaId));
            try {
                cozeCommandJson = objectMapper.writeValueAsString(command);
            } catch (Exception e) {
                throw new RuntimeException("Failed to serialize Coze command JSON", e);
            }
        } else {
            // 默认模式：直接使用消息（兼容旧代码）
            cozeCommandJson = contextMessage;
        }

        // 保存用户消息
        Message userMessage = new Message(userId, conversationId, null, "user", trimmedMessage);
        userMessage = messageRepository.save(userMessage);
        logger.debug("Saved user message: id={}, userId={}, conversationId={}, content_length={}", 
                userMessage.getId(), userId, conversationId, trimmedMessage.length());

        // 调用 Coze
        String rawReply;
        try {
            rawReply = cozeClient.sendChat(userId, cozeCommandJson);
            logger.info("Coze API call successful: userId={}, conversationId={}, mode={}, reply_length={}", 
                    userId, conversationId, mode, rawReply.length());
        } catch (CozeApiException e) {
            logger.error("Coze API call failed: userId={}, conversationId={}, error={}", 
                    userId, conversationId, e.getMessage(), e);
            // 用户消息已写入，但 assistant 消息不写入
            throw new RuntimeException("COZE_CALL_FAILED: " + e.getMessage(), e);
        } catch (Exception e) {
            logger.error("Unexpected error calling Coze: userId={}, conversationId={}", userId, conversationId, e);
            throw new RuntimeException("COZE_CALL_FAILED: " + e.getMessage(), e);
        }
        
        // 修复：从 Coze 返回的 JSON 中提取 content 字段
        String reply;
        if ("single".equals(mode) && finalPersonaId != null) {
            reply = extractContentFromCozeReply(rawReply);
            if (reply == null || reply.trim().isEmpty()) {
                logger.warn("Failed to extract content from single chat reply, using raw reply");
                reply = rawReply.trim();
            }
                } else {
            reply = rawReply.trim(); // 非单聊模式，直接使用原始回复
        }

        // 再把 assistant 消息落库
        Message assistantMessage = new Message(userId, conversationId, null, "assistant", reply);
        assistantMessage = messageRepository.save(assistantMessage);
        logger.debug("Saved assistant message: id={}, userId={}, conversationId={}, content_length={}", 
                assistantMessage.getId(), userId, conversationId, reply.length());

        // 更新会话的最后消息时间
        // 修复：创建 final 变量供 lambda 使用
        final String finalConversationId = conversationId;
        if (finalConversationId != null && !finalConversationId.trim().isEmpty()) {
            conversationService.updateLastMessageAt(userId, finalConversationId);
            
            // 自动触发摘要更新（非阻塞）
            try {
                if (summaryService.shouldSummarize(userId, finalConversationId)) {
                    // 异步触发，不阻塞响应
                    new Thread(() -> {
                        try {
                            summaryService.updateSummary(userId, finalConversationId, false);
                            
                            // 任务12：摘要更新后，触发记忆进化
                            try {
                                memoryEvolutionService.evaluateAndApply(userId, finalConversationId);
                            } catch (Exception e) {
                                logger.warn("Failed to evaluate memory evolution: {}", e.getMessage());
                            }
                        } catch (Exception e) {
                            logger.warn("Failed to update summary in background: {}", e.getMessage());
                        }
                    }).start();
                } else {
                    // 即使摘要未更新，也检查是否有已存在的摘要可以用于进化
                    try {
                        memoryEvolutionService.evaluateAndApply(userId, finalConversationId);
                    } catch (Exception e) {
                        logger.warn("Failed to evaluate memory evolution: {}", e.getMessage());
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to check summary update: {}", e.getMessage());
            }
        }

        // 修复：返回 ChatSendResponse 包含 conversationId 和锁定状态
        return new ChatSendResponse(userId, conversationId, reply, LocalDateTime.now(), 
                                   singleChatLocked, finalPersonaId);
    }

    /**
     * 构建包含上下文的消息（包含长期记忆摘要）
     */
    private String buildContextMessage(String userId, String conversationId, String currentMessage) {
        StringBuilder contextBuilder = new StringBuilder();

        // 获取会话摘要（长期记忆）
        var summaryOpt = summaryService.getSummary(userId, conversationId);
        if (summaryOpt != null && summaryOpt.getSummaryText() != null && !summaryOpt.getSummaryText().trim().isEmpty()) {
            contextBuilder.append("【会话长期记忆】\n");
            contextBuilder.append("summary_text: ").append(summaryOpt.getSummaryText()).append("\n");
            if (summaryOpt.getSummaryJson() != null && !summaryOpt.getSummaryJson().trim().isEmpty() 
                    && !"{}".equals(summaryOpt.getSummaryJson())) {
                contextBuilder.append("summary_json: ").append(summaryOpt.getSummaryJson()).append("\n");
            }
            contextBuilder.append("\n");
        }

        // 获取最近 N 条消息（短期上下文）
        Pageable pageable = PageRequest.of(0, CONTEXT_MESSAGE_COUNT);
        List<Message> recentMessages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtDesc(
                userId, conversationId, pageable);
        
        // 反转列表，使其按时间正序
        List<Message> orderedMessages = recentMessages.stream()
                .sorted((m1, m2) -> m1.getCreatedAt().compareTo(m2.getCreatedAt()))
                .collect(Collectors.toList());

        if (!orderedMessages.isEmpty()) {
            contextBuilder.append("【短期上下文（最近").append(CONTEXT_MESSAGE_COUNT).append("条）】\n");
            for (Message msg : orderedMessages) {
                String role = "user".equals(msg.getRole()) ? "user" : "assistant";
                contextBuilder.append(role).append(": ").append(msg.getContent()).append("\n");
            }
            contextBuilder.append("\n");
        }
        
        contextBuilder.append("【当前输入】\n");
        contextBuilder.append("user: ").append(currentMessage);
        
        String contextMessage = contextBuilder.toString();
        logger.debug("Built context message: userId={}, conversationId={}, context_length={}, message_count={}, has_summary={}", 
                userId, conversationId, contextMessage.length(), orderedMessages.size(), summaryOpt != null);
        
        return contextMessage;
    }

    /**
     * 获取历史消息（支持 conversationId）
     */
    public List<com.example.aicclab.dto.ChatMessageDTO> getHistory(String userId, String conversationId, Integer limit) {
        // 校验用户
        validateUser(userId);

        List<Message> messages;
        
        if (conversationId != null && !conversationId.trim().isEmpty()) {
            // 查询指定会话的消息
            messages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtAsc(userId, conversationId);
        } else {
            // 如果没有提供 conversationId，返回最近一个会话的消息（兼容旧逻辑）
            // 先获取最近的会话
            var conversations = conversationService.getConversationsByUserId(userId);
            if (conversations.isEmpty()) {
                messages = List.of();
            } else {
                String latestConversationId = conversations.get(0).getConversationId();
                messages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtAsc(userId, latestConversationId);
            }
        }

        // 应用 limit
        if (limit != null && limit > 0) {
            int size = messages.size();
            if (size > limit) {
                messages = messages.subList(size - limit, size);
            }
        }

        // 转换为 DTO
        return messages.stream()
                .map(msg -> new ChatMessageDTO(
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
     * 发送群聊消息（SSE流式响应）
     * 每个persona完成后立即发送SSE事件
     */
    public void sendGroupMessageStream(String userId, String conversationId,
                                      String message, List<String> selectedPersonaIds,
                                      SseEmitter emitter) {
        CompletableFuture.runAsync(() -> {
            try {
                // 校验用户
                validateUser(userId);

                // 校验会话
                if (conversationId == null || conversationId.trim().isEmpty()) {
                    throw new IllegalArgumentException("conversationId is required for group chat");
                }
                
                // 修复：如果会话不存在，自动创建新会话
                String tempConversationId = conversationId;
                try {
                    conversationService.getConversation(userId, tempConversationId);
                } catch (IllegalArgumentException e) {
                    if (e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND")) {
                        logger.warn("Conversation not found for group chat, creating new one: userId={}, conversationId={}", userId, tempConversationId);
                        var newConversation = conversationService.createConversation(userId);
                        tempConversationId = newConversation.getConversationId();
                        logger.info("Created new conversation for group chat: userId={}, conversationId={}", userId, tempConversationId);
                    } else {
                        throw e;
                    }
                }
                final String finalConversationId = tempConversationId;

                // 校验消息
                if (message == null || message.trim().isEmpty()) {
                    throw new IllegalArgumentException("message cannot be empty");
                }

                // 群聊人格锁定逻辑（简化版，与sendGroupMessage保持一致）
                List<String> finalSelectedPersonaIds = selectedPersonaIds != null ? selectedPersonaIds : new ArrayList<>();
                var sessionOpt = groupChatSessionRepository.findByUserIdAndConversationId(userId, finalConversationId);
                
                if (sessionOpt.isPresent()) {
                    GroupChatSession session = sessionOpt.get();
                    try {
                        String lockedIdsStr = session.getLockedPersonaIds();
                        if (lockedIdsStr != null && !lockedIdsStr.trim().isEmpty()) {
                            if (lockedIdsStr.trim().startsWith("[")) {
                                JsonNode lockedIdsNode = objectMapper.readTree(lockedIdsStr);
                                finalSelectedPersonaIds = new ArrayList<>();
                                for (JsonNode node : lockedIdsNode) {
                                    if (node.isTextual()) {
                                        finalSelectedPersonaIds.add(node.asText());
                                    }
                                }
                            } else {
                                String[] parts = lockedIdsStr.split(",");
                                finalSelectedPersonaIds = new ArrayList<>();
                                for (String part : parts) {
                                    String trimmed = part.trim();
                                    if (!trimmed.isEmpty()) {
                                        finalSelectedPersonaIds.add(trimmed);
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        logger.warn("Failed to parse locked personaIds: {}", e.getMessage());
                    }
                } else {
                    if (selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
                        try {
                            String lockedIdsJson = objectMapper.writeValueAsString(selectedPersonaIds);
                            GroupChatSession session = new GroupChatSession(userId, finalConversationId, lockedIdsJson);
                            groupChatSessionRepository.save(session);
                        } catch (Exception e) {
                            logger.warn("Failed to save group chat session: {}", e.getMessage());
                        }
                    }
                }

                // 解析 @ 符号
                List<String> mentionedPersonaIds = extractMentionedPersonas(message);
                String cleanedMessage = removeMentions(message).trim();

                // 计算最终参与人格
                List<String> finalPersonaIds = calculateFinalPersonaIds(userId, finalSelectedPersonaIds, mentionedPersonaIds);
                logger.info("Final persona IDs for group chat SSE: userId={}, conversationId={}, finalPersonaIds={}", 
                        userId, finalConversationId, finalPersonaIds);

                // 保存用户消息
                Message userMessage = new Message(userId, finalConversationId, null, "user", message);
                userMessage = messageRepository.save(userMessage);

                // 获取 personas
                List<Persona> personas = personaService.getPersonasByPersonaIds(userId, finalPersonaIds);
                if (personas.size() != finalPersonaIds.size()) {
                    logger.warn("Some personas not found. Expected: {}, Found: {}", finalPersonaIds.size(), personas.size());
                }

                // 并行调用每个 persona 的 Coze 工作流
                AtomicInteger completedCount = new AtomicInteger(0);
                int totalPersonas = finalPersonaIds.size();
                ReentrantLock lock = new ReentrantLock();
                
                // 创建专用线程池
                ExecutorService personaExecutor = createPersonaExecutorService(totalPersonas);
                
                try {
                    // 构建上下文消息
                    String contextMessage = buildContextMessage(userId, finalConversationId, cleanedMessage);
                    
                    // 为每个 personaId 创建并行任务
                    for (String personaId : finalPersonaIds) {
                        final String finalPersonaId = personaId; // 保存为 final 变量供 lambda 使用
                        CompletableFuture.supplyAsync(() -> {
                            try {
                                // 为当前 persona 构建单聊命令
                                Map<String, Object> cozeCommand = buildCozeSingleChatCommand(contextMessage, List.of(finalPersonaId));
                                String cozeCommandJson = objectMapper.writeValueAsString(cozeCommand);
                                
                                // 调用 Coze API（单聊模式）
                                String replyText = cozeClient.sendChat(userId, cozeCommandJson);
                                logger.info("Coze API call completed for personaId={}, userId={}, conversationId={}, reply_length={}", 
                                        finalPersonaId, userId, finalConversationId, replyText.length());
                                
                                // 提取 content（支持多种JSON结构）
                                String content = extractContentFromCozeReply(replyText);
                                if (content == null || content.trim().isEmpty()) {
                                    // 如果提取失败，检查是否是错误信息，如果是则返回空字符串让兜底逻辑处理
                                    if (replyText.contains("请你明确一下具体需求") || 
                                        replyText.contains("输入内容似乎是一些JSON") ||
                                        replyText.contains("不太明确你希望我基于此执行何种操作")) {
                                        logger.warn("Coze returned error message for personaId={}, will use fallback", finalPersonaId);
                                        throw new RuntimeException("Content extraction failed: error message from Coze");
                                    }
                                    // 否则尝试使用原始回复
                                    logger.warn("Failed to extract content for personaId={}, using raw reply", finalPersonaId);
                                    content = replyText.trim();
                                    if (content.isEmpty()) {
                                        throw new RuntimeException("Content extraction failed: empty reply");
                                    }
                                }
                                
                                return content;
                            } catch (Exception e) {
                                logger.error("Error calling Coze API for personaId={}: {}", finalPersonaId, e.getMessage(), e);
                                throw new RuntimeException(e);
                            }
                        }, personaExecutor)
                        .orTimeout(30, TimeUnit.SECONDS) // 单 persona 超时 30 秒
                        .exceptionally(throwable -> {
                            // 超时或异常时返回兜底回复
                            if (throwable instanceof TimeoutException) {
                                logger.warn("Coze API call timeout for personaId={}, using fallback reply", finalPersonaId);
                            } else {
                                logger.error("Coze API call failed for personaId={}, using fallback reply: {}", 
                                        finalPersonaId, throwable.getMessage());
                            }
                            return "该人格开小差了";
                        })
                        .thenAccept(content -> {
                            try {
                                // 获取 persona 信息
                                Persona persona = personas.stream()
                                        .filter(p -> p.getPersonaId().equals(finalPersonaId))
                                        .findFirst()
                                        .orElse(null);
                                
                                if (persona == null) {
                                    logger.warn("Persona not found for personaId={}", finalPersonaId);
                                    completedCount.incrementAndGet();
                                    return;
                                }
                                
                                // 立即保存消息并发送SSE事件（回调逻辑）
                                lock.lock();
                                try {
                                    Message assistantMessage = new Message(
                                            userId, 
                                            finalConversationId, 
                                            finalPersonaId, 
                                            "assistant", 
                                            content
                                    );
                                    assistantMessage = messageRepository.save(assistantMessage);
                                    
                                    // 构建SSE事件数据（发送delta事件，包含完整回复）
                                    Map<String, Object> eventData = new HashMap<>();
                                    eventData.put("personaId", finalPersonaId);
                                    eventData.put("mbti", persona.getMbti());
                                    eventData.put("delta", content); // 发送完整回复作为delta
                                    eventData.put("ts", System.currentTimeMillis());
                                    
                                    // 立即发送SSE事件（delta事件）
                                    emitter.send(SseEmitter.event()
                                            .name("delta")
                                            .data(objectMapper.writeValueAsString(eventData)));
                                    
                                    completedCount.incrementAndGet();
                                    logger.info("Persona task completed and SSE sent: personaId={}, completed={}/{}", 
                                            finalPersonaId, completedCount.get(), totalPersonas);
                                    
                                    // 检查是否所有任务完成
                                    if (completedCount.get() >= totalPersonas) {
                                        // 更新会话时间
                                        conversationService.updateLastMessageAt(userId, finalConversationId);
                                        
                                        // 发送完成事件
                                        Map<String, Object> doneData = new HashMap<>();
                                        doneData.put("ok", true);
                                        doneData.put("total", totalPersonas);
                                        emitter.send(SseEmitter.event()
                                                .name("done")
                                                .data(objectMapper.writeValueAsString(doneData)));
                                        
                                        // 完成SSE流
                                        emitter.complete();
                                        logger.info("All persona tasks completed for SSE stream: userId={}, conversationId={}", 
                                                userId, finalConversationId);
                                    }
                                } finally {
                                    lock.unlock();
                                }
                            } catch (Exception e) {
                                logger.error("Error processing persona reply for personaId={}: {}", finalPersonaId, e.getMessage(), e);
                                completedCount.incrementAndGet();
                            }
                        });
                    }
                } catch (Exception e) {
                    logger.error("Error creating persona tasks", e);
                    throw e;
                }
                
                // 异步关闭线程池（在所有任务完成后）
                // 使用 CompletableFuture 等待所有任务完成后再关闭
                CompletableFuture.runAsync(() -> {
                    // 等待所有任务完成
                    int maxWaitTime = 300; // 最多等待300秒
                    int waitInterval = 100; // 每100ms检查一次
                    int waited = 0;
                    while (completedCount.get() < totalPersonas && waited < maxWaitTime * 10) {
                        try {
                            Thread.sleep(waitInterval);
                            waited++;
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            logger.warn("Interrupted while waiting for persona tasks to complete");
                            break;
                        }
                    }
                    // 关闭线程池
                    shutdownExecutor(personaExecutor, "sendGroupMessageStream");
                });
                
            } catch (Exception e) {
                logger.error("Error in sendGroupMessageStream", e);
                try {
                    Map<String, Object> errorData = new HashMap<>();
                    errorData.put("error", "INTERNAL_ERROR");
                    errorData.put("message", e.getMessage());
                    emitter.send(SseEmitter.event()
                            .name("error")
                            .data(objectMapper.writeValueAsString(errorData)));
                } catch (Exception ex) {
                    logger.error("Failed to send error event", ex);
                }
                emitter.completeWithError(e);
            }
        });
    }

    /**
     * 发送群聊消息（多个分身发言）
     */
    @Transactional
    public ChatMultiResponse sendGroupMessage(String userId, String conversationId, 
                                              String message, List<String> selectedPersonaIds) {
        // 校验用户
        validateUser(userId);

        // 校验会话
        if (conversationId == null || conversationId.trim().isEmpty()) {
            throw new IllegalArgumentException("conversationId is required for group chat");
        }
        
        // 修复：如果会话不存在，自动创建新会话
        String tempConversationId = conversationId;
        try {
            conversationService.getConversation(userId, tempConversationId);
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND")) {
                // 会话不存在，自动创建新会话
                logger.warn("Conversation not found for group chat, creating new one: userId={}, conversationId={}", userId, tempConversationId);
                var newConversation = conversationService.createConversation(userId);
                tempConversationId = newConversation.getConversationId();
                logger.info("Created new conversation for group chat: userId={}, conversationId={}", userId, tempConversationId);
            } else {
                throw e;
            }
        }
        final String finalConversationId = tempConversationId;

        // 校验消息
        if (message == null || message.trim().isEmpty()) {
            throw new IllegalArgumentException("message cannot be empty");
        }

        // 群聊人格锁定逻辑
        List<String> finalSelectedPersonaIds = selectedPersonaIds != null ? selectedPersonaIds : new ArrayList<>();
        boolean selectionLocked = false;
        List<String> lockedPersonaIdsForResponse = new ArrayList<>();
        
        var sessionOpt = groupChatSessionRepository.findByUserIdAndConversationId(userId, finalConversationId);
        
        if (sessionOpt.isPresent()) {
            // 会话已锁定，使用锁定的列表
            selectionLocked = true;
            GroupChatSession session = sessionOpt.get();
            try {
                // 解析锁定的 personaIds（JSON 数组或逗号分隔）
                String lockedIdsStr = session.getLockedPersonaIds();
                if (lockedIdsStr != null && !lockedIdsStr.trim().isEmpty()) {
                    if (lockedIdsStr.trim().startsWith("[")) {
                        // JSON 数组格式
                        JsonNode lockedIdsNode = objectMapper.readTree(lockedIdsStr);
                        finalSelectedPersonaIds = new ArrayList<>();
                        for (JsonNode node : lockedIdsNode) {
                            if (node.isTextual()) {
                                finalSelectedPersonaIds.add(node.asText());
                            }
                        }
                    } else {
                        // 逗号分隔格式
                        String[] parts = lockedIdsStr.split(",");
                        finalSelectedPersonaIds = new ArrayList<>();
                        for (String part : parts) {
                            String trimmed = part.trim();
                            if (!trimmed.isEmpty()) {
                                finalSelectedPersonaIds.add(trimmed);
                            }
                        }
                    }
                    lockedPersonaIdsForResponse = new ArrayList<>(finalSelectedPersonaIds);
                    logger.info("Group chat already locked, using locked personaIds: userId={}, conversationId={}, lockedPersonaIds={}", 
                            userId, finalConversationId, finalSelectedPersonaIds);
                } else {
                    logger.warn("Locked personaIds is empty, using request selection");
                    selectionLocked = false;
                }
            } catch (Exception e) {
                logger.warn("Failed to parse locked personaIds, using request selection: {}", e.getMessage());
                // 解析失败，使用请求中的 selectedPersonaIds
                selectionLocked = false;
            }
        } else {
            // 首次锁定：使用本次请求的 selectedPersonaIds
            if (selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
                try {
                    // 保存为 JSON 数组格式
                    String lockedIdsJson = objectMapper.writeValueAsString(selectedPersonaIds);
                    GroupChatSession session = new GroupChatSession(userId, finalConversationId, lockedIdsJson);
                    groupChatSessionRepository.save(session);
                    selectionLocked = true;
                    lockedPersonaIdsForResponse = new ArrayList<>(selectedPersonaIds);
                    logger.info("Group chat locked: userId={}, conversationId={}, lockedPersonaIds={}", 
                            userId, finalConversationId, selectedPersonaIds);
                } catch (Exception e) {
                    logger.warn("Failed to save group chat session: {}", e.getMessage());
                    selectionLocked = false;
                }
            } else {
                logger.warn("No selectedPersonaIds provided for first group chat message, cannot lock");
                selectionLocked = false;
            }
        }

        // B: 解析 @ 符号
        List<String> mentionedPersonaIds = extractMentionedPersonas(message);
        logger.debug("Extracted mentioned personas: {}", mentionedPersonaIds);

        // B: 计算最终参与人格 finalPersonaIds（使用锁定的列表）
        List<String> finalPersonaIds = calculateFinalPersonaIds(userId, finalSelectedPersonaIds, mentionedPersonaIds);
        logger.info("Final persona IDs for group chat: userId={}, conversationId={}, finalPersonaIds={}", 
                userId, finalConversationId, finalPersonaIds);

        // B: cleanedMessage：移除所有 @XXXX
        String cleanedMessage = removeMentions(message).trim();
        logger.debug("Cleaned message: {}", cleanedMessage);

        // 保存用户消息（保留原文含@，便于追溯）
        Message userMessage = new Message(userId, finalConversationId, null, "user", message);
        userMessage = messageRepository.save(userMessage);
        logger.debug("Saved user message: id={}, userId={}, conversationId={}, content_length={}", 
                userMessage.getId(), userId, finalConversationId, message.length());

        // C: 获取 personas 的 personaJson
        List<Persona> personas = personaService.getPersonasByPersonaIds(userId, finalPersonaIds);
        if (personas.size() != finalPersonaIds.size()) {
            logger.warn("Some personas not found. Expected: {}, Found: {}", finalPersonaIds.size(), personas.size());
        }

        // C: 并行调用每个 persona 的 Coze 工作流
        // 使用 ExecutorService + CompletableFuture 实现并行执行
        LocalDateTime now = LocalDateTime.now();
        List<ChatMultiResponse.PersonaReply> personaReplies = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger completedCount = new AtomicInteger(0);
        int totalPersonas = finalPersonaIds.size();
        ReentrantLock lock = new ReentrantLock();
        
        // 创建专用线程池
        ExecutorService personaExecutor = createPersonaExecutorService(totalPersonas);
        
        try {
            // 构建上下文消息（用于每个persona的调用）
            String contextMessage = buildContextMessage(userId, finalConversationId, cleanedMessage);
            
            // 为每个 personaId 创建并行任务
            for (String personaId : finalPersonaIds) {
                final String finalPersonaId = personaId; // 保存为 final 变量供 lambda 使用
                CompletableFuture.supplyAsync(() -> {
                    try {
                        // 为当前 persona 构建单聊命令
                        Map<String, Object> cozeCommand = buildCozeSingleChatCommand(contextMessage, List.of(finalPersonaId));
                        String cozeCommandJson = objectMapper.writeValueAsString(cozeCommand);
                        
                        // 调用 Coze API（单聊模式）
                        String replyText = cozeClient.sendChat(userId, cozeCommandJson);
                        logger.info("Coze API call completed for personaId={}, userId={}, conversationId={}, reply_length={}", 
                                finalPersonaId, userId, finalConversationId, replyText.length());
                        
                        // 提取 content（支持多种JSON结构）
                        String content = extractContentFromCozeReply(replyText);
                        if (content == null || content.trim().isEmpty()) {
                            // 如果提取失败，检查是否是错误信息，如果是则返回空字符串让兜底逻辑处理
                            if (replyText.contains("请你明确一下具体需求") || 
                                replyText.contains("输入内容似乎是一些JSON") ||
                                replyText.contains("不太明确你希望我基于此执行何种操作")) {
                                logger.warn("Coze returned error message for personaId={}, will use fallback", finalPersonaId);
                                throw new RuntimeException("Content extraction failed: error message from Coze");
                            }
                            // 否则尝试使用原始回复
                            logger.warn("Failed to extract content for personaId={}, using raw reply", finalPersonaId);
                            content = replyText.trim();
                            if (content.isEmpty()) {
                                throw new RuntimeException("Content extraction failed: empty reply");
                            }
                        }
                        
                        return content;
        } catch (Exception e) {
                        logger.error("Error calling Coze API for personaId={}: {}", finalPersonaId, e.getMessage(), e);
                        throw new RuntimeException(e);
        }
                }, personaExecutor)
                .orTimeout(30, TimeUnit.SECONDS) // 单 persona 超时 30 秒
                .exceptionally(throwable -> {
                    // 超时或异常时返回兜底回复
                    if (throwable instanceof TimeoutException) {
                        logger.warn("Coze API call timeout for personaId={}, using fallback reply", finalPersonaId);
                    } else {
                        logger.error("Coze API call failed for personaId={}, using fallback reply: {}", 
                                finalPersonaId, throwable.getMessage());
        }
                    return "该人格开小差了";
                })
                .thenAccept(content -> {
                    try {
                        // 获取 persona 信息
                        Persona persona = personas.stream()
                                .filter(p -> p.getPersonaId().equals(finalPersonaId))
                                .findFirst()
                                .orElse(null);
                        
                        if (persona == null) {
                            logger.warn("Persona not found for personaId={}", finalPersonaId);
                            completedCount.incrementAndGet();
                            return;
                        }
                        
                        // 立即保存消息（回调逻辑）
                        lock.lock();
                        try {
            Message assistantMessage = new Message(
                    userId, 
                                    finalConversationId, 
                                    finalPersonaId, 
                    "assistant", 
                                    content
            );
            assistantMessage = messageRepository.save(assistantMessage);
                            logger.debug("Saved assistant message: id={}, personaId={}, content_length={}", 
                                    assistantMessage.getId(), finalPersonaId, content.length());
            
                            // 添加到响应列表
            personaReplies.add(new ChatMultiResponse.PersonaReply(
                                    finalPersonaId,
                                    persona.getMbti(),
                                    content,
                                    null, // emotionTag 需要从Coze返回中提取，这里暂时为null
                                    false, // hasCoreInsight
                                    null, // coreInsightNote
                    now
            ));
                            
                            completedCount.incrementAndGet();
                            logger.info("Persona task completed: personaId={}, completed={}/{}", 
                                    finalPersonaId, completedCount.get(), totalPersonas);
                        } finally {
                            lock.unlock();
                        }
                    } catch (Exception e) {
                        logger.error("Error processing persona reply for personaId={}: {}", finalPersonaId, e.getMessage(), e);
                        completedCount.incrementAndGet();
                    }
                });
            
            // 不使用 future.get()，让任务异步执行
            // 每个任务完成后会立即进入回调逻辑（保存消息等）
        }
        
        // 等待所有任务完成（使用轮询方式，避免阻塞）
        int maxWaitTime = 300; // 最多等待300秒
        int waitInterval = 100; // 每100ms检查一次
        int waited = 0;
        while (completedCount.get() < totalPersonas && waited < maxWaitTime * 10) {
            try {
                Thread.sleep(waitInterval);
                waited++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.warn("Interrupted while waiting for persona tasks to complete");
                break;
            }
        }
        
        if (completedCount.get() < totalPersonas) {
            logger.warn("Not all persona tasks completed: completed={}/{}", completedCount.get(), totalPersonas);
        }
        
        // 关闭线程池
        shutdownExecutor(personaExecutor, "sendGroupMessage");
        
        } catch (Exception e) {
            logger.error("Error in sendGroupMessage parallel execution", e);
            shutdownExecutor(personaExecutor, "sendGroupMessage");
            throw e;
        }
        
        // 构建 displayText（简单拼接所有回复）
        StringBuilder displayTextBuilder = new StringBuilder();
        for (ChatMultiResponse.PersonaReply reply : personaReplies) {
            displayTextBuilder.append(reply.getPersonaId()).append(": ").append(reply.getContent()).append("\n");
        }
        String displayText = displayTextBuilder.toString().trim();

        // 更新会话的最后消息时间
        conversationService.updateLastMessageAt(userId, finalConversationId);

        // 自动触发摘要更新（非阻塞）
        try {
            if (summaryService.shouldSummarize(userId, finalConversationId)) {
                // 异步触发，不阻塞响应
                new Thread(() -> {
                    try {
                        summaryService.updateSummary(userId, finalConversationId, false);
                        
                        // 任务12：摘要更新后，触发记忆进化
                        try {
                            memoryEvolutionService.evaluateAndApply(userId, finalConversationId);
                        } catch (Exception e) {
                            logger.warn("Failed to evaluate memory evolution: {}", e.getMessage());
                        }
                    } catch (Exception e) {
                        logger.warn("Failed to update summary in background: {}", e.getMessage());
                    }
                }).start();
            } else {
                // 即使摘要未更新，也检查是否有已存在的摘要可以用于进化
                try {
                    memoryEvolutionService.evaluateAndApply(userId, finalConversationId);
                } catch (Exception e) {
                    logger.warn("Failed to evaluate memory evolution: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            logger.warn("Failed to check summary update: {}", e.getMessage());
        }

        // 返回 Response DTO（双通道格式）
        String finalCleanedMessage = cleanedMessage;
        
        // 构建 Payload
        ChatMultiResponse.Payload payload = new ChatMultiResponse.Payload(
                "group_chat",
                "1.0",
                finalCleanedMessage,
                finalPersonaIds
        );
        payload.setReplies(personaReplies);
        
        // 返回双通道响应（raw 字段可选，建议只在 dev 环境开启）
        return new ChatMultiResponse(
                userId,
                conversationId,
                "group",
                displayText,
                payload,
                null, // raw 字段，生产环境可设为 null
                personaReplies,
                selectionLocked,
                lockedPersonaIdsForResponse
        );
    }

    /**
     * 提取消息中 @ 的人格
     */
    private List<String> extractMentionedPersonas(String message) {
        List<String> mentioned = new ArrayList<>();
        // 匹配 @ENTP、@INFJ 等格式（@ 后跟大写字母和数字）
        Pattern pattern = Pattern.compile("@([A-Z0-9]+)", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(message);
        
        while (matcher.find()) {
            String personaId = matcher.group(1).toUpperCase();
            if (!mentioned.contains(personaId)) {
                mentioned.add(personaId);
            }
        }
        
        return mentioned;
    }

    /**
     * 移除消息中的所有 @XXXX
     */
    private String removeMentions(String message) {
        // 移除 @ENTP、@INFJ 等格式
        return message.replaceAll("@[A-Z0-9]+", "").trim();
    }

    /**
     * 计算最终参与人格
     */
    private List<String> calculateFinalPersonaIds(String userId, List<String> selectedPersonaIds, 
                                                   List<String> mentionedPersonaIds) {
        List<String> finalPersonaIds;

        if (!mentionedPersonaIds.isEmpty()) {
            // 若存在 @：使用被 @ 的集合（与 selectedPersonaIds 取交集，交集为空则用 @ 集合）
            if (selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
                // 取交集
                Set<String> selectedSet = new HashSet<>(selectedPersonaIds);
                Set<String> mentionedSet = new HashSet<>(mentionedPersonaIds);
                selectedSet.retainAll(mentionedSet);
                
                if (!selectedSet.isEmpty()) {
                    finalPersonaIds = new ArrayList<>(selectedSet);
                } else {
                    // 交集为空，使用 @ 集合
                    finalPersonaIds = mentionedPersonaIds;
                }
            } else {
                // selectedPersonaIds 为空，使用 @ 集合
                finalPersonaIds = mentionedPersonaIds;
            }
        } else {
            // 若不存在 @
            if (selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
                // 使用 selectedPersonaIds
                finalPersonaIds = selectedPersonaIds;
            } else {
                // 从 DB 读取该 userId 的全部 personas（16个）的 personaId 列表
                finalPersonaIds = personaService.getPersonaIdsByUserId(userId);
            }
        }

        return finalPersonaIds;
    }

    /**
     * 构建 Coze 单聊命令 JSON
     */
    private Map<String, Object> buildCozeSingleChatCommand(String message, List<String> selectedPersonaIds) {
        Map<String, Object> command = new HashMap<>();
        command.put("mode", "CHAT_SINGLE_PERSONA");
        command.put("operation", "single_chat");
        command.put("user_message", message);
        
        if (selectedPersonaIds != null && !selectedPersonaIds.isEmpty()) {
            command.put("selected_persona_ids", selectedPersonaIds);
        }
        
        return command;
    }
    
    /**
     * 从 markdown code block 中提取 JSON（用于单聊响应解析）
     */
    private String extractJsonFromCodeBlock(String text) {
        // 匹配 ```json ... ``` 或 ``` ... ```
        Pattern pattern = Pattern.compile("```(?:json)?\\s*\\r?\\n([\\s\\S]*?)\\r?\\n```", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = pattern.matcher(text);
        
        if (matcher.find()) {
            String jsonContent = matcher.group(1);
            return jsonContent.trim();
        }
        
        return null;
    }
    
    /**
     * 提取第一个 { 到最后一个 } 的最大 JSON 片段（用于单聊响应解析）
     */
    private String extractLargestJsonFromText(String text) {
        int firstBrace = text.indexOf('{');
        if (firstBrace == -1) {
            return null;
        }

        int lastBrace = text.lastIndexOf('}');
        if (lastBrace == -1 || lastBrace <= firstBrace) {
            return null;
        }

        return text.substring(firstBrace, lastBrace + 1);
    }
    
    /**
     * 从Coze返回的文本中提取content字段（支持多种JSON结构）
     * 优先级：result_json.content > reply.content > reply_text > response > 原始文本
     * 
     * @param replyText Coze返回的原始文本（可能包含JSON）
     * @return 提取的纯文本content，如果提取失败则返回清理后的原始文本
     */
    private String extractContentFromCozeReply(String replyText) {
        if (replyText == null || replyText.trim().isEmpty()) {
            return "";
        }
        
        // 首先尝试从code block中提取JSON
        String jsonStr = extractJsonFromCodeBlock(replyText);
        if (jsonStr == null) {
            // 如果code block中没有，尝试提取最大JSON片段
            jsonStr = extractLargestJsonFromText(replyText);
        }
        
        if (jsonStr != null) {
            try {
                JsonNode rootNode = objectMapper.readTree(jsonStr);
                
                // 优先级1: result_json.reply.content 或 result_json.content
                if (rootNode.has("result_json")) {
                    JsonNode resultJson = rootNode.get("result_json");
                    // 先检查 result_json.reply.content
                    if (resultJson.has("reply")) {
                        JsonNode reply = resultJson.get("reply");
                        if (reply.isObject() && reply.has("content") && reply.get("content").isTextual()) {
                            String content = reply.get("content").asText();
                            if (content != null && !content.trim().isEmpty()) {
                                logger.debug("Extracted content from result_json.reply.content");
                                return content.trim();
                            }
                        }
                    }
                    // 再检查 result_json.content
                    if (resultJson.has("content") && resultJson.get("content").isTextual()) {
                        String content = resultJson.get("content").asText();
                        if (content != null && !content.trim().isEmpty()) {
                            logger.debug("Extracted content from result_json.content");
                            return content.trim();
                        }
                    }
                }
                
                // 优先级2: result.content 或 result.reply_text
                if (rootNode.has("result")) {
                    JsonNode result = rootNode.get("result");
                    if (result.isObject()) {
                        // 先检查 result.content
                        if (result.has("content") && result.get("content").isTextual()) {
                            String content = result.get("content").asText();
                            if (content != null && !content.trim().isEmpty()) {
                                logger.debug("Extracted content from result.content");
                                return content.trim();
                            }
                        }
                        // 再检查 result.reply_text
                        if (result.has("reply_text") && result.get("reply_text").isTextual()) {
                            String content = result.get("reply_text").asText();
                            if (content != null && !content.trim().isEmpty()) {
                                logger.debug("Extracted content from result.reply_text");
                                return content.trim();
                            }
                        }
                    }
                }
                
                // 优先级3: reply (可能是对象或数组)
                if (rootNode.has("reply")) {
                    JsonNode reply = rootNode.get("reply");
                    // 处理 reply 为数组的情况（新格式）
                    if (reply.isArray() && reply.size() > 0) {
                        JsonNode firstReply = reply.get(0);
                        if (firstReply.isObject()) {
                            // 先检查 reply[0].reply_text
                            if (firstReply.has("reply_text") && firstReply.get("reply_text").isTextual()) {
                                String content = firstReply.get("reply_text").asText();
                                if (content != null && !content.trim().isEmpty()) {
                                    logger.debug("Extracted content from reply[0].reply_text");
                                    return content.trim();
                                }
                            }
                            // 再检查 reply[0].content
                            if (firstReply.has("content") && firstReply.get("content").isTextual()) {
                                String content = firstReply.get("content").asText();
                                if (content != null && !content.trim().isEmpty()) {
                                    logger.debug("Extracted content from reply[0].content");
                                    return content.trim();
                                }
                            }
                        }
                    }
                    // 处理 reply 为对象的情况（旧格式）
                    else if (reply.isObject() && reply.has("content") && reply.get("content").isTextual()) {
                        String content = reply.get("content").asText();
                        if (content != null && !content.trim().isEmpty()) {
                            logger.debug("Extracted content from reply.content");
                            return content.trim();
                        }
                    }
                }
                
                // 优先级4: display_text (直接作为文本内容)
                if (rootNode.has("display_text") && rootNode.get("display_text").isTextual()) {
                    String displayText = rootNode.get("display_text").asText();
                    if (displayText != null && !displayText.trim().isEmpty()) {
                        // 先尝试解析display_text是否为JSON
                        try {
                            JsonNode displayTextJson = objectMapper.readTree(displayText);
                            if (displayTextJson.has("reply_text") && displayTextJson.get("reply_text").isTextual()) {
                                String content = displayTextJson.get("reply_text").asText();
                                if (content != null && !content.trim().isEmpty()) {
                                    logger.debug("Extracted content from display_text.reply_text");
                                    return content.trim();
                                }
                            }
                        } catch (Exception e) {
                            // display_text不是JSON，直接使用display_text作为内容
                            logger.debug("display_text is not JSON, using as content directly");
                            return displayText.trim();
                        }
                    }
                }
                
                // 优先级5: reply_text (直接在根节点)
                if (rootNode.has("reply_text") && rootNode.get("reply_text").isTextual()) {
                    String content = rootNode.get("reply_text").asText();
                    if (content != null && !content.trim().isEmpty()) {
                        logger.debug("Extracted content from reply_text");
                        return content.trim();
                    }
                }
                
                // 优先级6: response
                if (rootNode.has("response") && rootNode.get("response").isTextual()) {
                    String content = rootNode.get("response").asText();
                    if (content != null && !content.trim().isEmpty()) {
                        logger.debug("Extracted content from response");
                        return content.trim();
                    }
                }
                
                // 优先级7: replies 数组（群聊格式）
                if (rootNode.has("replies") && rootNode.get("replies").isArray()) {
                    JsonNode replies = rootNode.get("replies");
                    if (replies.size() > 0) {
                        JsonNode firstReply = replies.get(0);
                        if (firstReply.isObject()) {
                            // 先检查 replies[0].reply_text
                            if (firstReply.has("reply_text") && firstReply.get("reply_text").isTextual()) {
                                String content = firstReply.get("reply_text").asText();
                                if (content != null && !content.trim().isEmpty()) {
                                    logger.debug("Extracted content from replies[0].reply_text");
                                    return content.trim();
                                }
                            }
                            // 再检查 replies[0].content
                            if (firstReply.has("content") && firstReply.get("content").isTextual()) {
                                String content = firstReply.get("content").asText();
                                if (content != null && !content.trim().isEmpty()) {
                                    logger.debug("Extracted content from replies[0].content");
                                    return content.trim();
                                }
                            }
                        }
                    }
                }
                
                // 优先级8: content (直接在根节点)
                if (rootNode.has("content") && rootNode.get("content").isTextual()) {
                    String content = rootNode.get("content").asText();
                    if (content != null && !content.trim().isEmpty()) {
                        logger.debug("Extracted content from root.content");
                        return content.trim();
                    }
                }
                
                // 检查是否是错误响应
                if (rootNode.has("code") || rootNode.has("error") || rootNode.has("msg")) {
                    logger.warn("Coze returned error response: {}", jsonStr);
                    // 返回空字符串，让调用者使用兜底回复
                    return "";
                }
                
                // 如果JSON解析成功但没有找到任何content字段，返回空字符串
                // 避免返回完整的JSON给前端
                logger.warn("JSON parsed successfully but no content field found, using fallback");
                return "";
                
            } catch (Exception e) {
                logger.debug("Failed to parse JSON or extract content: {}", e.getMessage());
            }
        }
        
        // 如果JSON提取失败，检查原始文本是否是错误信息
        String trimmedText = replyText.trim();
        if (trimmedText.contains("请你明确一下具体需求") || 
            trimmedText.contains("输入内容似乎是一些JSON") ||
            trimmedText.contains("不太明确你希望我基于此执行何种操作")) {
            logger.warn("Coze returned error message, using fallback");
            return "";
        }
        
        // 如果原始文本看起来像JSON但没有提取成功，返回空让调用者使用兜底回复
        if (trimmedText.startsWith("{") && trimmedText.endsWith("}")) {
            logger.warn("Reply appears to be JSON but content extraction failed, using fallback");
            return "";
        }
        
        // 最后返回清理后的原始文本（去除多余的空白）
        // 只有在不是JSON格式的情况下才返回原始文本
        return trimmedText;
    }

    /**
     * 构建 Coze 群聊命令 JSON
     */
    private Map<String, Object> buildCozeMultiChatCommand(String cleanedMessage, List<String> mentionedPersonaIds, 
                                                          List<Persona> personas) {
        Map<String, Object> command = new HashMap<>();
        command.put("mode", "CHAT_MULTI_PERSONAS");
        command.put("operation", "group_chat");
        command.put("user_message", cleanedMessage);
        
        if (!mentionedPersonaIds.isEmpty()) {
            command.put("mentioned_persona_ids", mentionedPersonaIds);
        }

        // 构建 personas 数组
        List<Map<String, Object>> personasList = new ArrayList<>();
        for (Persona persona : personas) {
            Map<String, Object> personaMap = new HashMap<>();
            personaMap.put("persona_id", persona.getPersonaId());
            personaMap.put("mbti", persona.getMbti());
            
            // 解析 personaJson
            try {
                JsonNode personaJson = objectMapper.readTree(persona.getPersonaJson());
                if (personaJson.isObject()) {
                    personaJson.fields().forEachRemaining(entry -> {
                        personaMap.put(entry.getKey(), entry.getValue());
                    });
                }
            } catch (Exception e) {
                logger.warn("Failed to parse personaJson for personaId={}", persona.getPersonaId(), e);
            }
            
            personasList.add(personaMap);
        }
        
        command.put("personas", personasList);
        
        return command;
    }

    /**
     * 处理流式响应 chunk，提取 content 并实时发送 delta 事件
     * 用于群聊场景，提供流式效果
     */
    private void processChunkAndSendDelta(String chunk, SseEmitter emitter, StringBuilder accumulatedContent) {
        if (chunk == null || chunk.trim().isEmpty()) {
            return;
        }
        
        String[] lines = chunk.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("data:")) {
                String jsonStr = trimmed.substring(5).trim();
                if (jsonStr.isEmpty()) {
                    continue;
                }
                
                try {
                    JsonNode json = objectMapper.readTree(jsonStr);
                    
                    // 跳过会话管理事件
                    if (json.has("conversation_id") && json.has("bot_id") && 
                        !json.has("role") && !json.has("content")) {
                        continue;
                    }
                    
                    // 跳过函数调用
                    if (json.has("plugin_id") || json.has("api_id") || json.has("plugin_name") || 
                        json.has("api_name") || (json.has("name") && json.has("arguments"))) {
                        continue;
                    }
                    
                    // 只处理 assistant role 和 text content_type
                    String role = json.has("role") ? json.get("role").asText() : null;
                    String contentType = json.has("content_type") ? json.get("content_type").asText() : null;
                    
                    if (!"assistant".equals(role) || !"text".equals(contentType)) {
                        continue;
                    }
                    
                    // 只处理 answer 和 final_answer 类型
                    String type = json.has("type") ? json.get("type").asText() : "";
                    if (!"answer".equals(type) && !"final_answer".equals(type)) {
                        continue;
                    }
                    
                    // 提取 content 字段
                    if (json.has("content")) {
                        String content = json.get("content").asText();
                        if (content != null && !content.isEmpty()) {
                            // 累积内容（用于最终解析）
                            accumulatedContent.append(content);
                            
                            // 实时发送 delta 事件（群聊时 personaId 可能为 null，前端会处理）
                            try {
                                Map<String, Object> deltaData = new HashMap<>();
                                deltaData.put("role", "assistant");
                                deltaData.put("personaId", null); // 群聊时暂时为 null，最终解析时会确定
                                deltaData.put("delta", content);
                                
                                emitter.send(SseEmitter.event()
                                    .name("delta")
                                    .data(objectMapper.writeValueAsString(deltaData)));
                            } catch (Exception e) {
                                logger.warn("Failed to send delta event", e);
                            }
                        }
                    }
                } catch (Exception e) {
                    // JSON 解析失败，忽略
                    logger.debug("Failed to parse data block JSON: {}", jsonStr.substring(0, Math.min(100, jsonStr.length())));
                }
            }
        }
    }
    
    /**
     * 从流式响应中提取并累积所有 content 字段的内容（已废弃，使用 processChunkAndSendDelta）
     * 保留此方法以防需要单独调用
     */
    private void extractAndAccumulateContent(String chunk, StringBuilder accumulatedContent) {
        if (chunk == null || chunk.trim().isEmpty()) {
            return;
        }
        
        String[] lines = chunk.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("data:")) {
                String jsonStr = trimmed.substring(5).trim();
                if (jsonStr.isEmpty()) {
                    continue;
                }
                
                try {
                    JsonNode json = objectMapper.readTree(jsonStr);
                    
                    // 跳过会话管理事件（有 conversation_id 和 bot_id，但没有 role 和 content）
                    if (json.has("conversation_id") && json.has("bot_id") && 
                        !json.has("role") && !json.has("content")) {
                        continue;
                    }
                    
                    // 跳过函数调用（有 plugin_id, api_id 等字段）
                    if (json.has("plugin_id") || json.has("api_id") || json.has("plugin_name") || 
                        json.has("api_name") || json.has("name") && json.has("arguments")) {
                        continue;
                    }
                    
                    // 只处理 assistant role 和 text content_type（与非流式逻辑一致）
                    String role = json.has("role") ? json.get("role").asText() : null;
                    String contentType = json.has("content_type") ? json.get("content_type").asText() : null;
                    
                    if (!"assistant".equals(role) || !"text".equals(contentType)) {
                        continue;
                    }
                    
                    // 只累积 answer 和 final_answer 类型的 content（与非流式逻辑一致）
                    String type = json.has("type") ? json.get("type").asText() : "";
                    if (!"answer".equals(type) && !"final_answer".equals(type)) {
                        continue;
                    }
                    
                    // 提取 content 字段
                    if (json.has("content")) {
                        String content = json.get("content").asText();
                        if (content != null && !content.isEmpty()) {
                            accumulatedContent.append(content);
                        }
                    }
                } catch (Exception e) {
                    // JSON 解析失败，忽略
                    logger.debug("Failed to parse data block JSON: {}", jsonStr.substring(0, Math.min(100, jsonStr.length())));
                }
            }
        }
    }

    /**
     * 流式发送消息（SSE）
     * 支持单聊和群聊，根据 conversation.type 决定
     */
    public void sendMessageStream(String userId, String conversationId, String message, SseEmitter emitter) {
        try {
            // 校验用户
            validateUser(userId);

            // 校验会话
            var conversation = conversationService.getConversation(userId, conversationId);
            String type = conversation.getType();
            
            // 获取 personaIds
            List<String> personaIds = null;
            if (conversation.getPersonaIds() != null && !conversation.getPersonaIds().isEmpty()) {
                String idsStr = conversation.getPersonaIds();
                if (idsStr.startsWith("[")) {
                    try {
                        personaIds = objectMapper.readValue(idsStr, List.class);
                    } catch (Exception e) {
                        personaIds = Arrays.asList(idsStr.split(","));
                    }
                } else {
                    personaIds = Arrays.asList(idsStr.split(","));
                }
            }
            
            // 从 Session 获取更准确的信息
            var singleSessionOpt = conversationService.getSingleChatSession(userId, conversationId);
            if (singleSessionOpt.isPresent()) {
                type = "single";
                personaIds = List.of(singleSessionOpt.get().getLockedPersonaId());
            } else {
                var groupSessionOpt = conversationService.getGroupChatSession(userId, conversationId);
                if (groupSessionOpt.isPresent()) {
                    type = "group";
                    String lockedIds = groupSessionOpt.get().getLockedPersonaIds();
                    if (lockedIds != null && !lockedIds.isEmpty()) {
                        if (lockedIds.startsWith("[")) {
                            try {
                                personaIds = objectMapper.readValue(lockedIds, List.class);
                            } catch (Exception e) {
                                personaIds = Arrays.asList(lockedIds.split(","));
                            }
                        } else {
                            personaIds = Arrays.asList(lockedIds.split(","));
                        }
                    }
                }
            }

            // 保存用户消息
            Message userMessage = new Message(userId, conversationId, null, "user", message.trim());
            messageRepository.save(userMessage);
            logger.debug("Saved user message for stream: userId={}, conversationId={}", userId, conversationId);

            // 根据 type 处理
            if ("single".equals(type) && personaIds != null && personaIds.size() == 1) {
                handleSingleChatStream(userId, conversationId, message, personaIds.get(0), emitter);
            } else if ("group".equals(type) && personaIds != null && personaIds.size() >= 2) {
                handleGroupChatStream(userId, conversationId, message, personaIds, emitter);
            } else {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INVALID_CONVERSATION_TYPE");
                errorData.put("message", "会话类型无效或 personaIds 缺失");
                try {
                    emitter.send(SseEmitter.event().name("error").data(objectMapper.writeValueAsString(errorData)));
                } catch (Exception e) {
                    logger.error("Failed to send error event", e);
                }
                emitter.complete();
            }

        } catch (Exception e) {
            logger.error("Error in sendMessageStream", e);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INTERNAL_ERROR");
                errorData.put("message", e.getMessage());
                emitter.send(SseEmitter.event().name("error").data(objectMapper.writeValueAsString(errorData)));
            } catch (Exception ex) {
                logger.error("Failed to send error event", ex);
            }
            emitter.complete();
        }
    }

    /**
     * 处理单聊流式响应（非流式接收，等待完整响应后发送）
     */
    private void handleSingleChatStream(String userId, String conversationId, String message, 
                                        String personaId, SseEmitter emitter) {
        CompletableFuture.runAsync(() -> {
            try {
                // 构建 Coze 命令
                String contextMessage = buildContextMessage(userId, conversationId, message.trim());
                Map<String, Object> command = buildCozeSingleChatCommand(contextMessage, List.of(personaId));
                String cozeCommandJson = objectMapper.writeValueAsString(command);

                // 非流式接收：等待完整响应
                String rawReply = cozeClient.sendChat(userId, cozeCommandJson);
                logger.info("Coze API call completed for single chat: personaId={}, userId={}, conversationId={}, reply_length={}", 
                        personaId, userId, conversationId, rawReply.length());
                
                // 提取 content（支持多种JSON结构）
                String finalContent = extractContentFromCozeReply(rawReply);
                if (finalContent == null || finalContent.trim().isEmpty()) {
                    // 如果提取失败，检查是否是错误信息
                    if (rawReply.contains("请你明确一下具体需求") || 
                        rawReply.contains("输入内容似乎是一些JSON") ||
                        rawReply.contains("不太明确你希望我基于此执行何种操作")) {
                        logger.warn("Coze returned error message for personaId={}, using fallback", personaId);
                        finalContent = "该人格开小差了";
                    } else {
                        logger.warn("Failed to extract content for personaId={}, using raw reply", personaId);
                        finalContent = rawReply.trim();
                        if (finalContent.isEmpty()) {
                            finalContent = "该人格开小差了";
                        }
                    }
                }
                
                // 保存 assistant 消息
                Message assistantMessage = new Message(userId, conversationId, personaId, "assistant", finalContent);
                messageRepository.save(assistantMessage);
                
                // 更新会话时间
                conversationService.updateLastMessageAt(userId, conversationId);
                
                // 发送 final 事件，包含解析后的完整内容（用于前端流式显示）
                Map<String, Object> finalData = new HashMap<>();
                finalData.put("type", "single");
                finalData.put("personaId", personaId);
                finalData.put("content", finalContent); // 解析后的纯文本内容
                finalData.put("ts", System.currentTimeMillis());
                
                String finalDataJson = objectMapper.writeValueAsString(finalData);
                logger.info("Sending final event for single chat: personaId={}, content_length={}, data={}", 
                        personaId, finalContent.length(), finalDataJson);
                
                try {
                    emitter.send(SseEmitter.event()
                            .name("final")
                            .data(finalDataJson));
                    logger.info("Final event sent successfully");
                } catch (Exception e) {
                    logger.error("Failed to send final event", e);
                    throw e;
                }
                
                // 发送 done 事件
                Map<String, Object> doneData = new HashMap<>();
                doneData.put("ok", true);
                try {
                    emitter.send(SseEmitter.event().name("done").data(objectMapper.writeValueAsString(doneData)));
                    logger.info("Done event sent successfully");
                } catch (Exception e) {
                    logger.error("Failed to send done event", e);
                }
                
                emitter.complete();
                logger.info("SSE emitter completed");
                
            } catch (Exception e) {
                logger.error("Error in handleSingleChatStream", e);
                try {
                    Map<String, Object> errorData = new HashMap<>();
                    errorData.put("error", "INTERNAL_ERROR");
                    errorData.put("message", e.getMessage());
                    emitter.send(SseEmitter.event().name("error").data(objectMapper.writeValueAsString(errorData)));
                } catch (Exception ex) {
                    logger.error("Failed to send error event", ex);
                }
                emitter.complete();
            }
        });
    }

    /**
     * 处理群聊流式响应（并行执行每个persona的Coze工作流）
     */
    private void handleGroupChatStream(String userId, String conversationId, String message, 
                                      List<String> personaIds, SseEmitter emitter) {
        CompletableFuture.runAsync(() -> {
            try {
                // 解析 @ 符号
                List<String> mentionedPersonaIds = extractMentionedPersonas(message);
                String cleanedMessage = removeMentions(message).trim();
                
                // 计算最终参与人格
                List<String> finalPersonaIds = calculateFinalPersonaIds(userId, personaIds, mentionedPersonaIds);
                logger.info("Final persona IDs for handleGroupChatStream: userId={}, conversationId={}, finalPersonaIds={}", 
                        userId, conversationId, finalPersonaIds);
                
                // 获取 personas
                List<Persona> personas = personaService.getPersonasByPersonaIds(userId, finalPersonaIds);
                if (personas.size() != finalPersonaIds.size()) {
                    logger.warn("Some personas not found. Expected: {}, Found: {}", finalPersonaIds.size(), personas.size());
                }
                
                // 构建上下文消息
                String contextMessage = buildContextMessage(userId, conversationId, cleanedMessage);
                
                // 并行调用每个 persona 的 Coze 工作流
                AtomicInteger completedCount = new AtomicInteger(0);
                int totalPersonas = finalPersonaIds.size();
                List<Map<String, Object>> allReplies = Collections.synchronizedList(new ArrayList<>());
                ReentrantLock lock = new ReentrantLock();
                
                // 创建专用线程池
                ExecutorService personaExecutor = createPersonaExecutorService(totalPersonas);
                
                try {
                    // 为每个 personaId 创建并行任务
                    for (String personaId : finalPersonaIds) {
                        final String finalPersonaId = personaId; // 保存为 final 变量供 lambda 使用
                        CompletableFuture.supplyAsync(() -> {
                            try {
                                // 为当前 persona 构建单聊命令
                                Map<String, Object> cozeCommand = buildCozeSingleChatCommand(contextMessage, List.of(finalPersonaId));
                                String cozeCommandJson = objectMapper.writeValueAsString(cozeCommand);
                                
                                // 调用 Coze API（单聊模式）
                                String replyText = cozeClient.sendChat(userId, cozeCommandJson);
                                logger.info("Coze API call completed for personaId={}, userId={}, conversationId={}, reply_length={}", 
                                        finalPersonaId, userId, conversationId, replyText.length());
                                
                                // 提取 content（支持多种JSON结构）
                                String content = extractContentFromCozeReply(replyText);
                                if (content == null || content.trim().isEmpty()) {
                                    // 如果提取失败，检查是否是错误信息，如果是则返回空字符串让兜底逻辑处理
                                    if (replyText.contains("请你明确一下具体需求") || 
                                        replyText.contains("输入内容似乎是一些JSON") ||
                                        replyText.contains("不太明确你希望我基于此执行何种操作")) {
                                        logger.warn("Coze returned error message for personaId={}, will use fallback", finalPersonaId);
                                        throw new RuntimeException("Content extraction failed: error message from Coze");
                                    }
                                    // 否则尝试使用原始回复
                                    logger.warn("Failed to extract content for personaId={}, using raw reply", finalPersonaId);
                                    content = replyText.trim();
                                    if (content.isEmpty()) {
                                        throw new RuntimeException("Content extraction failed: empty reply");
                                    }
                                }
                                
                                return content;
                            } catch (Exception e) {
                                logger.error("Error calling Coze API for personaId={}: {}", finalPersonaId, e.getMessage(), e);
                                throw new RuntimeException(e);
                            }
                        }, personaExecutor)
                        .orTimeout(30, TimeUnit.SECONDS) // 单 persona 超时 30 秒
                        .exceptionally(throwable -> {
                            // 超时或异常时返回兜底回复
                            if (throwable instanceof TimeoutException) {
                                logger.warn("Coze API call timeout for personaId={}, using fallback reply", finalPersonaId);
                            } else {
                                logger.error("Coze API call failed for personaId={}, using fallback reply: {}", 
                                        finalPersonaId, throwable.getMessage());
                            }
                            return "该人格开小差了";
                        })
                        .thenAccept(content -> {
                            try {
                                // 获取 persona 信息
                                Persona persona = personas.stream()
                                        .filter(p -> p.getPersonaId().equals(finalPersonaId))
                                        .findFirst()
                                        .orElse(null);
                                
                                if (persona == null) {
                                    logger.warn("Persona not found for personaId={}", finalPersonaId);
                                    completedCount.incrementAndGet();
                                    return;
                                }
                                
                                // 立即保存消息并发送SSE事件（回调逻辑）
                                lock.lock();
                                try {
                                    Message assistantMessage = new Message(
                                            userId, 
                                            conversationId, 
                                            finalPersonaId, 
                                            "assistant", 
                                            content
                                    );
                                    assistantMessage = messageRepository.save(assistantMessage);
                                    
                                    // 构建回复数据
                                    Map<String, Object> replyMap = new HashMap<>();
                                    replyMap.put("personaId", finalPersonaId);
                                    replyMap.put("mbti", persona.getMbti());
                                    replyMap.put("reply", content);
                                    replyMap.put("ts", System.currentTimeMillis());
                                    allReplies.add(replyMap);
                                    
                                    // 立即发送delta事件（包含完整回复）
                                    try {
                                        Map<String, Object> deltaData = new HashMap<>();
                                        deltaData.put("personaId", finalPersonaId);
                                        deltaData.put("mbti", persona.getMbti());
                                        deltaData.put("delta", content); // 发送完整回复作为delta
                                        deltaData.put("ts", System.currentTimeMillis());
                                        
                                        emitter.send(SseEmitter.event()
                                                .name("delta")
                                                .data(objectMapper.writeValueAsString(deltaData)));
                                        logger.debug("Sent delta event for personaId={}", finalPersonaId);
                                    } catch (Exception e) {
                                        logger.error("Failed to send delta event for personaId={}", finalPersonaId, e);
                                    }
                                    
                                    completedCount.incrementAndGet();
                                    logger.info("Persona task completed: personaId={}, completed={}/{}", 
                                            finalPersonaId, completedCount.get(), totalPersonas);
                                    
                                    // 检查是否所有任务完成，如果是则发送final事件
                                    if (completedCount.get() >= totalPersonas) {
                                        // 发送final事件（只发送一次，包含所有replies）
                                        try {
                                            Map<String, Object> finalData = new HashMap<>();
                                            finalData.put("type", "group");
                                            
                                            Map<String, Object> result = new HashMap<>();
                                            
                                            // 构建 displayText
                                            StringBuilder displayTextBuilder = new StringBuilder();
                                            for (Map<String, Object> reply : allReplies) {
                                                displayTextBuilder.append(reply.get("personaId"))
                                                        .append(": ")
                                                        .append(reply.get("reply"))
                                                        .append("\n");
                                            }
                                            result.put("displayText", displayTextBuilder.toString().trim());
                                            
                                            // 构建 replies 数组（前端期望的格式）
                                            List<Map<String, Object>> repliesForFrontend = new ArrayList<>();
                                            for (Map<String, Object> reply : allReplies) {
                                                Map<String, Object> replyForFrontend = new HashMap<>();
                                                replyForFrontend.put("personaId", reply.get("personaId"));
                                                replyForFrontend.put("content", reply.get("reply"));
                                                replyForFrontend.put("emotionTag", null);
                                                replyForFrontend.put("hasCoreInsight", false);
                                                replyForFrontend.put("coreInsightNote", null);
                                                repliesForFrontend.add(replyForFrontend);
                                            }
                                            result.put("replies", repliesForFrontend);
                                            finalData.put("result", result);
                                            
                                            emitter.send(SseEmitter.event()
                                                    .name("final")
                                                    .data(objectMapper.writeValueAsString(finalData)));
                                            logger.debug("Sent final event: completed={}/{}, replies={}", 
                                                    completedCount.get(), totalPersonas, repliesForFrontend.size());
                                        } catch (Exception e) {
                                            logger.error("Failed to send final event", e);
                                        }
                                        try {
                                            // 更新会话时间
                                            conversationService.updateLastMessageAt(userId, conversationId);
                                            
                                            // 发送 done 事件
                                            Map<String, Object> doneData = new HashMap<>();
                                            doneData.put("ok", true);
                                            emitter.send(SseEmitter.event().name("done").data(objectMapper.writeValueAsString(doneData)));
                                            logger.debug("Sent done event: all personas completed");
                                            
                                            emitter.complete();
                                        } catch (Exception e) {
                                            logger.error("Error sending done event", e);
                                            emitter.complete();
                                        }
                                    }
                                } finally {
                                    lock.unlock();
                                }
                            } catch (Exception e) {
                                logger.error("Error processing persona reply for personaId={}", finalPersonaId, e);
                                completedCount.incrementAndGet();
                            }
                        });
                    }
                } catch (Exception e) {
                    logger.error("Error creating persona tasks", e);
                    throw e;
                }
                
                // 异步关闭线程池（在所有任务完成后）
                CompletableFuture.runAsync(() -> {
                    // 等待所有任务完成
                    int maxWaitTime = 300; // 最多等待300秒
                    int waitInterval = 100; // 每100ms检查一次
                    int waited = 0;
                    while (completedCount.get() < totalPersonas && waited < maxWaitTime * 10) {
                        try {
                            Thread.sleep(waitInterval);
                            waited++;
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            logger.warn("Interrupted while waiting for persona tasks to complete");
                            break;
                        }
                    }
                    // 关闭线程池
                    shutdownExecutor(personaExecutor, "handleGroupChatStream");
                });
                
            } catch (Exception e) {
                logger.error("Error in handleGroupChatStream", e);
                try {
                    Map<String, Object> errorData = new HashMap<>();
                    errorData.put("error", "INTERNAL_ERROR");
                    errorData.put("message", e.getMessage());
                    emitter.send(SseEmitter.event().name("error").data(objectMapper.writeValueAsString(errorData)));
                } catch (Exception ex) {
                    logger.error("Failed to send error event", ex);
                }
                emitter.complete();
            }
        });
    }
}

