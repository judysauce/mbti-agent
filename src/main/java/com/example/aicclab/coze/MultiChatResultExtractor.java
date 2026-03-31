package com.example.aicclab.coze;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class MultiChatResultExtractor {
    private static final Logger logger = LoggerFactory.getLogger(MultiChatResultExtractor.class);
    private final ObjectMapper objectMapper;

    public MultiChatResultExtractor() {
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 从 Coze 返回的文本中提取群聊结果
     * 
     * @param replyText Coze 返回的完整文本
     * @return 提取结果，包含 cleaned_message, selected_persona_ids, replies
     */
    public MultiChatExtractResult extract(String replyText) {
        if (replyText == null || replyText.trim().isEmpty()) {
            throw new IllegalArgumentException("Reply text cannot be empty");
        }

        logger.debug("Extracting multi-chat result from reply, length: {}", replyText.length());

        // 记录原始响应的前500字符用于调试
        String preview = replyText.length() > 500 ? replyText.substring(0, 500) + "..." : replyText;
        logger.debug("Reply text preview: {}", preview);

        JsonNode rootNode = null;

        // 提取优先级 1 - 尝试提取 JSON code block
        String jsonFromCodeBlock = extractJsonFromCodeBlock(replyText);
        if (jsonFromCodeBlock != null && !jsonFromCodeBlock.trim().isEmpty()) {
            try {
                // 清理 JSON 字符串，移除可能的非法字符
                jsonFromCodeBlock = cleanJsonString(jsonFromCodeBlock);
                rootNode = objectMapper.readTree(jsonFromCodeBlock);
                logger.debug("Successfully extracted JSON from code block");
            } catch (Exception e) {
                logger.debug("Failed to parse JSON from code block: {}", e.getMessage());
                logger.trace("JSON content that failed to parse: {}", jsonFromCodeBlock);
            }
        }

        // 提取优先级 2 - 提取第一个 { 到最后一个 } 的最大 JSON 片段
        if (rootNode == null) {
            String jsonFromText = extractLargestJsonFromText(replyText);
            if (jsonFromText != null && !jsonFromText.trim().isEmpty()) {
                try {
                    // 清理 JSON 字符串
                    jsonFromText = cleanJsonString(jsonFromText);
                    rootNode = objectMapper.readTree(jsonFromText);
                    logger.debug("Successfully extracted JSON from text");
                } catch (Exception e) {
                    logger.debug("Failed to parse JSON from text: {}", e.getMessage());
                    logger.trace("JSON content that failed to parse: {}", jsonFromText);
                }
            }
        }

        if (rootNode == null) {
            throw new IllegalArgumentException("No valid JSON found in reply text");
        }

        // 调用双通道提取方法
        DualChannelResult dualResult = extractDual(replyText);
        
        // 从双通道结果中提取 payload
        JsonNode payloadNode = dualResult.resultJson();
        
        // 继续使用原有的解析逻辑处理 payloadNode
        return extractFromPayloadNode(payloadNode, replyText);
    }

    /**
     * 双通道提取：从 Coze 返回的文本中提取 display_text 和 result_json
     * 
     * @param replyText Coze 返回的完整文本
     * @return 双通道结果
     */
    public DualChannelResult extractDual(String replyText) {
        if (replyText == null || replyText.trim().isEmpty()) {
            throw new IllegalArgumentException("Reply text cannot be empty");
        }

        logger.debug("Extracting dual-channel result from reply, length: {}", replyText.length());

        // 记录原始响应的前500字符用于调试
        String preview = replyText.length() > 500 ? replyText.substring(0, 500) + "..." : replyText;
        logger.debug("Reply text preview: {}", preview);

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

        // display_text 无论怎样都不影响成功与否（已处理，为空字符串即可）
        if (displayText == null) {
            displayText = "";
        }

        return DualChannelResult.of(displayText, payloadNode, replyText);
    }

    /**
     * 从 payload 节点中提取群聊结果（原有逻辑）
     */
    private MultiChatExtractResult extractFromPayloadNode(JsonNode payloadNode, String rawText) {
        // 记录原始 JSON 结构（用于调试）
        logger.debug("Extracted payload JSON node, fields: {}", payloadNode.fieldNames());
        String jsonPreview = payloadNode.toString().length() > 500 
                ? payloadNode.toString().substring(0, 500) + "..." 
                : payloadNode.toString();
        logger.info("Coze multi-chat payload preview: {}", jsonPreview);

        // 提取字段（优先使用强输出格式的标准字段名）
        String operation = payloadNode.has("operation") ? payloadNode.get("operation").asText() : null;
        String schemaVersion = payloadNode.has("schema_version") ? payloadNode.get("schema_version").asText() : null;
        String cleanedMessage = payloadNode.has("cleaned_message") ? payloadNode.get("cleaned_message").asText() : null;
        // 如果没有 cleaned_message，尝试从 topics 或其他字段获取（兼容旧格式）
        if ((cleanedMessage == null || cleanedMessage.isEmpty()) && payloadNode.has("topics")) {
            cleanedMessage = payloadNode.get("topics").asText();
        }
        
        // 验证 operation 是否为 group_chat（强输出格式），但不强制要求
        if (operation != null && !"group_chat".equals(operation)) {
            logger.warn("Operation is '{}', expected 'group_chat'. Continuing anyway.", operation);
        }

        // 提取 selected_persona_ids（优先使用强输出格式的标准字段名）
        List<String> selectedPersonaIds = new ArrayList<>();
        JsonNode selectedPersonaIdsNode = null;
        if (payloadNode.has("selected_persona_ids")) {
            // 标准字段名（强输出格式）
            selectedPersonaIdsNode = payloadNode.get("selected_persona_ids");
        } else if (payloadNode.has("selectedPersonaIds")) {
            // 驼峰格式
            selectedPersonaIdsNode = payloadNode.get("selectedPersonaIds");
        } else if (payloadNode.has("participants")) {
            // 兼容字段（旧格式）
            selectedPersonaIdsNode = payloadNode.get("participants");
        }

        if (selectedPersonaIdsNode != null && selectedPersonaIdsNode.isArray()) {
            for (JsonNode node : selectedPersonaIdsNode) {
                if (node.isTextual()) {
                    selectedPersonaIds.add(node.asText());
                }
            }
        }

        // 提取 replies（优先使用强输出格式的标准字段名）
        JsonNode repliesNode = null;
        if (payloadNode.has("replies")) {
            // 标准字段名（强输出格式）
            repliesNode = payloadNode.get("replies");
        } else if (payloadNode.has("responses")) {
            // 兼容字段（旧格式）
            repliesNode = payloadNode.get("responses");
        } else if (payloadNode.has("reply")) {
            repliesNode = payloadNode.get("reply");
        } else if (payloadNode.has("reply_list")) {
            repliesNode = payloadNode.get("reply_list");
        } else if (payloadNode.has("replyList")) {
            repliesNode = payloadNode.get("replyList");
        } else if (payloadNode.has("persona_replies")) {
            repliesNode = payloadNode.get("persona_replies");
        } else if (payloadNode.has("personaReplies")) {
            repliesNode = payloadNode.get("personaReplies");
        }

        if (repliesNode == null) {
            // 收集所有字段名
            List<String> fieldNames = new ArrayList<>();
            payloadNode.fieldNames().forEachRemaining(fieldNames::add);
            logger.error("replies not found in payload. Available fields: {}", fieldNames);
            logger.error("Full JSON payload: {}", payloadNode.toString());
            throw new IllegalArgumentException("replies not found in the payload. Available fields: " + 
                    String.join(", ", fieldNames));
        }

        if (!repliesNode.isArray()) {
            logger.error("replies is not an array. Type: {}, Value: {}", repliesNode.getNodeType(), repliesNode.toString());
            throw new IllegalArgumentException("replies is not an array in the response. Type: " + repliesNode.getNodeType());
        }

        // 如果 selectedPersonaIds 为空，尝试从 replies 中提取
        if (selectedPersonaIds.isEmpty() && repliesNode.isArray()) {
            for (JsonNode replyNode : repliesNode) {
                String pid = null;
                if (replyNode.has("persona_id")) {
                    pid = replyNode.get("persona_id").asText();
                } else if (replyNode.has("personaId")) {
                    pid = replyNode.get("personaId").asText();
                } else if (replyNode.has("id")) {
                    pid = replyNode.get("id").asText();
                }
                if (pid != null && !pid.isEmpty() && !selectedPersonaIds.contains(pid)) {
                    selectedPersonaIds.add(pid);
                }
            }
        }

        List<ReplyItem> replies = new ArrayList<>();
        for (JsonNode replyNode : repliesNode) {
            // 校验必需字段（优先使用强输出格式的标准字段名 persona_id）
            String personaId = null;
            if (replyNode.has("persona_id")) {
                // 标准字段名（强输出格式）
                personaId = replyNode.get("persona_id").asText();
            } else if (replyNode.has("personaId")) {
                // 驼峰格式
                personaId = replyNode.get("personaId").asText();
            } else if (replyNode.has("id")) {
                // 兼容字段（旧格式）
                personaId = replyNode.get("id").asText();
            }

            if (personaId == null || personaId.isEmpty()) {
                logger.warn("Skipping reply node without persona_id/id: {}", replyNode);
                continue;
            }

            if (!replyNode.has("content")) {
                logger.warn("Skipping reply node without content: {}", replyNode);
                continue;
            }

            String content = replyNode.get("content").asText();

            if (personaId == null || personaId.isEmpty() || content == null || content.isEmpty()) {
                logger.warn("Skipping reply node with empty persona_id or content: {}", replyNode);
                continue;
            }

            // 提取 mbti（优先使用标准字段名，若缺失则 mbti=personaId）
            String mbti = null;
            if (replyNode.has("mbti")) {
                mbti = replyNode.get("mbti").asText();
            } else if (replyNode.has("MBTI")) {
                mbti = replyNode.get("MBTI").asText();
            }
            if (mbti == null || mbti.isEmpty()) {
                mbti = personaId;
            }

            // 校验 mbti 必须属于 16 MBTI 枚举（若 mbti 缺失则用 personaId 校验）
            if (!isValidMBTI(mbti)) {
                logger.warn("Invalid MBTI: {}, using personaId {} instead", mbti, personaId);
                mbti = personaId;
                if (!isValidMBTI(mbti)) {
                    logger.warn("personaId {} is also not a valid MBTI, but continuing", personaId);
                }
            }

            // 提取 emotionTag（优先使用标准字段名 emotion_tag，若缺失则 "未标注"）
            // 注意：不校验枚举，不因 emotion_tag 不合规导致失败
            String emotionTag = "未标注";
            if (replyNode.has("emotion_tag")) {
                // 标准字段名（强输出格式）
                emotionTag = replyNode.get("emotion_tag").asText();
            } else if (replyNode.has("emotionTag")) {
                // 驼峰格式
                emotionTag = replyNode.get("emotionTag").asText();
            } else if (replyNode.has("style")) {
                // 兼容字段（旧格式）
                emotionTag = replyNode.get("style").asText();
            }
            if (emotionTag == null || emotionTag.isEmpty()) {
                logger.warn("emotion_tag missing for personaId {}, using default '未标注'", personaId);
                emotionTag = "未标注";
            }
            // 如果 emotion_tag 太长（>20 字），截断
            if (emotionTag.length() > 20) {
                logger.warn("emotion_tag too long ({} chars) for personaId {}, truncating", emotionTag.length(), personaId);
                emotionTag = emotionTag.substring(0, 20);
            }

            // 提取 hasCoreInsight（优先使用标准字段名 has_core_insight）
            boolean hasCoreInsight = false;
            if (replyNode.has("has_core_insight")) {
                // 标准字段名（强输出格式）
                hasCoreInsight = replyNode.get("has_core_insight").asBoolean();
            } else if (replyNode.has("hasCoreInsight")) {
                // 驼峰格式
                hasCoreInsight = replyNode.get("hasCoreInsight").asBoolean();
            }

            // 提取 coreInsightNote（优先使用标准字段名 core_insight_note）
            String coreInsightNote = "";
            if (replyNode.has("core_insight_note")) {
                // 标准字段名（强输出格式）
                coreInsightNote = replyNode.get("core_insight_note").asText();
            } else if (replyNode.has("coreInsightNote")) {
                // 驼峰格式
                coreInsightNote = replyNode.get("coreInsightNote").asText();
            } else if (replyNode.has("reference")) {
                // 兼容字段（旧格式）
                coreInsightNote = replyNode.get("reference").asText();
            }
            if (coreInsightNote == null) {
                coreInsightNote = "";
            }
            
            // 如果 hasCoreInsight 为 false 但 coreInsightNote 不为空，自动设置为 true
            if (!hasCoreInsight && !coreInsightNote.isEmpty()) {
                hasCoreInsight = true;
            }

            replies.add(new ReplyItem(personaId, mbti, content, emotionTag, hasCoreInsight, coreInsightNote));
        }

        if (replies.isEmpty()) {
            throw new IllegalArgumentException("No valid replies found in the response");
        }

        // 校验数量
        if (selectedPersonaIds.size() != replies.size()) {
            logger.warn("selected_persona_ids count ({}) != replies count ({})", 
                    selectedPersonaIds.size(), replies.size());
        }

        logger.info("Extracted multi-chat result: cleaned_message={}, selected_persona_ids={}, replies={}", 
                cleanedMessage, selectedPersonaIds.size(), replies.size());

        return new MultiChatExtractResult(operation, cleanedMessage, selectedPersonaIds, replies);
    }

    /**
     * 从 markdown code block 中提取 JSON
     */
    private String extractJsonFromCodeBlock(String text) {
        // 匹配 ```json ... ``` 或 ``` ... ```
        // 使用更宽松的正则，支持多行和不同格式
        // 匹配模式：```json 后面可能有换行，然后是 JSON 内容，最后是 ```
        Pattern pattern = Pattern.compile("```(?:json)?\\s*\\r?\\n([\\s\\S]*?)\\r?\\n```", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = pattern.matcher(text);
        
        if (matcher.find()) {
            String jsonContent = matcher.group(1);
            // 清理：移除首尾空白，但保留 JSON 内部的格式
            jsonContent = jsonContent.trim();
            return jsonContent;
        }
        
        return null;
    }

    /**
     * 如果文本被逐字符分割（每个字符一行），重新组合成连续文本
     * 检测标准：如果超过 50% 的行都是单字符（或空行），则认为是逐字符分割
     */
    private String reconstructTextFromCharacterLines(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        
        String[] lines = text.split("\n");
        if (lines.length < 10) {
            // 行数太少，不太可能是逐字符分割
            return text;
        }
        
        // 统计单字符行的比例
        int singleCharLines = 0;
        int emptyLines = 0;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                emptyLines++;
            } else if (trimmed.length() == 1) {
                singleCharLines++;
            }
        }
        
        int totalNonEmptyLines = lines.length - emptyLines;
        if (totalNonEmptyLines == 0) {
            return text;
        }
        
        double singleCharRatio = (double) singleCharLines / totalNonEmptyLines;
        
        // 如果超过 50% 的行都是单字符，认为是逐字符分割
        if (singleCharRatio > 0.5) {
            logger.debug("Detected character-by-character splitting (ratio: {:.2f}), reconstructing...", String.format("%.2f", singleCharRatio));
            // 重新组合：移除所有换行符，但保留原始内容
            StringBuilder reconstructed = new StringBuilder();
            for (String line : lines) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    reconstructed.append(trimmed);
                }
            }
            String result = reconstructed.toString();
            logger.debug("Reconstructed text length: {} (original: {} lines)", result.length(), lines.length);
            return result;
        }
        
        return text;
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
            // 从第一个 { 开始
            jsonStr = jsonStr.substring(firstBrace);
        } else if (firstBracket >= 0) {
            // 从第一个 [ 开始
            jsonStr = jsonStr.substring(firstBracket);
        }
        
        return jsonStr.trim();
    }

    /**
     * 提取第一个 { 到匹配的最后一个 } 的 JSON 片段（处理嵌套大括号）
     */
    private String extractLargestJsonFromText(String text) {
        int firstBrace = text.indexOf('{');
        if (firstBrace == -1) {
            return null;
        }

        // 从第一个 { 开始，找到匹配的最后一个 }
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
            // 如果找不到匹配的 }，使用简单的 lastIndexOf（可能不完整，但总比没有好）
            lastBrace = text.lastIndexOf('}');
            if (lastBrace == -1 || lastBrace <= firstBrace) {
                return null;
            }
        }

        return text.substring(firstBrace, lastBrace + 1);
    }

    /**
     * 校验是否为有效的 MBTI 类型（16 种）
     */
    private boolean isValidMBTI(String mbti) {
        if (mbti == null || mbti.length() != 4) {
            return false;
        }
        String[] validMBTIs = {
            "INTJ", "INTP", "ENTJ", "ENTP",
            "INFJ", "INFP", "ENFJ", "ENFP",
            "ISTJ", "ISFJ", "ESTJ", "ESFJ",
            "ISTP", "ISFP", "ESTP", "ESFP"
        };
        String upperMbti = mbti.toUpperCase();
        for (String valid : validMBTIs) {
            if (valid.equals(upperMbti)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 提取结果内部类
     */
    public static class MultiChatExtractResult {
        private final String operation;
        private final String cleanedMessage;
        private final List<String> selectedPersonaIds;
        private final List<ReplyItem> replies;

        public MultiChatExtractResult(String operation, String cleanedMessage, 
                                     List<String> selectedPersonaIds, List<ReplyItem> replies) {
            this.operation = operation;
            this.cleanedMessage = cleanedMessage;
            this.selectedPersonaIds = selectedPersonaIds;
            this.replies = replies;
        }

        public String getOperation() {
            return operation;
        }

        public String getCleanedMessage() {
            return cleanedMessage;
        }

        public List<String> getSelectedPersonaIds() {
            return selectedPersonaIds;
        }

        public List<ReplyItem> getReplies() {
            return replies;
        }
    }

    /**
     * 回复项内部类
     */
    public static class ReplyItem {
        private final String personaId;
        private final String mbti;
        private final String content;
        private final String emotionTag;
        private final boolean hasCoreInsight;
        private final String coreInsightNote;

        public ReplyItem(String personaId, String mbti, String content, String emotionTag, 
                        boolean hasCoreInsight, String coreInsightNote) {
            this.personaId = personaId;
            this.mbti = mbti;
            this.content = content;
            this.emotionTag = emotionTag;
            this.hasCoreInsight = hasCoreInsight;
            this.coreInsightNote = coreInsightNote;
        }

        public String getPersonaId() {
            return personaId;
        }

        public String getMbti() {
            return mbti;
        }

        public String getContent() {
            return content;
        }

        public String getEmotionTag() {
            return emotionTag;
        }

        public boolean isHasCoreInsight() {
            return hasCoreInsight;
        }

        public String getCoreInsightNote() {
            return coreInsightNote;
        }
    }
}

