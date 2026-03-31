package com.example.aicclab.coze;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 会话摘要结果提取器（双通道解析）
 */
@Component
public class SummaryResultExtractor {
    private static final Logger logger = LoggerFactory.getLogger(SummaryResultExtractor.class);
    private final ObjectMapper objectMapper;

    public SummaryResultExtractor() {
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 从 Coze 返回的文本中提取摘要结果
     * 
     * @param replyText Coze 返回的完整文本
     * @param conversationId 会话 ID
     * @return 摘要提取结果
     */
    public SummaryExtractResult extract(String replyText, String conversationId) {
        if (replyText == null || replyText.trim().isEmpty()) {
            throw new IllegalArgumentException("Reply text cannot be empty");
        }

        logger.debug("Extracting summary result from reply, length: {}, conversationId: {}", 
                replyText.length(), conversationId);

        JsonNode rootNode = null;

        // 提取优先级 1 - 尝试提取 JSON code block
        String jsonFromCodeBlock = extractJsonFromCodeBlock(replyText);
        if (jsonFromCodeBlock != null && !jsonFromCodeBlock.trim().isEmpty()) {
            try {
                jsonFromCodeBlock = cleanJsonString(jsonFromCodeBlock);
                rootNode = objectMapper.readTree(jsonFromCodeBlock);
                logger.debug("Successfully extracted JSON from code block");
            } catch (Exception e) {
                logger.debug("Failed to parse JSON from code block: {}", e.getMessage());
            }
        }

        // 提取优先级 2 - 提取第一个 { 到最后一个 } 的最大 JSON 片段
        if (rootNode == null) {
            String jsonFromText = extractLargestJsonFromText(replyText);
            if (jsonFromText != null && !jsonFromText.trim().isEmpty()) {
                try {
                    jsonFromText = cleanJsonString(jsonFromText);
                    rootNode = objectMapper.readTree(jsonFromText);
                    logger.debug("Successfully extracted JSON from text");
                } catch (Exception e) {
                    logger.debug("Failed to parse JSON from text: {}", e.getMessage());
                }
            }
        }

        if (rootNode == null) {
            throw new IllegalArgumentException("No valid JSON found in reply text");
        }

        // 双通道判定
        String displayText = "";
        JsonNode payloadNode;

        if (rootNode.has("result_json")) {
            // 双通道格式：有 result_json 字段
            logger.debug("Detected dual-channel format with result_json");
            displayText = rootNode.has("display_text") ? rootNode.get("display_text").asText("") : "";
            payloadNode = rootNode.get("result_json");
            if (payloadNode == null || !payloadNode.isObject()) {
                throw new IllegalArgumentException("result_json must be a JSON object");
            }
        } else {
            // 兼容老格式：整个 root 就是 payload
            logger.debug("Using legacy format (entire root as payload)");
            displayText = "";
            payloadNode = rootNode;
        }

        // 提取摘要字段
        String operation = payloadNode.has("operation") ? payloadNode.get("operation").asText() : null;
        if (operation != null && !"summarize".equals(operation)) {
            logger.warn("Operation is '{}', expected 'summarize'. Continuing anyway.", operation);
        }

        // summary_text 必须存在且非空
        if (!payloadNode.has("summary_text") || payloadNode.get("summary_text").asText("").trim().isEmpty()) {
            throw new IllegalArgumentException("summary_text is required and cannot be empty");
        }
        String summaryText = payloadNode.get("summary_text").asText();

        // summary_json 不存在则用 "{}" 兜底
        String summaryJson = "{}";
        if (payloadNode.has("summary_json")) {
            JsonNode summaryJsonNode = payloadNode.get("summary_json");
            if (summaryJsonNode.isTextual()) {
                summaryJson = summaryJsonNode.asText();
            } else {
                summaryJson = summaryJsonNode.toString();
            }
        }

        // based_on_message_ids（可选）
        List<Long> basedOnMessageIds = new ArrayList<>();
        if (payloadNode.has("meta") && payloadNode.get("meta").isObject()) {
            JsonNode meta = payloadNode.get("meta");
            if (meta.has("based_on_message_ids") && meta.get("based_on_message_ids").isArray()) {
                for (JsonNode idNode : meta.get("based_on_message_ids")) {
                    if (idNode.isNumber()) {
                        basedOnMessageIds.add(idNode.asLong());
                    } else if (idNode.isTextual()) {
                        try {
                            basedOnMessageIds.add(Long.parseLong(idNode.asText()));
                        } catch (NumberFormatException e) {
                            logger.warn("Failed to parse message ID: {}", idNode.asText());
                        }
                    }
                }
            }
        }

        logger.info("Extracted summary: conversationId={}, summaryText_length={}, basedOnMessageIds_count={}", 
                conversationId, summaryText.length(), basedOnMessageIds.size());

        return new SummaryExtractResult(displayText, conversationId, summaryText, summaryJson, 
                basedOnMessageIds, replyText);
    }

    /**
     * 从 markdown code block 中提取 JSON
     */
    private String extractJsonFromCodeBlock(String text) {
        Pattern pattern = Pattern.compile("```(?:json)?\\s*\\r?\\n([\\s\\S]*?)\\r?\\n```", 
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(text);
        
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        
        return null;
    }

    /**
     * 提取第一个 { 到匹配的最后一个 } 的 JSON 片段（处理嵌套大括号）
     */
    private String extractLargestJsonFromText(String text) {
        int firstBrace = text.indexOf('{');
        if (firstBrace == -1) {
            return null;
        }

        int braceCount = 0;
        int lastBrace = -1;
        for (int i = firstBrace; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                braceCount++;
            } else if (c == '}') {
                braceCount--;
                if (braceCount == 0) {
                    lastBrace = i;
                    break;
                }
            }
        }

        if (lastBrace == -1 || lastBrace <= firstBrace) {
            int lastIndexOf = text.lastIndexOf('}');
            if (lastIndexOf == -1 || lastIndexOf <= firstBrace) {
                return null;
            }
            lastBrace = lastIndexOf;
        }

        return text.substring(firstBrace, lastBrace + 1);
    }

    /**
     * 清理 JSON 字符串，移除可能导致解析失败的字符
     */
    private String cleanJsonString(String jsonStr) {
        if (jsonStr == null) {
            return null;
        }
        
        // 移除 BOM 标记
        if (jsonStr.startsWith("\uFEFF")) {
            jsonStr = jsonStr.substring(1);
        }
        
        // 统一换行符
        jsonStr = jsonStr.replaceAll("\\r\\n", "\n").replaceAll("\\r", "\n");
        
        // 移除 JSON 对象/数组外的空白字符
        jsonStr = jsonStr.trim();
        
        // 确保以 { 或 [ 开头
        int firstBrace = jsonStr.indexOf('{');
        int firstBracket = jsonStr.indexOf('[');
        
        if (firstBrace >= 0 && (firstBracket < 0 || firstBrace < firstBracket)) {
            jsonStr = jsonStr.substring(firstBrace);
        } else if (firstBracket >= 0) {
            jsonStr = jsonStr.substring(firstBracket);
        }
        
        return jsonStr.trim();
    }

    /**
     * 摘要提取结果 DTO
     */
    public static class SummaryExtractResult {
        private final String displayText;
        private final String conversationId;
        private final String summaryText;
        private final String summaryJson;
        private final List<Long> basedOnMessageIds;
        private final String raw;

        public SummaryExtractResult(String displayText, String conversationId, String summaryText, 
                                   String summaryJson, List<Long> basedOnMessageIds, String raw) {
            this.displayText = displayText != null ? displayText : "";
            this.conversationId = conversationId;
            this.summaryText = summaryText;
            this.summaryJson = summaryJson != null ? summaryJson : "{}";
            this.basedOnMessageIds = basedOnMessageIds != null ? basedOnMessageIds : new ArrayList<>();
            this.raw = raw;
        }

        public String getDisplayText() {
            return displayText;
        }

        public String getConversationId() {
            return conversationId;
        }

        public String getSummaryText() {
            return summaryText;
        }

        public String getSummaryJson() {
            return summaryJson;
        }

        public List<Long> getBasedOnMessageIds() {
            return basedOnMessageIds;
        }

        public String getRaw() {
            return raw;
        }
    }
}

