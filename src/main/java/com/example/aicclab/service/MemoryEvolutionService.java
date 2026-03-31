package com.example.aicclab.service;

import com.example.aicclab.coze.CozeApiException;
import com.example.aicclab.coze.CozeClient;
import com.example.aicclab.entity.CoreProfile;
import com.example.aicclab.entity.ConversationSummary;
import com.example.aicclab.entity.MemoryUpdateLog;
import com.example.aicclab.entity.Message;
import com.example.aicclab.entity.Persona;
import com.example.aicclab.repository.CoreProfileRepository;
import com.example.aicclab.repository.ConversationSummaryRepository;
import com.example.aicclab.repository.MemoryUpdateLogRepository;
import com.example.aicclab.repository.MessageRepository;
import com.example.aicclab.repository.PersonaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 记忆进化服务（人格进化联动）
 */
@Service
public class MemoryEvolutionService {
    private static final Logger logger = LoggerFactory.getLogger(MemoryEvolutionService.class);
    
    // 门控关键词（用于检测用户是否明确要求 persona refine）
    private static final Pattern PERSONA_REFINE_KEYWORDS = Pattern.compile(
            "(更像|不要|改成|更[^。，！？]*|语气|风格|希望.*给出.*回答)", Pattern.CASE_INSENSITIVE);
    
    private final MemoryUpdateLogRepository logRepository;
    private final ConversationSummaryRepository summaryRepository;
    private final CoreProfileRepository coreProfileRepository;
    private final PersonaRepository personaRepository;
    private final MessageRepository messageRepository;
    private final CozeClient cozeClient;
    private final ObjectMapper objectMapper;

    public MemoryEvolutionService(MemoryUpdateLogRepository logRepository,
                                  ConversationSummaryRepository summaryRepository,
                                  CoreProfileRepository coreProfileRepository,
                                  PersonaRepository personaRepository,
                                  MessageRepository messageRepository,
                                  CozeClient cozeClient) {
        this.logRepository = logRepository;
        this.summaryRepository = summaryRepository;
        this.coreProfileRepository = coreProfileRepository;
        this.personaRepository = personaRepository;
        this.messageRepository = messageRepository;
        this.cozeClient = cozeClient;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 评估并应用记忆更新（自动触发）
     */
    @Transactional
    public void evaluateAndApply(String userId, String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) {
            return;
        }

        try {
            // 获取最新的摘要
            var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);
            if (summaryOpt.isEmpty()) {
                logger.debug("No summary found for evolution: userId={}, conversationId={}", userId, conversationId);
                return;
            }

            ConversationSummary summary = summaryOpt.get();
            
            // 生成候选 patch
            List<PatchCandidate> candidates = generatePatchCandidates(userId, conversationId, summary);
            
            // 评估并应用每个候选
            for (PatchCandidate candidate : candidates) {
                evaluateAndApplyCandidate(userId, conversationId, summary.getId(), candidate, "AUTO");
            }

        } catch (Exception e) {
            // 失败不影响聊天主流程
            logger.warn("Failed to evaluate and apply memory evolution (non-blocking): userId={}, conversationId={}, error={}", 
                    userId, conversationId, e.getMessage(), e);
        }
    }

    /**
     * 生成候选 patch
     */
    private List<PatchCandidate> generatePatchCandidates(String userId, String conversationId, 
                                                        ConversationSummary summary) {
        List<PatchCandidate> candidates = new ArrayList<>();

        try {
            // 解析 summaryJson
            JsonNode summaryJson = null;
            if (summary.getSummaryJson() != null && !summary.getSummaryJson().trim().isEmpty()) {
                try {
                    summaryJson = objectMapper.readTree(summary.getSummaryJson());
                } catch (Exception e) {
                    logger.warn("Failed to parse summaryJson: {}", e.getMessage());
                }
            }

            if (summaryJson == null) {
                return candidates;
            }

            // 1. CoreProfile 候选
            PatchCandidate coreProfileCandidate = generateCoreProfileCandidate(summaryJson, summary.getSummaryText());
            if (coreProfileCandidate != null) {
                candidates.add(coreProfileCandidate);
            }

            // 2. PersonaRefine 候选（更保守，默认不自动应用）
            List<PatchCandidate> personaCandidates = generatePersonaRefineCandidates(
                    userId, conversationId, summaryJson, summary.getSummaryText());
            candidates.addAll(personaCandidates);

        } catch (Exception e) {
            logger.warn("Failed to generate patch candidates: {}", e.getMessage(), e);
        }

        return candidates;
    }

    /**
     * 生成 CoreProfile 候选 patch
     */
    private PatchCandidate generateCoreProfileCandidate(JsonNode summaryJson, String summaryText) {
        Map<String, Object> patch = new HashMap<>();
        double confidence = 0.5;
        List<String> reasons = new ArrayList<>();

        // 提取 topics（可作为 current_focus_topics）
        if (summaryJson.has("topics") && summaryJson.get("topics").isArray()) {
            List<String> topics = new ArrayList<>();
            for (JsonNode topic : summaryJson.get("topics")) {
                if (topic.isTextual()) {
                    topics.add(topic.asText());
                }
            }
            if (!topics.isEmpty()) {
                patch.put("current_focus_topics", topics);
                confidence += 0.2;
                reasons.add("提取到 topics: " + topics);
            }
        }

        // 提取 open_questions（仅做会话资产，不写 profile）
        // 这里先不写入 patch，后续可以考虑扩展

        // 提取 decisions（如果出现明确"长期偏好"）
        if (summaryJson.has("decisions") && summaryJson.get("decisions").isArray()) {
            List<String> longTermDecisions = new ArrayList<>();
            for (JsonNode decision : summaryJson.get("decisions")) {
                if (decision.isTextual()) {
                    String decisionText = decision.asText();
                    // 简单判断：包含"长期"、"目标"、"计划"等关键词
                    if (decisionText.contains("长期") || decisionText.contains("目标") || 
                        decisionText.contains("计划") || decisionText.contains("偏好")) {
                        longTermDecisions.add(decisionText);
                    }
                }
            }
            if (!longTermDecisions.isEmpty()) {
                patch.put("long_term_preferences", longTermDecisions);
                confidence += 0.2;
                reasons.add("提取到长期偏好: " + longTermDecisions);
            }
        }

        // 门控：只更新低风险、稳定的字段
        if (patch.isEmpty()) {
            return null;
        }

        // 限制置信度范围
        confidence = Math.min(confidence, 0.9);

        return new PatchCandidate("CORE_PROFILE", null, patch, confidence, String.join("; ", reasons));
    }

    /**
     * 生成 PersonaRefine 候选 patch
     */
    private List<PatchCandidate> generatePersonaRefineCandidates(String userId, String conversationId,
                                                                 JsonNode summaryJson, String summaryText) {
        List<PatchCandidate> candidates = new ArrayList<>();

        // 检查是否有明确要求 refine 的信号
        boolean hasExplicitRequest = false;
        String targetPersonaId = null;

        // 1. 检查 open_questions 中是否有 "希望某人格给出更...的回答"
        if (summaryJson.has("open_questions") && summaryJson.get("open_questions").isArray()) {
            for (JsonNode question : summaryJson.get("open_questions")) {
                if (question.isTextual()) {
                    String q = question.asText();
                    // 检测是否包含 persona ID 和 refine 关键词
                    for (String personaId : Arrays.asList("ENTP", "INFJ", "ISTJ", "ESTP", "ISFP", "ENFJ", 
                            "INTJ", "ESTJ", "ISFJ", "ENFP", "INFP", "ISTP", "ESFP", "ENTJ", "INTP", "ESFJ")) {
                        if (q.contains(personaId) && PERSONA_REFINE_KEYWORDS.matcher(q).find()) {
                            hasExplicitRequest = true;
                            targetPersonaId = personaId;
                            break;
                        }
                    }
                }
                if (hasExplicitRequest) break;
            }
        }

        // 2. 检查最近消息中是否有风格反馈（单聊模式）
        if (!hasExplicitRequest) {
            Pageable pageable = PageRequest.of(0, 10);
            List<Message> recentMessages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtDesc(
                    userId, conversationId, pageable);
            
            for (Message msg : recentMessages) {
                if ("user".equals(msg.getRole()) && msg.getContent() != null) {
                    String content = msg.getContent();
                    // 检测关键词
                    if (PERSONA_REFINE_KEYWORDS.matcher(content).find()) {
                        // 尝试提取 persona ID
                        for (String personaId : Arrays.asList("ENTP", "INFJ", "ISTJ", "ESTP", "ISFP", "ENFJ", 
                                "INTJ", "ESTJ", "ISFJ", "ENFP", "INFP", "ISTP", "ESFP", "ENTJ", "INTP", "ESFJ")) {
                            if (content.contains(personaId)) {
                                hasExplicitRequest = true;
                                targetPersonaId = personaId;
                                break;
                            }
                        }
                    }
                }
                if (hasExplicitRequest) break;
            }
        }

        // 默认：不自动应用 persona refine，只记录候选（SKIPPED）
        if (hasExplicitRequest && targetPersonaId != null) {
            Map<String, Object> patch = new HashMap<>();
            patch.put("refinement_reason", summaryText);
            double confidence = 0.6; // 中等置信度
            
            candidates.add(new PatchCandidate("PERSONA", targetPersonaId, patch, confidence, 
                    "检测到明确的 refine 请求"));
        }

        return candidates;
    }

    /**
     * 评估并应用候选 patch
     */
    private void evaluateAndApplyCandidate(String userId, String conversationId, Long sourceSummaryId,
                                          PatchCandidate candidate, String trigger) {
        MemoryUpdateLog log = new MemoryUpdateLog(userId, conversationId, trigger, candidate.getType());
        log.setSourceSummaryId(sourceSummaryId);
        log.setTargetPersonaId(candidate.getTargetPersonaId());
        log.setConfidence(candidate.getConfidence());
        log.setReason(candidate.getReason());

        try {
            String patchJson = objectMapper.writeValueAsString(candidate.getPatch());
            log.setAppliedPatchJson(patchJson);

            // 门控判断
            if ("CORE_PROFILE".equals(candidate.getType())) {
                // CoreProfile 门控：置信度 >= 0.5 才应用
                if (candidate.getConfidence() >= 0.5) {
                    applyCoreProfilePatch(userId, conversationId, candidate.getPatch(), 
                            candidate.getConfidence(), candidate.getReason(), log);
                } else {
                    log.setDecision("SKIPPED");
                    log.setReason("置信度不足: " + candidate.getConfidence());
                }
            } else if ("PERSONA".equals(candidate.getType())) {
                // PersonaRefine 门控：默认不自动应用
                log.setDecision("SKIPPED");
                log.setReason("Persona refine 默认不自动应用，需手动触发");
            }

            logRepository.save(log);

        } catch (Exception e) {
            log.setDecision("FAILED");
            log.setReason("处理失败: " + e.getMessage());
            logRepository.save(log);
            logger.warn("Failed to evaluate candidate: {}", e.getMessage(), e);
        }
    }

    /**
     * 应用 CoreProfile patch
     */
    @Transactional
    public void applyCoreProfilePatch(String userId, String conversationId, Map<String, Object> patch,
                                     Double confidence, String reason, MemoryUpdateLog log) {
        try {
            // 获取最新的摘要
            var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);
            if (summaryOpt.isEmpty()) {
                log.setDecision("FAILED");
                log.setReason("Summary not found");
                return;
            }

            ConversationSummary summary = summaryOpt.get();

            // 1. 获取 current_core_profile
            Map<String, Object> currentCoreProfileMap = null;
            try {
                var coreProfileOpt = coreProfileRepository.findLatestByUserId(userId);
                if (coreProfileOpt.isPresent()) {
                    CoreProfile coreProfile = coreProfileOpt.get();
                    if (coreProfile.getProfileJson() != null && !coreProfile.getProfileJson().trim().isEmpty()) {
                        JsonNode coreProfileNode = objectMapper.readTree(coreProfile.getProfileJson());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> converted = objectMapper.convertValue(coreProfileNode, Map.class);
                        currentCoreProfileMap = converted;
                        logger.debug("Retrieved current_core_profile for userId={}", userId);
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to retrieve current_core_profile: {}", e.getMessage());
            }

            // 2. 获取 dialogue_snippets（获取会话中的所有消息）
            List<Map<String, Object>> dialogueSnippets = new ArrayList<>();
            try {
                List<Message> allMessages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtAsc(
                    userId, conversationId);
                
                for (Message msg : allMessages) {
                    Map<String, Object> snippet = new HashMap<>();
                    snippet.put("message_id", msg.getId());
                    snippet.put("timestamp", msg.getCreatedAt().toString());
                    snippet.put("role", msg.getRole());
                    if (msg.getPersonaId() != null && !msg.getPersonaId().trim().isEmpty()) {
                        snippet.put("persona_id", msg.getPersonaId());
                    }
                    snippet.put("content", msg.getContent());
                    dialogueSnippets.add(snippet);
                }
                logger.debug("Retrieved {} dialogue snippets for userId={}, conversationId={}", 
                    dialogueSnippets.size(), userId, conversationId);
            } catch (Exception e) {
                logger.warn("Failed to retrieve dialogue_snippets: {}", e.getMessage());
            }

            // 构建 Coze 请求（包含工作流所需的数据）
            Map<String, Object> command = new HashMap<>();
            command.put("mode", "UPDATE_CORE_PROFILE");
            command.put("operation", "profile_patch");
            command.put("schema_version", "1.0");
            command.put("user_id", userId);
            command.put("conversation_id", conversationId);
            command.put("profile_patch", patch);

            // 添加工作流所需的数据
            if (currentCoreProfileMap != null) {
                command.put("current_core_profile", currentCoreProfileMap);
            }
            if (!dialogueSnippets.isEmpty()) {
                command.put("dialogue_snippets", dialogueSnippets);
            }

            Map<String, Object> evidence = new HashMap<>();
            evidence.put("source", "conversation_summary");
            evidence.put("summary_id", summary.getId());
            evidence.put("summary_text", summary.getSummaryText());
            command.put("evidence", evidence);

            String commandJson = objectMapper.writeValueAsString(command);
            log.setRequestPayload(commandJson);

            // 调用 Coze
            String replyText;
            try {
                replyText = cozeClient.sendChat(userId, commandJson);
                log.setCozeRawOutput(replyText);
            } catch (CozeApiException e) {
                log.setDecision("FAILED");
                log.setReason("Coze API call failed: " + e.getMessage());
                log.setCozeRawOutput(e.getMessage());
                return;
            }

            // 解析 Coze 返回并更新 CoreProfile
            try {
                JsonNode replyJson = objectMapper.readTree(replyText);
                
                // 处理工作流返回格式：可能包含 output 字段
                JsonNode dataNode = replyJson;
                if (replyJson.has("output")) {
                    JsonNode outputNode = replyJson.get("output");
                    if (outputNode.isObject()) {
                        // output 是对象，直接使用
                        dataNode = outputNode;
                        logger.debug("Found 'output' field (object), using nested data from output");
                    } else if (outputNode.isTextual()) {
                        // output 是字符串（JSON 字符串），需要先解析
                        String outputJsonStr = outputNode.asText();
                        logger.debug("Found 'output' field (string), parsing JSON string, length: {}", outputJsonStr.length());
                        try {
                            dataNode = objectMapper.readTree(outputJsonStr);
                            logger.debug("Successfully parsed JSON from output string");
                        } catch (Exception e) {
                            logger.warn("Failed to parse JSON from output string: {}", e.getMessage());
                            // 如果解析失败，继续使用原始replyJson
                            dataNode = replyJson;
                        }
                    }
                }
                
                // 提取 changes_summary（用于日志记录）
                List<String> changesSummary = null;
                if (dataNode.has("changes_summary") && dataNode.get("changes_summary").isArray()) {
                    changesSummary = new ArrayList<>();
                    for (JsonNode change : dataNode.get("changes_summary")) {
                        if (change.isTextual()) {
                            changesSummary.add(change.asText());
                        }
                    }
                    logger.debug("Found changes_summary with {} items", changesSummary.size());
                }
                
                // 提取 confidence_score（用于日志记录）
                Double confidenceScore = null;
                if (dataNode.has("confidence_score")) {
                    JsonNode confidenceNode = dataNode.get("confidence_score");
                    if (confidenceNode.isNumber()) {
                        confidenceScore = confidenceNode.asDouble();
                        logger.debug("Found confidence_score: {}", confidenceScore);
                    }
                }
                
                // 提取更新后的 core_profile（支持多种格式）
                String updatedProfileJson = null;
                
                // 优先级1: updated_core_profile（新格式）
                if (dataNode.has("updated_core_profile")) {
                    JsonNode updatedProfileNode = dataNode.get("updated_core_profile");
                    if (updatedProfileNode.isObject()) {
                        updatedProfileJson = updatedProfileNode.toString();
                        logger.debug("Found updated_core_profile (object) in response");
                    } else if (updatedProfileNode.isTextual()) {
                        updatedProfileJson = updatedProfileNode.asText();
                        logger.debug("Found updated_core_profile (string) in response");
                    }
                }
                // 优先级2: profile_json
                else if (dataNode.has("profile_json")) {
                    JsonNode profileJsonNode = dataNode.get("profile_json");
                    if (profileJsonNode.isTextual()) {
                        updatedProfileJson = profileJsonNode.asText();
                    } else {
                        updatedProfileJson = profileJsonNode.toString();
                    }
                    logger.debug("Found profile_json in response");
                }
                // 优先级3: profile
                else if (dataNode.has("profile")) {
                    JsonNode profileNode = dataNode.get("profile");
                    if (profileNode.isObject()) {
                        updatedProfileJson = profileNode.toString();
                    } else if (profileNode.isTextual()) {
                        updatedProfileJson = profileNode.asText();
                    }
                    logger.debug("Found profile in response");
                }
                // 优先级4: core_profile
                else if (dataNode.has("core_profile")) {
                    JsonNode coreProfileNode = dataNode.get("core_profile");
                    if (coreProfileNode.isObject()) {
                        updatedProfileJson = coreProfileNode.toString();
                    } else if (coreProfileNode.isTextual()) {
                        updatedProfileJson = coreProfileNode.asText();
                    }
                    logger.debug("Found core_profile in response");
                }
                
                if (updatedProfileJson != null && !updatedProfileJson.trim().isEmpty()) {
                    // 更新或创建 CoreProfile
                    var profileOpt = coreProfileRepository.findLatestByUserId(userId);
                    CoreProfile profile = profileOpt.orElse(new CoreProfile(userId, "{}"));
                    
                    // 直接使用 Coze 返回的完整 profile（工作流已处理合并逻辑）
                    profile.setProfileJson(updatedProfileJson);
                    profile.setUpdatedAt(LocalDateTime.now());
                    coreProfileRepository.save(profile);

                    log.setDecision("APPLIED");
                    log.setAppliedPatchJson(objectMapper.writeValueAsString(patch));
                    
                    // 构建详细的 reason，包含变更摘要和置信度
                    StringBuilder reasonBuilder = new StringBuilder();
                    if (reason != null && !reason.trim().isEmpty()) {
                        reasonBuilder.append(reason);
                    }
                    if (changesSummary != null && !changesSummary.isEmpty()) {
                        if (reasonBuilder.length() > 0) {
                            reasonBuilder.append(" | ");
                        }
                        reasonBuilder.append("变更摘要: ").append(String.join("; ", changesSummary));
                    }
                    if (confidenceScore != null) {
                        if (reasonBuilder.length() > 0) {
                            reasonBuilder.append(" | ");
                        }
                        reasonBuilder.append("置信度: ").append(confidenceScore);
                    }
                    if (reasonBuilder.length() > 0) {
                        log.setReason(reasonBuilder.toString());
                    }
                    
                    logRepository.save(log);
                    logger.info("Successfully updated core_profile: userId={}, changes_count={}, confidence_score={}", 
                        userId, changesSummary != null ? changesSummary.size() : 0, confidenceScore);
                } else {
                    // 收集可用字段名用于错误信息
                    List<String> availableFields = new ArrayList<>();
                    dataNode.fieldNames().forEachRemaining(availableFields::add);
                    
                    log.setDecision("FAILED");
                    log.setReason("Coze response missing updated_core_profile/profile_json/profile/core_profile field. Available fields: " + 
                        String.join(", ", availableFields));
                    logRepository.save(log);
                    logger.warn("Failed to extract core_profile from response. Available fields: {}, Response structure: {}", 
                        availableFields, dataNode.toString());
                }
            } catch (Exception e) {
                log.setDecision("FAILED");
                log.setReason("Failed to parse Coze response: " + e.getMessage());
                logRepository.save(log);
                logger.error("Failed to parse Coze response for CoreProfile patch: userId={}", userId, e);
            }

        } catch (Exception e) {
            log.setDecision("FAILED");
            log.setReason("Exception: " + e.getMessage());
            logRepository.save(log);
            logger.error("Failed to apply CoreProfile patch", e);
        }
    }

    /**
     * 应用 PersonaRefine patch（手动触发）
     */
    @Transactional
    public void applyPersonaRefine(String userId, String conversationId, String personaId,
                                  Map<String, Object> patch, Double confidence, String reason,
                                  MemoryUpdateLog log) {
        try {
            // 获取最新的摘要
            var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);
            if (summaryOpt.isEmpty()) {
                log.setDecision("FAILED");
                log.setReason("Summary not found");
                return;
            }

            ConversationSummary summary = summaryOpt.get();

            // 1. 获取 core_profile
            Map<String, Object> coreProfileMap = null;
            try {
                var coreProfileOpt = coreProfileRepository.findLatestByUserId(userId);
                if (coreProfileOpt.isPresent()) {
                    CoreProfile coreProfile = coreProfileOpt.get();
                    if (coreProfile.getProfileJson() != null && !coreProfile.getProfileJson().trim().isEmpty()) {
                        JsonNode coreProfileNode = objectMapper.readTree(coreProfile.getProfileJson());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> converted = objectMapper.convertValue(coreProfileNode, Map.class);
                        coreProfileMap = converted;
                        logger.debug("Retrieved core_profile for userId={}", userId);
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to retrieve core_profile: {}", e.getMessage());
            }

            // 2. 获取 persona
            Map<String, Object> personaMap = null;
            try {
                var personaOpt = personaRepository.findByUserIdAndPersonaId(userId, personaId);
                if (personaOpt.isPresent()) {
                    Persona persona = personaOpt.get();
                    if (persona.getPersonaJson() != null && !persona.getPersonaJson().trim().isEmpty()) {
                        JsonNode personaNode = objectMapper.readTree(persona.getPersonaJson());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> converted = objectMapper.convertValue(personaNode, Map.class);
                        personaMap = converted;
                        logger.debug("Retrieved persona for userId={}, personaId={}", userId, personaId);
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to retrieve persona: {}", e.getMessage());
            }

            // 3. 获取 dialogue_snippets（筛选出与目标persona相关的消息）
            List<Map<String, Object>> dialogueSnippets = new ArrayList<>();
            try {
                List<Message> allMessages = messageRepository.findByUserIdAndConversationIdOrderByCreatedAtAsc(
                    userId, conversationId);
                
                for (Message msg : allMessages) {
                    // 包含用户消息和该persona的assistant消息
                    if ("user".equals(msg.getRole()) || 
                        (personaId.equals(msg.getPersonaId()) && "assistant".equals(msg.getRole()))) {
                        Map<String, Object> snippet = new HashMap<>();
                        snippet.put("message_id", msg.getId());
                        snippet.put("timestamp", msg.getCreatedAt().toString());
                        snippet.put("role", msg.getRole());
                        if (msg.getPersonaId() != null && !msg.getPersonaId().trim().isEmpty()) {
                            snippet.put("persona_id", msg.getPersonaId());
                        }
                        snippet.put("content", msg.getContent());
                        dialogueSnippets.add(snippet);
                    }
                }
                logger.debug("Retrieved {} dialogue snippets for userId={}, conversationId={}, personaId={}", 
                    dialogueSnippets.size(), userId, conversationId, personaId);
            } catch (Exception e) {
                logger.warn("Failed to retrieve dialogue_snippets: {}", e.getMessage());
            }

            // 构建 Coze 请求（包含工作流所需的数据）
            Map<String, Object> command = new HashMap<>();
            command.put("mode", "REFINE_SINGLE_PERSONA");
            command.put("operation", "persona_refine");
            command.put("schema_version", "1.0");
            command.put("user_id", userId);
            command.put("conversation_id", conversationId);
            command.put("target_persona_id", personaId);
            command.put("refine_patch", patch);

            // 添加工作流所需的数据
            if (coreProfileMap != null) {
                command.put("core_profile", coreProfileMap);
            }
            if (personaMap != null) {
                command.put("persona", personaMap);
            }
            if (!dialogueSnippets.isEmpty()) {
                command.put("dialogue_snippets", dialogueSnippets);
            }

            Map<String, Object> evidence = new HashMap<>();
            evidence.put("source", "conversation_summary");
            evidence.put("summary_id", summary.getId());
            evidence.put("summary_text", summary.getSummaryText());
            command.put("evidence", evidence);

            String commandJson = objectMapper.writeValueAsString(command);
            log.setRequestPayload(commandJson);

            // 调用 Coze
            String replyText;
            try {
                replyText = cozeClient.sendChat(userId, commandJson);
                log.setCozeRawOutput(replyText);
            } catch (CozeApiException e) {
                log.setDecision("FAILED");
                log.setReason("Coze API call failed: " + e.getMessage());
                log.setCozeRawOutput(e.getMessage());
                return;
            }

            // 解析 Coze 返回并更新 Persona
            try {
                JsonNode replyJson = objectMapper.readTree(replyText);
                
                // 处理工作流返回格式：可能包含 output 字段
                JsonNode dataNode = replyJson;
                if (replyJson.has("output")) {
                    JsonNode outputNode = replyJson.get("output");
                    if (outputNode.isObject()) {
                        // output 是对象，直接使用
                        dataNode = outputNode;
                        logger.debug("Found 'output' field (object), using nested data from output");
                    } else if (outputNode.isTextual()) {
                        // output 是字符串（JSON 字符串），需要先解析
                        String outputJsonStr = outputNode.asText();
                        logger.debug("Found 'output' field (string), parsing JSON string, length: {}", outputJsonStr.length());
                        try {
                            dataNode = objectMapper.readTree(outputJsonStr);
                            logger.debug("Successfully parsed JSON from output string");
                        } catch (Exception e) {
                            logger.warn("Failed to parse JSON from output string: {}", e.getMessage());
                            // 如果解析失败，继续使用原始replyJson
                            dataNode = replyJson;
                        }
                    }
                }
                
                // 提取 changes_summary（用于日志记录）
                List<String> changesSummary = null;
                if (dataNode.has("changes_summary") && dataNode.get("changes_summary").isArray()) {
                    changesSummary = new ArrayList<>();
                    for (JsonNode change : dataNode.get("changes_summary")) {
                        if (change.isTextual()) {
                            changesSummary.add(change.asText());
                        }
                    }
                    logger.debug("Found changes_summary with {} items", changesSummary.size());
                }
                
                // 从 dataNode 中提取精炼后的 persona（支持多种格式）
                String updatedPersonaJson = null;
                JsonNode personaNode = null;
                
                // 优先级1: updated_persona（新格式）
                if (dataNode.has("updated_persona")) {
                    personaNode = dataNode.get("updated_persona");
                    if (personaNode.isObject()) {
                        updatedPersonaJson = personaNode.toString();
                        logger.debug("Found updated_persona (object) in response");
                    } else if (personaNode.isTextual()) {
                        updatedPersonaJson = personaNode.asText();
                        logger.debug("Found updated_persona (string) in response");
                    }
                }
                // 优先级2: persona_json
                else if (dataNode.has("persona_json")) {
                    JsonNode personaJsonNode = dataNode.get("persona_json");
                    if (personaJsonNode.isTextual()) {
                        updatedPersonaJson = personaJsonNode.asText();
                    } else {
                        updatedPersonaJson = personaJsonNode.toString();
                    }
                    logger.debug("Found persona_json in response");
                }
                // 优先级3: refined_persona
                else if (dataNode.has("refined_persona")) {
                    JsonNode refinedPersonaNode = dataNode.get("refined_persona");
                    if (refinedPersonaNode.isTextual()) {
                        updatedPersonaJson = refinedPersonaNode.asText();
                    } else {
                        updatedPersonaJson = refinedPersonaNode.toString();
                    }
                    logger.debug("Found refined_persona in response");
                }
                // 优先级4: persona（直接返回 persona 对象）
                else if (dataNode.has("persona")) {
                    personaNode = dataNode.get("persona");
                    updatedPersonaJson = personaNode.toString();
                    logger.debug("Found persona object in response");
                }
                
                if (updatedPersonaJson != null && !updatedPersonaJson.trim().isEmpty()) {
                    // 验证 persona_id 是否匹配
                    boolean personaIdMatches = true;
                    if (personaNode != null && personaNode.has("persona_id")) {
                        String returnedPersonaId = personaNode.get("persona_id").asText();
                        if (!personaId.equals(returnedPersonaId)) {
                            logger.warn("Persona ID mismatch: expected={}, returned={}", personaId, returnedPersonaId);
                            personaIdMatches = false;
                        }
                    }
                    
                    if (personaIdMatches) {
                        // 更新 Persona
                        var personaOpt = personaRepository.findByUserIdAndPersonaId(userId, personaId);
                        if (personaOpt.isPresent()) {
                            Persona persona = personaOpt.get();
                            persona.setPersonaJson(updatedPersonaJson);
                            persona.setUpdatedAt(LocalDateTime.now());
                            personaRepository.save(persona);

                            log.setDecision("APPLIED");
                            log.setAppliedPatchJson(objectMapper.writeValueAsString(patch));
                            
                            // 如果有 changes_summary，添加到日志的 reason 中
                            if (changesSummary != null && !changesSummary.isEmpty()) {
                                String originalReason = log.getReason() != null ? log.getReason() : "";
                                String changesText = "变更摘要: " + String.join("; ", changesSummary);
                                log.setReason(originalReason + (originalReason.isEmpty() ? "" : " | ") + changesText);
                            }
                            
                            logRepository.save(log);
                            logger.info("Successfully updated persona: userId={}, personaId={}, changes_count={}", 
                                userId, personaId, changesSummary != null ? changesSummary.size() : 0);
                        } else {
                            log.setDecision("FAILED");
                            log.setReason("Persona not found: " + personaId);
                            logRepository.save(log);
                        }
                    } else {
                        log.setDecision("FAILED");
                        log.setReason("Persona ID mismatch: expected=" + personaId);
                        logRepository.save(log);
                    }
                } else {
                    // 收集可用字段名用于错误信息
                    List<String> availableFields = new ArrayList<>();
                    dataNode.fieldNames().forEachRemaining(availableFields::add);
                    
                    log.setDecision("FAILED");
                    log.setReason("Coze response missing updated_persona/persona_json/refined_persona/persona field. Available fields: " + 
                        String.join(", ", availableFields));
                    logRepository.save(log);
                    logger.warn("Failed to extract persona from response. Available fields: {}, Response structure: {}", 
                        availableFields, dataNode.toString());
                }
            } catch (Exception e) {
                log.setDecision("FAILED");
                log.setReason("Failed to parse Coze response: " + e.getMessage());
                logRepository.save(log);
                logger.error("Failed to parse Coze response for PersonaRefine: userId={}, personaId={}", userId, personaId, e);
            }

        } catch (Exception e) {
            log.setDecision("FAILED");
            log.setReason("Exception: " + e.getMessage());
            logRepository.save(log);
            logger.error("Failed to apply PersonaRefine patch", e);
        }
    }

    /**
     * 获取记忆更新日志
     */
    public List<MemoryUpdateLog> getLogs(String userId) {
        return logRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    /**
     * 获取记忆更新日志（按会话）
     */
    public List<MemoryUpdateLog> getLogs(String userId, String conversationId) {
        return logRepository.findByUserIdAndConversationIdOrderByCreatedAtDesc(userId, conversationId);
    }

    /**
     * 手动触发应用记忆更新
     */
    @Transactional
    public void manualApply(String userId, String conversationId, String updateType, String targetPersonaId) {
        try {
            // 获取最新的摘要
            var summaryOpt = summaryRepository.findByUserIdAndConversationId(userId, conversationId);
            if (summaryOpt.isEmpty()) {
                throw new IllegalArgumentException("Summary not found");
            }

            ConversationSummary summary = summaryOpt.get();

            // 生成候选 patch
            List<PatchCandidate> candidates = generatePatchCandidates(userId, conversationId, summary);

            // 找到匹配的候选
            PatchCandidate targetCandidate = null;
            if ("CORE_PROFILE".equals(updateType)) {
                targetCandidate = candidates.stream()
                        .filter(c -> "CORE_PROFILE".equals(c.getType()))
                        .findFirst()
                        .orElse(null);
            } else if ("PERSONA".equals(updateType)) {
                targetCandidate = candidates.stream()
                        .filter(c -> "PERSONA".equals(c.getType()) && targetPersonaId.equals(c.getTargetPersonaId()))
                        .findFirst()
                        .orElse(null);
            }

            if (targetCandidate == null) {
                // 如果没有候选，创建一个空的用于手动触发
                if ("CORE_PROFILE".equals(updateType)) {
                    Map<String, Object> patch = new HashMap<>();
                    patch.put("manual_trigger", true);
                    targetCandidate = new PatchCandidate("CORE_PROFILE", null, patch, 0.8, "Manual trigger");
                } else if ("PERSONA".equals(updateType)) {
                    Map<String, Object> patch = new HashMap<>();
                    patch.put("manual_trigger", true);
                    patch.put("refinement_reason", "Manual trigger for " + targetPersonaId);
                    targetCandidate = new PatchCandidate("PERSONA", targetPersonaId, patch, 0.8, "Manual trigger");
                }
            }

            if (targetCandidate != null) {
                // 创建日志
                MemoryUpdateLog log = new MemoryUpdateLog(userId, conversationId, "MANUAL", updateType);
                log.setSourceSummaryId(summary.getId());
                log.setTargetPersonaId(targetCandidate.getTargetPersonaId());
                log.setConfidence(targetCandidate.getConfidence());
                log.setReason("Manual trigger: " + targetCandidate.getReason());

                // 应用 patch
                if ("CORE_PROFILE".equals(updateType)) {
                    applyCoreProfilePatch(userId, conversationId, targetCandidate.getPatch(),
                            targetCandidate.getConfidence(), targetCandidate.getReason(), log);
                } else if ("PERSONA".equals(updateType)) {
                    applyPersonaRefine(userId, conversationId, targetPersonaId, targetCandidate.getPatch(),
                            targetCandidate.getConfidence(), targetCandidate.getReason(), log);
                }

                logRepository.save(log);
            }

        } catch (Exception e) {
            logger.error("Failed to manual apply evolution: userId={}, conversationId={}, updateType={}", 
                    userId, conversationId, updateType, e);
            throw e;
        }
    }

    /**
     * Patch 候选 DTO
     */
    public static class PatchCandidate {
        private final String type; // "CORE_PROFILE" / "PERSONA"
        private final String targetPersonaId; // optional
        private final Map<String, Object> patch;
        private final double confidence;
        private final String reason;

        public PatchCandidate(String type, String targetPersonaId, Map<String, Object> patch,
                             double confidence, String reason) {
            this.type = type;
            this.targetPersonaId = targetPersonaId;
            this.patch = patch;
            this.confidence = confidence;
            this.reason = reason;
        }

        public String getType() {
            return type;
        }

        public String getTargetPersonaId() {
            return targetPersonaId;
        }

        public Map<String, Object> getPatch() {
            return patch;
        }

        public double getConfidence() {
            return confidence;
        }

        public String getReason() {
            return reason;
        }
    }
}

