package com.example.aicclab.service;

import com.example.aicclab.coze.CozeApiException;
import com.example.aicclab.coze.CozeClient;
import com.example.aicclab.coze.SummaryResultExtractor;
import com.example.aicclab.entity.ConversationSummary;
import com.example.aicclab.entity.Message;
import com.example.aicclab.repository.ConversationSummaryRepository;
import com.example.aicclab.repository.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话摘要服务（长期记忆）
 */
@Service
public class SummaryService {
    private static final Logger logger = LoggerFactory.getLogger(SummaryService.class);
    
    // 摘要触发阈值常量
    private static final int MIN_TOTAL_FOR_FIRST_SUMMARY = 12;
    private static final int DELTA_FOR_UPDATE = 8;
    private static final int RECENT_FOR_SUMMARY = 20;
    
    private final ConversationSummaryRepository summaryRepository;
    private final MessageRepository messageRepository;
    private final CozeClient cozeClient;
    private final SummaryResultExtractor extractor;
    private final ObjectMapper objectMapper;

    public SummaryService(ConversationSummaryRepository summaryRepository,
                         MessageRepository messageRepository,
                         CozeClient cozeClient,
                         SummaryResultExtractor extractor) {
        this.summaryRepository = summaryRepository;
        this.messageRepository = messageRepository;
        this.cozeClient = cozeClient;
        this.extractor = extractor;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 判断是否需要更新摘要
     */
    public boolean shouldSummarize(String userId, String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) {
            return false;
        }

        long total = messageRepository.countByUserIdAndConversationId(userId, conversationId);
        var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);

        if (summaryOpt.isEmpty()) {
            // 首次摘要：消息数 >= MIN_TOTAL_FOR_FIRST_SUMMARY
            return total >= MIN_TOTAL_FOR_FIRST_SUMMARY;
        } else {
            // 更新摘要：新增消息数 >= DELTA_FOR_UPDATE
            ConversationSummary summary = summaryOpt.get();
            int previousCount = summary.getMessageCountAtSummarize() != null 
                    ? summary.getMessageCountAtSummarize() 
                    : 0;
            return (total - previousCount) >= DELTA_FOR_UPDATE;
        }
    }

    /**
     * 更新会话摘要
     * 
     * @param userId 用户 ID
     * @param conversationId 会话 ID
     * @param force 是否强制更新（忽略阈值）
     */
    @Transactional
    public void updateSummary(String userId, String conversationId, boolean force) {
        if (conversationId == null || conversationId.trim().isEmpty()) {
            logger.warn("Cannot update summary: conversationId is empty");
            return;
        }

        // 检查是否需要更新
        if (!force && !shouldSummarize(userId, conversationId)) {
            logger.debug("Summary update skipped: userId={}, conversationId={}, reason=threshold not met", 
                    userId, conversationId);
            return;
        }

        try {
            // 查找现有摘要
            var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);
            ConversationSummary summary = summaryOpt.orElse(new ConversationSummary(userId, conversationId));

            // 获取最近 RECENT_FOR_SUMMARY 条消息（按时间正序）
            Pageable pageable = PageRequest.of(0, RECENT_FOR_SUMMARY);
            List<Message> recentMessages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtDesc(
                    userId, conversationId, pageable);
            
            // 反转列表，使其按时间正序
            List<Message> orderedMessages = new ArrayList<>(recentMessages);
            orderedMessages.sort((m1, m2) -> m1.getCreatedAt().compareTo(m2.getCreatedAt()));

            if (orderedMessages.isEmpty()) {
                logger.warn("No messages found for summary: userId={}, conversationId={}", userId, conversationId);
                return;
            }

            // 构建 Coze 输入 JSON
            Map<String, Object> command = buildCozeSummaryCommand(userId, conversationId, summary, orderedMessages);
            String commandJson;
            try {
                commandJson = objectMapper.writeValueAsString(command);
            } catch (Exception e) {
                logger.error("Failed to serialize summary command JSON", e);
                return;
            }

            logger.info("Calling Coze Update_Conversation_Summary Flow: userId={}, conversationId={}, message_count={}", 
                    userId, conversationId, orderedMessages.size());

            // 调用 Coze
            String replyText;
            try {
                replyText = cozeClient.sendChat(userId, commandJson);
            } catch (CozeApiException e) {
                logger.error("Coze summary API call failed: userId={}, conversationId={}, error={}", 
                        userId, conversationId, e.getMessage(), e);
                return;
            } catch (Exception e) {
                logger.error("Unexpected error calling Coze summary: userId={}, conversationId={}", userId, conversationId, e);
                return;
            }

            // 解析 Coze 返回
            SummaryResultExtractor.SummaryExtractResult extractResult;
            try {
                extractResult = extractor.extract(replyText, conversationId);
            } catch (Exception e) {
                logger.error("Failed to extract summary result: userId={}, conversationId={}, error={}", 
                        userId, conversationId, e.getMessage(), e);
                return;
            }

            // 更新或保存摘要
            summary.setSchemaVersion("1.0");
            summary.setSummaryText(extractResult.getSummaryText());
            summary.setSummaryJson(extractResult.getSummaryJson());
            
            // 设置最后一条消息的 ID
            Message lastMessage = orderedMessages.get(orderedMessages.size() - 1);
            summary.setLastSummarizedMessageId(lastMessage.getId());
            
            // 设置消息总数
            long total = messageRepository.countByUserIdAndConversationId(userId, conversationId);
            summary.setMessageCountAtSummarize((int) total);
            
            // 保存原始输出（可选，用于调试）
            summary.setRawModelOutput(extractResult.getRaw());

            summaryRepository.save(summary);
            logger.info("Summary updated successfully: userId={}, conversationId={}, summaryText_length={}", 
                    userId, conversationId, extractResult.getSummaryText().length());

        } catch (Exception e) {
            // 失败只 warn 日志，不影响聊天主流程
            logger.warn("Failed to update summary (non-blocking): userId={}, conversationId={}, error={}", 
                    userId, conversationId, e.getMessage(), e);
        }
    }

    /**
     * 构建 Coze 摘要命令 JSON
     * 根据 Update_Conversation_Summary 工作流的输入格式要求：
     * - conversation_id: 会话唯一标识
     * - previous_summary: 上一版会话摘要（字符串，可能为空）
     * - recent_messages: 新增消息列表（每条包含 role、persona_id、content、message_id）
     * - summary_policy: 摘要长度/条目的限制规则（可选）
     */
    private Map<String, Object> buildCozeSummaryCommand(String userId, String conversationId, 
                                                        ConversationSummary previousSummary,
                                                        List<Message> recentMessages) {
        Map<String, Object> command = new HashMap<>();
        command.put("mode", "UPDATE_CONVERSATION_SUMMARY");
        command.put("operation", "summarize");
        command.put("schema_version", "1.0");
        command.put("user_id", userId);
        command.put("conversation_id", conversationId);

        // previous_summary: 字符串格式（可能为空）
        // 优先使用 summary_text，如果为空则使用空字符串
        String previousSummaryText = "";
        if (previousSummary.getSummaryText() != null && !previousSummary.getSummaryText().trim().isEmpty()) {
            previousSummaryText = previousSummary.getSummaryText();
        } else if (previousSummary.getSummaryJson() != null && !previousSummary.getSummaryJson().trim().isEmpty() 
                && !"{}".equals(previousSummary.getSummaryJson())) {
            // 如果 summary_text 为空，尝试从 summary_json 中提取文本
            try {
                // 尝试解析 summary_json 并提取文本内容
                Map<String, Object> summaryJsonMap = objectMapper.readValue(previousSummary.getSummaryJson(), Map.class);
                if (summaryJsonMap.containsKey("主题")) {
                    previousSummaryText = "主题: " + summaryJsonMap.get("主题");
                }
                // 可以添加更多字段的提取逻辑
            } catch (Exception e) {
                logger.debug("Failed to parse summary_json for previous_summary: {}", e.getMessage());
            }
        }
        command.put("previous_summary", previousSummaryText);

        // recent_messages: 消息列表，每条包含 role、persona_id、content、message_id
        List<Map<String, Object>> recentMessagesList = new ArrayList<>();
        for (Message msg : recentMessages) {
            Map<String, Object> msgMap = new HashMap<>();
            msgMap.put("message_id", msg.getId());
            msgMap.put("role", msg.getRole());
            if (msg.getPersonaId() != null && !msg.getPersonaId().trim().isEmpty()) {
                msgMap.put("persona_id", msg.getPersonaId());
            }
            msgMap.put("content", msg.getContent());
            // timestamp 可选，但保留用于调试
            msgMap.put("timestamp", msg.getCreatedAt().toString());
            recentMessagesList.add(msgMap);
        }
        command.put("recent_messages", recentMessagesList);

        // summary_policy: 可选字段，可以配置摘要长度/条目限制
        // 例如："最多5点关键点，不超过200字"
        // 当前不设置，使用工作流默认策略
        // 如果需要，可以添加配置项或从参数传入
        // command.put("summary_policy", "最多5点关键点，不超过200字");

        return command;
    }

    /**
     * 获取会话摘要
     */
    public ConversationSummary getSummary(String userId, String conversationId) {
        return summaryRepository.findByUserIdAndConversationId(userId, conversationId)
                .orElse(null);
    }
}

