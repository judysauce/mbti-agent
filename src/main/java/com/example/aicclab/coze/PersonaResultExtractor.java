package com.example.aicclab.coze;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class PersonaResultExtractor {
    private static final Logger logger = LoggerFactory.getLogger(PersonaResultExtractor.class);
    private final ObjectMapper objectMapper;
    
    // Step 4.2: 16个MBTI类型（固定顺序）
    private static final List<String> MBTI_TYPES = Arrays.asList(
        "INTJ", "INTP", "ENTJ", "ENTP",
        "INFJ", "INFP", "ENFJ", "ENFP",
        "ISTJ", "ISFJ", "ESTJ", "ESFJ",
        "ISTP", "ISFP", "ESTP", "ESFP"
    );
    
    // 16个MBTI类型集合（用于快速查找）
    private static final Set<String> ALL_MBTI_SET = new HashSet<>(MBTI_TYPES);
    
    // MBTI正则模式（用于从字符串中提取）
    private static final Pattern MBTI_PATTERN = Pattern.compile("\\b([IE][NS][TF][PJ])\\b", Pattern.CASE_INSENSITIVE);

    public PersonaResultExtractor() {
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 从 Coze 返回的文本中提取 persona_list 和 core_profile
     * 新格式：{operation, schema_version, core_profile, persona_list}
     * 
     * @param replyText Coze 返回的完整文本
     * @return 提取结果，包含 operation, core_profile, persona_list（15条）
     */
    public PersonaExtractResult extract(String replyText) {
        return extract(replyText, null);
    }
    
    /**
     * 从 Coze 返回的文本中提取 persona_list 和 core_profile（支持指定 targetMbti）
     * 新格式：{operation, schema_version, core_profile, persona_list}
     * 
     * @param replyText Coze 返回的完整文本
     * @param targetMbti 目标MBTI类型（可选，用于在多个JSON对象中选择匹配的）
     * @return 提取结果，包含 operation, core_profile, persona_list（15条）
     */
    public PersonaExtractResult extract(String replyText, String targetMbti) {
        if (replyText == null || replyText.trim().isEmpty()) {
            throw new IllegalArgumentException("Reply text cannot be empty");
        }

        logger.info("=== PersonaResultExtractor: 开始解析，响应长度: {} ===", replyText.length());
        
        // 输出完整的原始响应（用于调试）
        logger.info("=== 完整原始响应（解析前）===");
        logger.info("{}", replyText);
        logger.info("=== 原始响应结束 ===");

        JsonNode rootNode = null;

        // 优先级 0 - 检查是否是工作流返回格式（data字段包含output字段）
        // 工作流返回格式：data = "{\"output\":\"{...}\"}"
        try {
            JsonNode dataNode = objectMapper.readTree(replyText);
            if (dataNode.has("output")) {
                // 直接包含output字段，说明已经是解析后的格式
                String outputStr = dataNode.get("output").asText();
                logger.info("检测到工作流返回格式（output字段），解析output JSON字符串，长度: {}", outputStr.length());
                try {
                    rootNode = objectMapper.readTree(outputStr);
                    logger.info("✓ 成功解析工作流output字段");
                } catch (Exception e) {
                    logger.warn("解析output字段失败: {}", e.getMessage());
                }
            } else if (dataNode.has("data")) {
                // 包含data字段，需要先解析data（是JSON字符串）
                String dataStr = dataNode.get("data").asText();
                logger.info("检测到工作流返回格式（data字段），解析data JSON字符串，长度: {}", dataStr.length());
                try {
                    JsonNode dataParsed = objectMapper.readTree(dataStr);
                    if (dataParsed.has("output")) {
                        String outputStr = dataParsed.get("output").asText();
                        logger.info("解析data中的output字段，长度: {}", outputStr.length());
                        rootNode = objectMapper.readTree(outputStr);
                        logger.info("✓ 成功解析工作流data.output字段");
                    }
                } catch (Exception e) {
                    logger.warn("解析data字段失败: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            // 不是工作流格式，继续使用原有逻辑
            logger.debug("不是工作流返回格式，使用原有解析逻辑: {}", e.getMessage());
        }

        // 提取优先级 1 - 尝试提取 JSON code block
        String jsonFromCodeBlock = extractJsonFromCodeBlock(replyText);
        if (jsonFromCodeBlock != null) {
            logger.debug("Extracted JSON from code block, length: {}", jsonFromCodeBlock.length());
            try {
                rootNode = objectMapper.readTree(jsonFromCodeBlock);
                logger.debug("Successfully parsed JSON from code block");
            } catch (Exception e) {
                logger.warn("Failed to parse JSON from code block: {}", e.getMessage());
                // 如果code block解析失败，尝试清理换行符
                if (e.getMessage() != null && e.getMessage().contains("CTRL-CHAR")) {
                    logger.info("Code block JSON has unescaped control character, attempting to clean");
                    String cleanedJson = cleanUnescapedNewlines(jsonFromCodeBlock);
                    if (cleanedJson != null && !cleanedJson.equals(jsonFromCodeBlock)) {
                        try {
                            rootNode = objectMapper.readTree(cleanedJson);
                            logger.info("Successfully parsed cleaned code block JSON");
                        } catch (Exception e2) {
                            logger.warn("Failed to parse cleaned code block JSON: {}", e2.getMessage());
                        }
                    }
                }
            }
        }

        // 提取优先级 2 - 提取所有完整的 JSON 对象，优先选择包含 operation="initialize" 的完整对象
        if (rootNode == null) {
            // 首先尝试提取所有完整的JSON对象
            List<String> allJsonObjects = extractAllCompleteJsonObjects(replyText);
            logger.info("从文本中提取到 {} 个完整的 JSON 对象", allJsonObjects.size());
            
            // 优先选择策略：
            // 1. 如果提供了 targetMbti，优先选择 persona_id 匹配的 JSON 对象
            // 2. 否则，优先选择包含 operation="initialize" 的完整对象
            // 3. 最后，使用最后一个完整的对象（流式输出中，最后一个通常是最完整的）
            String jsonFromText = null;
            
            // 策略1：如果提供了 targetMbti，优先选择匹配的 persona_id
            if (targetMbti != null && !targetMbti.isEmpty()) {
                String upperTargetMbti = targetMbti.toUpperCase().trim();
                for (String jsonObj : allJsonObjects) {
                    try {
                        JsonNode testNode = objectMapper.readTree(jsonObj);
                        // 检查是否是单个 persona 对象
                        if (testNode.has("persona_id")) {
                            String personaId = testNode.get("persona_id").asText().toUpperCase().trim();
                            if (personaId.equals(upperTargetMbti)) {
                                jsonFromText = jsonObj;
                                logger.info("找到 persona_id='{}' 匹配 targetMbti='{}' 的 JSON 对象，长度: {}", personaId, targetMbti, jsonFromText.length());
                                break;
                            }
                        }
                        // 检查是否是包含 persona_list 的对象
                        if (testNode.has("persona_list") && testNode.get("persona_list").isArray()) {
                            JsonNode personaList = testNode.get("persona_list");
                            for (JsonNode persona : personaList) {
                                if (persona.has("persona_id")) {
                                    String personaId = persona.get("persona_id").asText().toUpperCase().trim();
                                    if (personaId.equals(upperTargetMbti)) {
                                        jsonFromText = jsonObj;
                                        logger.info("找到包含 persona_id='{}' 匹配 targetMbti='{}' 的 JSON 对象，长度: {}", personaId, targetMbti, jsonFromText.length());
                                        break;
                                    }
                                }
                            }
            if (jsonFromText != null) {
                                break;
                            }
                        }
                    } catch (Exception e) {
                        // 忽略解析失败的对象
                        continue;
                    }
                }
            }
            
            // 策略2：如果没有找到匹配的，优先选择包含 operation="initialize" 的完整对象
            if (jsonFromText == null) {
                for (String jsonObj : allJsonObjects) {
                    try {
                        JsonNode testNode = objectMapper.readTree(jsonObj);
                        if (testNode.has("operation") && "initialize".equals(testNode.get("operation").asText())) {
                            jsonFromText = jsonObj;
                            logger.info("找到包含 operation='initialize' 的完整 JSON 对象，长度: {}", jsonFromText.length());
                            break;
                        }
                    } catch (Exception e) {
                        // 忽略解析失败的对象
                        continue;
                    }
                }
            }
            
            // 策略3：如果仍然没有找到，使用最后一个完整的对象（流式输出中，最后一个通常是最完整的）
            if (jsonFromText == null && !allJsonObjects.isEmpty()) {
                jsonFromText = allJsonObjects.get(allJsonObjects.size() - 1);
                logger.info("使用最后一个完整的 JSON 对象，长度: {}", jsonFromText.length());
            }
            
            // 如果仍然没有找到，回退到原来的方法
            if (jsonFromText == null) {
                logger.warn("未找到完整的 JSON 对象，回退到原来的提取方法");
                jsonFromText = extractLargestJsonFromText(replyText);
            }
            
            if (jsonFromText != null) {
                logger.info("从文本中提取 JSON，长度: {}", jsonFromText.length());
                
                logger.info("=== 提取的 JSON 片段（解析前）===");
                // 只输出前 500 个字符，避免日志过长
                if (jsonFromText.length() > 500) {
                    logger.info("{}... (总长度: {})", jsonFromText.substring(0, 500), jsonFromText.length());
                } else {
                    logger.info("{}", jsonFromText);
                }
                logger.info("=== 提取的 JSON 片段结束 ===");
                
                try {
                    rootNode = objectMapper.readTree(jsonFromText);
                    logger.info("✓ JSON 解析成功（直接解析）");
                } catch (Exception e) {
                    logger.warn("✗ JSON 直接解析失败: {}", e.getMessage());
                    String errorPos = e.getMessage();
                    if (errorPos != null && errorPos.contains("line:")) {
                        int lineIdx = errorPos.indexOf("line:");
                        logger.warn("错误位置: {}", errorPos.substring(lineIdx, Math.min(lineIdx + 50, errorPos.length())));
                    }
                    
                    // 如果错误是未转义的换行符，尝试修复
                    if (e.getMessage() != null && e.getMessage().contains("CTRL-CHAR")) {
                        logger.info("检测到未转义的控制字符，尝试修复 JSON");
                        String fixedJson = fixJsonWithRegex(jsonFromText);
                        if (fixedJson != null && !fixedJson.equals(jsonFromText)) {
                            logger.info("修复后的 JSON 长度: {} (原长度: {})", fixedJson.length(), jsonFromText.length());
                            try {
                                rootNode = objectMapper.readTree(fixedJson);
                                logger.info("✓ JSON 解析成功（正则修复后）");
                            } catch (Exception e2) {
                                logger.warn("✗ 正则修复后解析失败: {}", e2.getMessage());
                                // 如果正则修复失败，尝试清理换行符
                                logger.info("尝试清理换行符");
                                String cleanedJson = cleanUnescapedNewlines(jsonFromText);
                                if (cleanedJson != null && !cleanedJson.equals(jsonFromText)) {
                                    try {
                                        rootNode = objectMapper.readTree(cleanedJson);
                                        logger.info("✓ JSON 解析成功（清理换行符后）");
                                    } catch (Exception e3) {
                                        logger.warn("✗ 清理换行符后解析失败: {}", e3.getMessage());
                                    }
                                }
                            }
                        }
                    }
                    // 如果清理后仍然失败，尝试修复不完整的 JSON（补全缺失的括号和截断的字符串）
                    if (rootNode == null) {
                        logger.info("尝试修复不完整的 JSON");
                        String fixedJson = tryFixIncompleteJson(jsonFromText, e);
                        if (fixedJson != null && !fixedJson.equals(jsonFromText)) {
                            logger.info("修复后的 JSON 长度: {} (原长度: {})", fixedJson.length(), jsonFromText.length());
                            try {
                                rootNode = objectMapper.readTree(fixedJson);
                                logger.info("✓ JSON 解析成功（修复不完整 JSON 后）");
                            } catch (Exception e2) {
                                logger.warn("✗ 修复不完整 JSON 后解析失败: {}", e2.getMessage());
                                // 如果修复后仍然失败，尝试更激进的修复策略：截断到最后一个完整的persona
                                if (e2.getMessage() != null && (e2.getMessage().contains("Unexpected character") || 
                                    e2.getMessage().contains("was expecting"))) {
                                    logger.info("尝试截断到最后一个完整的persona对象");
                                    String truncatedJson = truncateToLastCompletePersona(jsonFromText);
                                    if (truncatedJson != null && !truncatedJson.equals(jsonFromText)) {
                                        try {
                                            rootNode = objectMapper.readTree(truncatedJson);
                                            logger.info("✓ JSON 解析成功（截断到最后一个完整persona后）");
                                        } catch (Exception e3) {
                                            logger.warn("✗ 截断后仍然解析失败: {}", e3.getMessage());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (rootNode == null) {
            throw new IllegalArgumentException("No valid JSON found in reply text");
        }

        // 记录根节点的字段（用于调试）
        List<String> rootFields = new ArrayList<>();
        rootNode.fieldNames().forEachRemaining(rootFields::add);
        logger.debug("Root node fields: {}", rootFields.isEmpty() ? "none" : String.join(", ", rootFields));
        
        // 检查是否有 output 或 result_json 字段（Coze 工作流可能将数据嵌套在这些字段中）
        JsonNode dataNode = rootNode;
        
        // 优先级 1: 检查 result_json 字段（Coze 可能返回 display_text 和 result_json）
        if (rootNode.has("result_json")) {
            JsonNode resultJsonNode = rootNode.get("result_json");
            if (resultJsonNode.isTextual()) {
                // result_json 是字符串（JSON 字符串），需要先解析
                String resultJsonStr = resultJsonNode.asText();
                logger.info("Found 'result_json' field (string), parsing JSON string, length: {}", resultJsonStr.length());
                try {
                    dataNode = objectMapper.readTree(resultJsonStr);
                    logger.info("Successfully parsed JSON from result_json string");
                } catch (Exception e) {
                    logger.error("Failed to parse JSON from result_json string: {}", e.getMessage());
                    throw new IllegalArgumentException("Failed to parse JSON from result_json field: " + e.getMessage(), e);
                }
            } else if (resultJsonNode.isObject()) {
                // result_json 是对象，直接使用
                dataNode = resultJsonNode;
                logger.info("Found 'result_json' field (object), using nested data from result_json");
            }
        }
        // 优先级 2: 检查 output 字段
        else if (rootNode.has("output")) {
            JsonNode outputNode = rootNode.get("output");
            if (outputNode.isObject()) {
                // output 是对象，直接使用
                dataNode = outputNode;
                logger.info("Found 'output' field (object), using nested data from output");
            } else if (outputNode.isTextual()) {
                // output 是字符串（JSON 字符串），需要先解析
                String outputJsonStr = outputNode.asText();
                logger.info("Found 'output' field (string), parsing JSON string, length: {}", outputJsonStr.length());
                try {
                    dataNode = objectMapper.readTree(outputJsonStr);
                    logger.info("Successfully parsed JSON from output string");
                } catch (Exception e) {
                    logger.error("Failed to parse JSON from output string: {}", e.getMessage());
                    throw new IllegalArgumentException("Failed to parse JSON from output field: " + e.getMessage(), e);
                }
            } else {
                logger.warn("Found 'output' field but it is neither object nor string, type: {}", outputNode.getNodeType());
            }
        } else {
            logger.debug("No 'output' or 'result_json' field found, using root node directly");
        }
        
        // 记录 dataNode 的字段（用于调试）
        List<String> dataFields = new ArrayList<>();
        dataNode.fieldNames().forEachRemaining(dataFields::add);
        logger.debug("Data node fields: {}", dataFields.isEmpty() ? "none" : String.join(", ", dataFields));

        // 提取 operation 和 schema_version
        String operation = dataNode.has("operation") ? dataNode.get("operation").asText() : null;
        String schemaVersion = dataNode.has("schema_version") ? dataNode.get("schema_version").asText() : null;
        
        logger.info("Extracted operation={}, schema_version={}", operation, schemaVersion);

        // 解析 core_profile（可能不存在，因为现在从前端传入）
        // 注意：在单次调用模式下，即使 core_profile 存在，也不应该用它来过滤 persona
        Map<String, Object> coreProfile = null;
        String coreMbti = null;
        try {
            coreProfile = parseCoreProfile(dataNode);
            coreMbti = (String) coreProfile.get("mbti");
            logger.info("Extracted core_profile.mbti={} from Coze response (may not be used)", coreMbti);
        } catch (Exception e) {
            logger.debug("core_profile not found in Coze response (this is OK for single-persona calls): {}", e.getMessage());
            // 单次调用模式下，core_profile 可能不存在，这是正常的
        }

        // 解析 persona_list 或 persona_card（工作流返回格式）
        // 注意：在单次调用模式下，即使 core_profile 存在，也不应该用它来过滤 persona
        // 因为单次调用时，我们已经明确知道要生成哪个 target_mbti，不应该因为 core_profile.mbti 而过滤掉
        // 所以这里传入 null，表示单次调用模式（不进行过滤）
        // 批量调用模式时，应该传入 coreMbti 进行过滤
        // 
        // 判断逻辑：
        // - 如果找到 persona_card（工作流格式），认为是单次调用模式，传入 null（不过滤）
        // - 如果 persona_list 只有1条，认为是单次调用模式，传入 null（不过滤）
        // - 如果 persona_list 有15条，认为是批量调用模式，传入 coreMbti（需要过滤）
        JsonNode personaListNode = null;
        JsonNode personaCardNode = null;
        
        // 优先级1：检查 persona_card 字段（工作流返回格式）
        if (dataNode.has("persona_card")) {
            personaCardNode = dataNode.get("persona_card");
            logger.info("Found 'persona_card' field (workflow format), treating as single persona");
        }
        
        // 优先级2：检查 persona_list 字段（原有格式）
        if (personaCardNode == null) {
            if (dataNode.has("persona_list")) {
                personaListNode = dataNode.get("persona_list");
            } else if (dataNode.has("personas")) {
                personaListNode = dataNode.get("personas");
            } else if (dataNode.has("personaList")) {
                personaListNode = dataNode.get("personaList");
            }
        }
        
        // 检查是否是单次调用模式
        boolean isSingleCallMode = false;
        if (personaCardNode != null) {
            // 工作流格式，肯定是单次调用
            isSingleCallMode = true;
            logger.debug("Detected single-call mode: persona_card field found (workflow format)");
        } else if (personaListNode == null || !personaListNode.isArray()) {
            // 检查 dataNode 是否包含 persona_id 和 mbti 字段（说明这是一个单个 persona 对象）
            if (dataNode.has("persona_id") && dataNode.has("mbti")) {
                isSingleCallMode = true;
                logger.debug("Detected single-call mode: dataNode is a single persona object");
            }
        } else if (personaListNode.isArray()) {
            // 如果 persona_list 只有1条，也认为是单次调用模式
            isSingleCallMode = personaListNode.size() == 1;
            logger.debug("Detected call mode: single={}, persona_list size={}", isSingleCallMode, personaListNode.size());
        }
        
        // 单次调用模式：传入 null（不进行过滤）
        // 批量调用模式：传入 coreMbti（需要过滤掉与 core_profile.mbti 相同的 persona）
        String filterMbti = isSingleCallMode ? null : coreMbti;
        
        // 如果有 persona_card，需要将其转换为 persona_list 格式以便统一处理
        List<PersonaCard> personaCards;
        if (personaCardNode != null) {
            // 工作流格式：直接解析 persona_card
            JsonNode tempDataNode = objectMapper.createObjectNode();
            ((com.fasterxml.jackson.databind.node.ObjectNode) tempDataNode).set("persona_list", 
                objectMapper.createArrayNode().add(personaCardNode));
            personaCards = parsePersonas(tempDataNode, filterMbti);
        } else {
            // 原有格式：解析 persona_list
            personaCards = parsePersonas(dataNode, filterMbti);
        }
        
        if (isSingleCallMode) {
            logger.info("Extracted {} personas from Coze reply (single-call mode, expected 1)", personaCards.size());
        } else {
            logger.info("Extracted {} personas from Coze reply (batch mode, expected 15)", personaCards.size());
        }
        
        // 转换为 JsonNode 列表（保持向后兼容）
        List<JsonNode> personas = personaCards.stream()
            .map(this::personaCardToJsonNode)
            .collect(Collectors.toList());

        return new PersonaExtractResult(operation, schemaVersion, coreProfile, personas);
    }
    
    /**
     * 解析 core_profile
     * 
     * @param rootNode JSON 根节点
     * @return core_profile Map，必须包含 mbti 字段
     * @throws IllegalArgumentException 如果 core_profile 不存在或 mbti 无效
     */
    private Map<String, Object> parseCoreProfile(JsonNode rootNode) {
        // 记录 rootNode 的所有字段（用于调试）
        List<String> fields = new ArrayList<>();
        rootNode.fieldNames().forEachRemaining(fields::add);
        logger.info("parseCoreProfile: rootNode 所有字段: {}", String.join(", ", fields));
        
        JsonNode coreProfileNode = null;
        
        // 优先级1: 查找 user_profile（根据用户提供的格式，Coze 返回的是 user_profile）
        if (rootNode.has("user_profile")) {
            coreProfileNode = rootNode.get("user_profile");
            logger.info("找到 'user_profile' 字段（根节点）");
        } else if (rootNode.has("userProfile")) {
            coreProfileNode = rootNode.get("userProfile");
            logger.info("找到 'userProfile' 字段（根节点）");
        }
        // 优先级2: 直接在根节点查找 core_profile（向后兼容）
        else if (rootNode.has("core_profile")) {
            coreProfileNode = rootNode.get("core_profile");
            logger.info("找到 'core_profile' 字段（根节点）");
        } else if (rootNode.has("coreProfile")) {
            coreProfileNode = rootNode.get("coreProfile");
            logger.info("找到 'coreProfile' 字段（根节点）");
        }
        // 优先级3: 在 parameters 下查找 core_profile（可能是 JSON 字符串）
        else if (rootNode.has("parameters")) {
            JsonNode parametersNode = rootNode.get("parameters");
            if (parametersNode.has("core_profile")) {
                JsonNode coreProfileField = parametersNode.get("core_profile");
                // 如果是字符串，尝试解析为 JSON
                if (coreProfileField.isTextual()) {
                    try {
                        String coreProfileStr = coreProfileField.asText();
                        logger.debug("Found 'core_profile' as string in parameters, parsing JSON: {}", coreProfileStr);
                        coreProfileNode = objectMapper.readTree(coreProfileStr);
                    } catch (Exception e) {
                        logger.warn("Failed to parse core_profile JSON string: {}", e.getMessage());
                    }
                } else if (coreProfileField.isObject()) {
                    coreProfileNode = coreProfileField;
                    logger.debug("Found 'core_profile' as object in parameters");
                }
            } else if (parametersNode.has("coreProfile")) {
                JsonNode coreProfileField = parametersNode.get("coreProfile");
                if (coreProfileField.isTextual()) {
                    try {
                        String coreProfileStr = coreProfileField.asText();
                        logger.debug("Found 'coreProfile' as string in parameters, parsing JSON: {}", coreProfileStr);
                        coreProfileNode = objectMapper.readTree(coreProfileStr);
                    } catch (Exception e) {
                        logger.warn("Failed to parse coreProfile JSON string: {}", e.getMessage());
                    }
                } else if (coreProfileField.isObject()) {
                    coreProfileNode = coreProfileField;
                    logger.debug("Found 'coreProfile' as object in parameters");
                }
            }
        }
        
        if (coreProfileNode == null || !coreProfileNode.isObject()) {
            String errorMsg = String.format(
                "core_profile not found or is not an object in the response. Available fields: %s",
                String.join(", ", fields)
            );
            logger.error(errorMsg);
            throw new IllegalArgumentException(errorMsg);
        }
        
        // 提取 mbti（必须字段）
        String mbti = null;
        if (coreProfileNode.has("mbti")) {
            mbti = coreProfileNode.get("mbti").asText().trim().toUpperCase();
        }
        
        if (mbti == null || mbti.isEmpty()) {
            throw new IllegalArgumentException("core_profile.mbti is required but not found");
        }
        
        // 校验 mbti 必须是16枚举之一
        if (!ALL_MBTI_SET.contains(mbti)) {
            throw new IllegalArgumentException(
                String.format("EXTRACT_FAILED: core_profile.mbti='%s' is not a valid MBTI type. Valid types: %s", 
                    mbti, String.join(", ", MBTI_TYPES)));
        }
        
        // 构建 core_profile Map（包含所有字段）
        Map<String, Object> coreProfile = new HashMap<>();
        coreProfile.put("mbti", mbti);
        
        // 提取其他字段（如果有）
        coreProfileNode.fields().forEachRemaining(entry -> {
            if (!entry.getValue().isNull()) {
                String key = entry.getKey();
                if (!key.equals("mbti")) { // mbti 已经单独处理
                    if (entry.getValue().isTextual()) {
                        coreProfile.put(key, entry.getValue().asText());
                    } else if (entry.getValue().isNumber()) {
                        if (entry.getValue().isInt()) {
                            coreProfile.put(key, entry.getValue().asInt());
                        } else if (entry.getValue().isLong()) {
                            coreProfile.put(key, entry.getValue().asLong());
                        } else {
                            coreProfile.put(key, entry.getValue().asDouble());
                        }
                    } else if (entry.getValue().isBoolean()) {
                        coreProfile.put(key, entry.getValue().asBoolean());
                    } else if (entry.getValue().isArray()) {
                        List<Object> list = new ArrayList<>();
                        entry.getValue().forEach(node -> {
                            if (node.isTextual()) {
                                list.add(node.asText());
                            }
                        });
                        coreProfile.put(key, list);
                    } else if (entry.getValue().isObject()) {
                        coreProfile.put(key, entry.getValue().toString());
                    }
                }
            }
        });
        
        logger.info("Parsed core_profile with {} fields, mbti={}", coreProfile.size(), mbti);
        return coreProfile;
    }
    
    /**
     * 解析 persona_list
     * 
     * @param rootNode JSON 根节点
     * @param coreMbti core_profile.mbti（用于过滤，如果为null则不过滤）
     * @return PersonaCard 列表（单次调用返回1条，批量调用返回15条）
     * @throws IllegalArgumentException 如果 persona_list 不存在、不是数组
     */
    private List<PersonaCard> parsePersonas(JsonNode rootNode, String coreMbti) {
        // 提取 persona_list
        JsonNode personaListNode = null;
        
        // 优先级1: 直接在根节点查找
        if (rootNode.has("persona_list")) {
            personaListNode = rootNode.get("persona_list");
            logger.debug("Found 'persona_list' at root level");
        } else if (rootNode.has("personas")) {
            personaListNode = rootNode.get("personas");
            logger.debug("Found 'personas' at root level");
        } else if (rootNode.has("personaList")) {
            personaListNode = rootNode.get("personaList");
            logger.debug("Found 'personaList' at root level");
        }
        // 优先级2: 在 parameters 下查找（可能是 JSON 字符串）
        else if (rootNode.has("parameters")) {
            JsonNode parametersNode = rootNode.get("parameters");
            if (parametersNode.has("persona_list")) {
                JsonNode personaListField = parametersNode.get("persona_list");
                if (personaListField.isTextual()) {
                    try {
                        String personaListStr = personaListField.asText();
                        logger.debug("Found 'persona_list' as string in parameters, parsing JSON");
                        personaListNode = objectMapper.readTree(personaListStr);
                    } catch (Exception e) {
                        logger.warn("Failed to parse persona_list JSON string: {}", e.getMessage());
                    }
                } else if (personaListField.isArray()) {
                    personaListNode = personaListField;
                    logger.debug("Found 'persona_list' as array in parameters");
                }
            } else if (parametersNode.has("personas")) {
                JsonNode personasField = parametersNode.get("personas");
                if (personasField.isTextual()) {
                    try {
                        String personasStr = personasField.asText();
                        logger.debug("Found 'personas' as string in parameters, parsing JSON");
                        personaListNode = objectMapper.readTree(personasStr);
                    } catch (Exception e) {
                        logger.warn("Failed to parse personas JSON string: {}", e.getMessage());
                    }
                } else if (personasField.isArray()) {
                    personaListNode = personasField;
                    logger.debug("Found 'personas' as array in parameters");
                }
            } else if (parametersNode.has("personaList")) {
                JsonNode personaListField = parametersNode.get("personaList");
                if (personaListField.isTextual()) {
                    try {
                        String personaListStr = personaListField.asText();
                        logger.debug("Found 'personaList' as string in parameters, parsing JSON");
                        personaListNode = objectMapper.readTree(personaListStr);
                    } catch (Exception e) {
                        logger.warn("Failed to parse personaList JSON string: {}", e.getMessage());
                    }
                } else if (personaListField.isArray()) {
                    personaListNode = personaListField;
                    logger.debug("Found 'personaList' as array in parameters");
                }
            }
        }

        // 如果找不到 persona_list 数组，检查 rootNode 本身是否就是一个 persona 对象（单次调用模式）
        if (personaListNode == null || !personaListNode.isArray()) {
            // 检查 rootNode 是否包含 persona_id 和 mbti 字段（说明这是一个单个 persona 对象）
            if (rootNode.has("persona_id") && rootNode.has("mbti")) {
                logger.info("No persona_list found, but rootNode appears to be a single persona object (single-call mode)");
                // 将 rootNode 本身作为单个 persona 处理
                List<PersonaCard> personaCards = new ArrayList<>();
                PersonaCard card = parsePersonaCardNew(rootNode);
                if (card != null && card.getPersonaId() != null) {
                    String personaId = card.getPersonaId();
                    
                    // 单次调用模式：不进行过滤（因为我们已经明确知道要生成哪个 target_mbti）
                    // 注意：这里 coreMbti 应该为 null（由调用方传入），所以不会过滤
                    if (coreMbti != null && !coreMbti.isEmpty() && personaId.equals(coreMbti)) {
                        logger.info("Filtered out persona with persona_id={} (matches core_profile.mbti)", personaId);
                        return personaCards; // 返回空列表
                    }
                    
                    personaCards.add(card);
                    logger.info("Parsed single persona: persona_id={}, mbti={}", personaId, card.getMbti());
                }
                return personaCards;
            }
            
            // 记录所有可用字段以便调试
            List<String> allFields = new ArrayList<>();
            rootNode.fieldNames().forEachRemaining(allFields::add);
            String errorMsg = String.format(
                "persona_list not found or is not an array in the response. Available fields: %s",
                String.join(", ", allFields)
            );
            logger.error(errorMsg);
            throw new IllegalArgumentException(errorMsg);
        }

        // 解析所有 persona 节点
        List<PersonaCard> personaCards = new ArrayList<>();
        Set<String> foundMbtiTypes = new HashSet<>();
        
        for (JsonNode personaNode : personaListNode) {
            PersonaCard card = parsePersonaCardNew(personaNode);
            if (card != null && card.getPersonaId() != null) {
                String personaId = card.getPersonaId();
                
                // 如果提供了 coreMbti，过滤掉 core_profile.mbti（本体MBTI不作为分身）
                if (coreMbti != null && !coreMbti.isEmpty() && personaId.equals(coreMbti)) {
                    logger.info("Filtered out persona with persona_id={} (matches core_profile.mbti)", personaId);
                    continue;
                }
                
                // 检查是否重复
                if (foundMbtiTypes.contains(personaId)) {
                    logger.warn("Duplicate persona_id detected: {}, skipping duplicate", personaId);
                    continue;
                }
                
                personaCards.add(card);
                foundMbtiTypes.add(personaId);
                logger.debug("Successfully parsed persona: personaId={}, mbti={}", 
                           card.getPersonaId(), card.getMbti());
            } else {
                logger.warn("Failed to parse persona node, skipping: {}", personaNode);
            }
        }
        
        // 校验：单次调用应该返回1条，批量调用应该返回15条
        // 如果 coreMbti 为 null，说明是单次调用，期望1条
        if (coreMbti == null || coreMbti.isEmpty()) {
            // 单次调用模式：期望1条
            if (personaCards.isEmpty()) {
                throw new IllegalArgumentException("EXTRACT_FAILED: persona_list is empty");
            }
            if (personaCards.size() > 1) {
                logger.warn("WARNING: Expected 1 persona in single-call mode, but got {}. Using the first one.", personaCards.size());
            }
        } else {
            // 批量调用模式：期望15条（16个MBTI - 1个coreMbti）
            Set<String> expectedShadowMbti = new HashSet<>(ALL_MBTI_SET);
            expectedShadowMbti.remove(coreMbti);
            
            if (personaCards.size() < 14) {
                Set<String> missingMbti = new HashSet<>(expectedShadowMbti);
                missingMbti.removeAll(foundMbtiTypes);
                
                String errorMsg = String.format(
                    "EXTRACT_FAILED: Expected at least 14 personas (16 MBTI types minus core_profile.mbti='%s'), but got %d. " +
                    "Missing MBTI types: %s. Found MBTI types: %s",
                    coreMbti, personaCards.size(), 
                    missingMbti.isEmpty() ? "none" : String.join(", ", missingMbti),
                    foundMbtiTypes.isEmpty() ? "none" : String.join(", ", foundMbtiTypes)
                );
                
                logger.error(errorMsg);
                throw new IllegalArgumentException(errorMsg);
            } else if (personaCards.size() < 15) {
                Set<String> missingMbti = new HashSet<>(expectedShadowMbti);
                missingMbti.removeAll(foundMbtiTypes);
                
                String warningMsg = String.format(
                    "WARNING: Expected 15 personas (16 MBTI types minus core_profile.mbti='%s'), but got %d. " +
                    "Missing MBTI types: %s. Found MBTI types: %s. " +
                    "Proceeding with available personas. Please check Coze workflow to ensure all 15 personas are generated.",
                    coreMbti, personaCards.size(), 
                    missingMbti.isEmpty() ? "none" : String.join(", ", missingMbti),
                    foundMbtiTypes.isEmpty() ? "none" : String.join(", ", foundMbtiTypes)
                );
                
                logger.warn(warningMsg);
            } else if (personaCards.size() > 15) {
                logger.warn("WARNING: Got {} personas, expected 15. Some personas may be duplicates or invalid.", personaCards.size());
            }
        }
        
        logger.info("Successfully parsed {} personas (15 expected, core_profile.mbti={} filtered out)", 
                   personaCards.size(), coreMbti);
        
        return personaCards;
    }
    
    /**
     * 解析单个 persona 节点（新格式）
     * 提取所有字段：persona_id, mbti, traits, communication_style, values, conversation_rules,
     * role_title, identity, one_line_tagline, signature_habits, strengths, blind_spots, triggers, topics
     * 
     * @param node persona 节点
     * @return PersonaCard，如果解析失败返回 null
     */
    private PersonaCard parsePersonaCardNew(JsonNode node) {
        PersonaCard card = new PersonaCard();
        
        // 1. 提取 persona_id（必须字段）
        String personaId = null;
        if (node.has("persona_id")) {
            personaId = node.get("persona_id").asText().trim().toUpperCase();
        } else if (node.has("personaId")) {
            personaId = node.get("personaId").asText().trim().toUpperCase();
        }
        
        if (personaId == null || personaId.isEmpty()) {
            logger.warn("persona_id not found in persona node: {}", node);
            return null;
        }
        
        // 2. 校验 persona_id 必须是16枚举之一
        if (!ALL_MBTI_SET.contains(personaId)) {
            logger.warn("Invalid persona_id: {} (not in MBTI enum), skipping", personaId);
            return null;
        }
        
        card.setPersonaId(personaId);
        
        // 3. 提取 mbti（必须等于 persona_id）
        String mbti = null;
        if (node.has("mbti")) {
            mbti = node.get("mbti").asText().trim().toUpperCase();
        }
        
        if (mbti == null || mbti.isEmpty()) {
            mbti = personaId; // 如果 mbti 缺失，使用 persona_id
        }
        
        // 校验：persona_id == mbti
        if (!personaId.equals(mbti)) {
            logger.warn("persona_id ({}) != mbti ({}), using persona_id as mbti", personaId, mbti);
            mbti = personaId;
        }
        
        card.setMbti(mbti);
        
        // 4. 提取 traits（数组）
        if (node.has("traits") && node.get("traits").isArray()) {
            List<String> traits = new ArrayList<>();
            for (JsonNode traitNode : node.get("traits")) {
                if (traitNode.isTextual()) {
                    traits.add(traitNode.asText().trim());
                }
            }
            card.setTraits(traits.isEmpty() ? null : traits);
        }
        
        // 5. 提取 communication_style（字符串）
        if (node.has("communication_style")) {
            String style = node.get("communication_style").asText().trim();
            if (!style.isEmpty()) {
                card.setCommunicationStyle(style);
            }
        } else if (node.has("communicationStyle")) {
            String style = node.get("communicationStyle").asText().trim();
            if (!style.isEmpty()) {
                card.setCommunicationStyle(style);
            }
        }
        
        // 6. 提取 values（数组，可选）
        if (node.has("values") && node.get("values").isArray()) {
            List<String> values = new ArrayList<>();
            for (JsonNode valueNode : node.get("values")) {
                if (valueNode.isTextual()) {
                    values.add(valueNode.asText().trim());
                }
            }
            card.setValues(values.isEmpty() ? null : values);
        }
        
        // 7. 提取 conversation_rules（数组，可选）
        if (node.has("conversation_rules") && node.get("conversation_rules").isArray()) {
            List<String> rules = new ArrayList<>();
            for (JsonNode ruleNode : node.get("conversation_rules")) {
                if (ruleNode.isTextual()) {
                    String rule = ruleNode.asText().trim();
                    if (!rule.isEmpty()) {
                        rules.add(rule);
                    }
                }
            }
            card.setConversationRules(rules.isEmpty() ? null : rules);
        } else if (node.has("conversationRules") && node.get("conversationRules").isArray()) {
            List<String> rules = new ArrayList<>();
            for (JsonNode ruleNode : node.get("conversationRules")) {
                if (ruleNode.isTextual()) {
                    String rule = ruleNode.asText().trim();
                    if (!rule.isEmpty()) {
                        rules.add(rule);
                    }
                }
            }
            card.setConversationRules(rules.isEmpty() ? null : rules);
        }
        
        // 8. 提取 role_title（字符串，可选）
        if (node.has("role_title")) {
            String roleTitle = node.get("role_title").asText().trim();
            if (!roleTitle.isEmpty()) {
                card.setRoleTitle(roleTitle);
            }
        } else if (node.has("roleTitle")) {
            String roleTitle = node.get("roleTitle").asText().trim();
            if (!roleTitle.isEmpty()) {
                card.setRoleTitle(roleTitle);
            }
        }
        
        // 9. 提取 identity（字符串，可选）
        if (node.has("identity")) {
            String identity = node.get("identity").asText().trim();
            if (!identity.isEmpty()) {
                card.setIdentity(identity);
            }
        }
        
        // 10. 提取 one_line_tagline（字符串，可选）
        if (node.has("one_line_tagline")) {
            String tagline = node.get("one_line_tagline").asText().trim();
            if (!tagline.isEmpty()) {
                card.setOneLineTagline(tagline);
            }
        } else if (node.has("oneLineTagline")) {
            String tagline = node.get("oneLineTagline").asText().trim();
            if (!tagline.isEmpty()) {
                card.setOneLineTagline(tagline);
            }
        }
        
        // 11. 提取 signature_habits（数组，可选）
        if (node.has("signature_habits") && node.get("signature_habits").isArray()) {
            List<String> habits = new ArrayList<>();
            for (JsonNode habitNode : node.get("signature_habits")) {
                if (habitNode.isTextual()) {
                    habits.add(habitNode.asText().trim());
                }
            }
            card.setSignatureHabits(habits.isEmpty() ? null : habits);
        } else if (node.has("signatureHabits") && node.get("signatureHabits").isArray()) {
            List<String> habits = new ArrayList<>();
            for (JsonNode habitNode : node.get("signatureHabits")) {
                if (habitNode.isTextual()) {
                    habits.add(habitNode.asText().trim());
            }
            }
            card.setSignatureHabits(habits.isEmpty() ? null : habits);
        }
        
        // 12. 提取 strengths（数组，可选）
        if (node.has("strengths") && node.get("strengths").isArray()) {
            List<String> strengths = new ArrayList<>();
            for (JsonNode strengthNode : node.get("strengths")) {
                if (strengthNode.isTextual()) {
                    strengths.add(strengthNode.asText().trim());
                }
            }
            card.setStrengths(strengths.isEmpty() ? null : strengths);
        }
        
        // 13. 提取 blind_spots（数组，可选）
        if (node.has("blind_spots") && node.get("blind_spots").isArray()) {
            List<String> blindSpots = new ArrayList<>();
            for (JsonNode blindSpotNode : node.get("blind_spots")) {
                if (blindSpotNode.isTextual()) {
                    blindSpots.add(blindSpotNode.asText().trim());
                }
            }
            card.setBlindSpots(blindSpots.isEmpty() ? null : blindSpots);
        } else if (node.has("blindSpots") && node.get("blindSpots").isArray()) {
            List<String> blindSpots = new ArrayList<>();
            for (JsonNode blindSpotNode : node.get("blindSpots")) {
                if (blindSpotNode.isTextual()) {
                    blindSpots.add(blindSpotNode.asText().trim());
                }
            }
            card.setBlindSpots(blindSpots.isEmpty() ? null : blindSpots);
        }
        
        // 14. 提取 triggers（数组，可选）
        if (node.has("triggers") && node.get("triggers").isArray()) {
            List<String> triggers = new ArrayList<>();
            for (JsonNode triggerNode : node.get("triggers")) {
                if (triggerNode.isTextual()) {
                    triggers.add(triggerNode.asText().trim());
                }
            }
            card.setTriggers(triggers.isEmpty() ? null : triggers);
        }
        
        // 15. 提取 topics（数组，可选）
        if (node.has("topics") && node.get("topics").isArray()) {
            List<String> topics = new ArrayList<>();
            for (JsonNode topicNode : node.get("topics")) {
                if (topicNode.isTextual()) {
                    topics.add(topicNode.asText().trim());
                }
            }
            card.setTopics(topics.isEmpty() ? null : topics);
        }
        
        // 设置 displayName（优先使用 identity，然后 role_title，最后 persona_id）
        if (card.getIdentity() != null && !card.getIdentity().isEmpty()) {
            card.setDisplayName(card.getIdentity());
        } else if (card.getRoleTitle() != null && !card.getRoleTitle().isEmpty()) {
            card.setDisplayName(card.getRoleTitle());
        } else {
            card.setDisplayName(personaId);
        }
        
        // 设置 tagline（优先使用 one_line_tagline）
        if (card.getOneLineTagline() != null && !card.getOneLineTagline().isEmpty()) {
            card.setTagline(card.getOneLineTagline());
        }
        
        return card;
    }
    
    /**
     * Step 4.2: 解析单个 persona 节点，支持多种字段别名
     */
    private PersonaCard parsePersonaCard(JsonNode node) {
        PersonaCard card = new PersonaCard();
        
        // 1. 提取 personaId（MBTI）
        String personaId = extractPersonaId(node);
        if (personaId == null || !MBTI_TYPES.contains(personaId.toUpperCase())) {
            // 尝试从 id 或 identity 中提取
            personaId = extractMbtiFromText(node);
            if (personaId == null || !MBTI_TYPES.contains(personaId.toUpperCase())) {
                logger.warn("Cannot extract valid MBTI from persona node: {}", node);
                return null; // 返回 null，后续会兜底分配
            }
        }
        card.setPersonaId(personaId.toUpperCase());
        
        // 2. 提取 displayName
        card.setDisplayName(extractField(node, "displayName", "display_name", "identity", "name"));
        
        // 3. 提取 tagline
        card.setTagline(extractField(node, "tagline", "description", "desc"));
        
        // 4. 提取 traits
        card.setTraits(extractTraits(node));
        
        // 5. 提取 communicationStyle
        card.setCommunicationStyle(extractField(node, "communicationStyle", "communication_style", "style"));
        
        // 6. 提取 topics
        card.setTopics(extractTopics(node));
        
        return card;
    }
    
    /**
     * Step 4.2: 提取 personaId（优先 mbti/persona_id，否则从 id 中提取）
     */
    private String extractPersonaId(JsonNode node) {
        // 优先级：mbti > persona_id > personaId > id
        if (node.has("mbti")) {
            String mbti = node.get("mbti").asText().trim().toUpperCase();
            if (MBTI_TYPES.contains(mbti)) {
                return mbti;
            }
        }
        if (node.has("persona_id")) {
            String pid = node.get("persona_id").asText().trim().toUpperCase();
            if (MBTI_TYPES.contains(pid)) {
                return pid;
            }
        }
        if (node.has("personaId")) {
            String pid = node.get("personaId").asText().trim().toUpperCase();
            if (MBTI_TYPES.contains(pid)) {
                return pid;
            }
        }
        if (node.has("id")) {
            String id = node.get("id").asText().trim();
            // 尝试从 id 中提取 MBTI（例如 "ENTP-xxx"）
            Matcher matcher = MBTI_PATTERN.matcher(id);
            if (matcher.find()) {
                String mbti = matcher.group(1).toUpperCase();
                if (MBTI_TYPES.contains(mbti)) {
                    return mbti;
                }
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 从文本字段（identity/id）中提取 MBTI
     */
    private String extractMbtiFromText(JsonNode node) {
        // 检查 identity 字段
        if (node.has("identity")) {
            String identity = node.get("identity").asText();
            Matcher matcher = MBTI_PATTERN.matcher(identity);
            if (matcher.find()) {
                String mbti = matcher.group(1).toUpperCase();
                if (MBTI_TYPES.contains(mbti)) {
                    return mbti;
                }
            }
        }
        // 检查 id 字段
        if (node.has("id")) {
            String id = node.get("id").asText();
            Matcher matcher = MBTI_PATTERN.matcher(id);
            if (matcher.find()) {
                String mbti = matcher.group(1).toUpperCase();
                if (MBTI_TYPES.contains(mbti)) {
                    return mbti;
                }
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 提取字段（支持多个别名）
     */
    private String extractField(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
            if (node.has(fieldName) && !node.get(fieldName).isNull()) {
                String value = node.get(fieldName).asText().trim();
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 提取 traits（支持数组或字符串）
     */
    private List<String> extractTraits(JsonNode node) {
        if (node.has("traits") && node.get("traits").isArray()) {
            List<String> traits = new ArrayList<>();
            for (JsonNode traitNode : node.get("traits")) {
                if (traitNode.isTextual()) {
                    traits.add(traitNode.asText().trim());
                }
            }
            return traits.isEmpty() ? null : traits;
        }
        if (node.has("trait")) {
            String traitStr = node.get("trait").asText().trim();
            if (!traitStr.isEmpty()) {
                // 分割字符串（支持 "、/," 分隔符）
                String[] parts = traitStr.split("[、/,]");
                List<String> traits = Arrays.stream(parts)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toList());
                return traits.isEmpty() ? null : traits;
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 提取 topics（支持数组或字符串）
     */
    private List<String> extractTopics(JsonNode node) {
        if (node.has("topics") && node.get("topics").isArray()) {
            List<String> topics = new ArrayList<>();
            for (JsonNode topicNode : node.get("topics")) {
                if (topicNode.isTextual()) {
                    topics.add(topicNode.asText().trim());
                }
            }
            return topics.isEmpty() ? null : topics;
        }
        if (node.has("topics") && node.get("topics").isTextual()) {
            String topicsStr = node.get("topics").asText().trim();
            if (!topicsStr.isEmpty()) {
                // 分割字符串（支持 "/、," 分隔符）
                String[] parts = topicsStr.split("[/、,]");
                List<String> topics = Arrays.stream(parts)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toList());
                return topics.isEmpty() ? null : topics;
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 创建兜底 PersonaCard
     */
    private PersonaCard createFallbackPersonaCard(String mbti) {
        PersonaCard card = new PersonaCard();
        card.setPersonaId(mbti);
        card.setDisplayName(mbti);
        card.setTagline("风格待完善");
        card.setTraits(null);
        card.setCommunicationStyle(null);
        card.setTopics(null);
        return card;
    }
    
    /**
     * 将 PersonaCard 转换为 JsonNode（包含所有字段）
     */
    private JsonNode personaCardToJsonNode(PersonaCard card) {
        Map<String, Object> map = new HashMap<>();
        map.put("personaId", card.getPersonaId());
        map.put("mbti", card.getMbti() != null ? card.getMbti() : card.getPersonaId());
        if (card.getDisplayName() != null) {
            map.put("displayName", card.getDisplayName());
        }
        if (card.getTagline() != null) {
            map.put("tagline", card.getTagline());
        }
        if (card.getTraits() != null) {
            map.put("traits", card.getTraits());
        }
        if (card.getCommunicationStyle() != null) {
            map.put("communicationStyle", card.getCommunicationStyle());
        }
        if (card.getValues() != null) {
            map.put("values", card.getValues());
        }
        if (card.getConversationRules() != null) {
            map.put("conversationRules", card.getConversationRules());
        }
        if (card.getRoleTitle() != null) {
            map.put("roleTitle", card.getRoleTitle());
        }
        if (card.getIdentity() != null) {
            map.put("identity", card.getIdentity());
        }
        if (card.getOneLineTagline() != null) {
            map.put("oneLineTagline", card.getOneLineTagline());
        }
        if (card.getSignatureHabits() != null) {
            map.put("signatureHabits", card.getSignatureHabits());
        }
        if (card.getStrengths() != null) {
            map.put("strengths", card.getStrengths());
        }
        if (card.getBlindSpots() != null) {
            map.put("blindSpots", card.getBlindSpots());
        }
        if (card.getTriggers() != null) {
            map.put("triggers", card.getTriggers());
        }
        if (card.getTopics() != null) {
            map.put("topics", card.getTopics());
        }
        return objectMapper.valueToTree(map);
    }

    /**
     * 从 markdown code block 中提取 JSON
     */
    private String extractJsonFromCodeBlock(String text) {
        // 匹配 ```json ... ``` 或 ``` ... ```
        Pattern pattern = Pattern.compile("```(?:json)?\\s*\\n([\\s\\S]*?)\\n```", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(text);
        
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        
        return null;
    }

    /**
     * 提取所有完整的 JSON 对象
     * 用于处理流式输出中可能包含多个JSON对象的情况（中间状态和最终状态）
     */
    private List<String> extractAllCompleteJsonObjects(String text) {
        List<String> jsonObjects = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return jsonObjects;
        }
        
        int startPos = 0;
        while (startPos < text.length()) {
            int bracePos = text.indexOf('{', startPos);
            if (bracePos == -1) {
                break;
            }
            
            // 尝试从这个位置提取完整的JSON对象
            int braceCount = 0;
            boolean inString = false;
            boolean escaped = false;
            int endPos = -1;
            
            for (int i = bracePos; i < text.length(); i++) {
                char c = text.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (c == '\\') {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    inString = !inString;
                    continue;
                }
                if (!inString) {
                    if (c == '{') {
                        braceCount++;
                    } else if (c == '}') {
                        braceCount--;
                        if (braceCount == 0) {
                            endPos = i;
                            break;
                        }
                    }
                }
            }
            
            if (endPos > bracePos) {
                String jsonCandidate = text.substring(bracePos, endPos + 1);
                // 验证是否是有效的JSON
                try {
                    objectMapper.readTree(jsonCandidate);
                    jsonObjects.add(jsonCandidate);
                    logger.debug("找到完整的 JSON 对象，位置: {} - {}, 长度: {}", bracePos, endPos, jsonCandidate.length());
                } catch (Exception e) {
                    // 不是有效的JSON，忽略
                    logger.trace("位置 {} - {} 的JSON对象解析失败: {}", bracePos, endPos, e.getMessage());
                }
                startPos = endPos + 1;
            } else {
                // 没有找到完整的对象，跳过这个位置
                startPos = bracePos + 1;
            }
        }
        
        return jsonObjects;
    }
    
    /**
     * 提取第一个完整的 JSON 对象（向后兼容方法）
     * 改进：使用括号匹配算法，正确处理字符串值中的括号，确保只提取第一个完整的 JSON 对象
     */
    private String extractLargestJsonFromText(String text) {
        int firstBrace = text.indexOf('{');
        if (firstBrace == -1) {
            return null;
        }

        // 使用括号匹配算法找到第一个完整的 JSON 对象
        // 需要正确处理字符串值中的括号，避免误判
        int braceCount = 0;
        int lastBrace = -1;
        boolean inString = false;
        boolean escaped = false;
        
        for (int i = firstBrace; i < text.length(); i++) {
            char c = text.charAt(i);
            
            if (escaped) {
                escaped = false;
                continue;
            }
            
            if (c == '\\') {
                escaped = true;
                continue;
            }
            
            if (c == '"') {
                inString = !inString;
                continue;
            }
            
            // 只在字符串外部计算括号
            if (!inString) {
                if (c == '{') {
                    braceCount++;
                } else if (c == '}') {
                    braceCount--;
                    if (braceCount == 0) {
                        lastBrace = i;
                        break; // 找到第一个完整的 JSON 对象，立即停止
                    }
                }
            }
        }

        // 如果括号匹配失败，回退到原来的方法
        if (lastBrace == -1 || lastBrace <= firstBrace) {
            logger.warn("括号匹配失败，尝试使用 lastIndexOf 查找");
            lastBrace = text.lastIndexOf('}');
            if (lastBrace == -1 || lastBrace <= firstBrace) {
                logger.error("无法找到完整的 JSON 对象");
            return null;
        }
        }

        String extracted = text.substring(firstBrace, lastBrace + 1);
        logger.info("提取 JSON 片段: 起始位置={}, 结束位置={}, 长度={}", firstBrace, lastBrace, extracted.length());
        
        // 尝试解析提取的 JSON，如果失败，说明可能包含了第二个对象
        try {
            objectMapper.readTree(extracted);
            // 解析成功，说明是有效的 JSON
            logger.debug("提取的 JSON 片段解析成功");
            return extracted;
        } catch (Exception e) {
            // 解析失败，可能包含了第二个对象，尝试截取
            logger.warn("提取的 JSON 片段解析失败: {}, 尝试截取第一个完整对象", e.getMessage());
            
            // 查找第二个对象的起始位置
            int secondObjectStart = findSecondJsonObjectStart(extracted);
            if (secondObjectStart > 0) {
                logger.warn("检测到第二个对象起始位置: {}", secondObjectStart);
                // 截取到第二个对象开始之前
                extracted = extracted.substring(0, secondObjectStart).trim();
            }
            
            // 重新计算第一个对象的结束位置，确保是完整的 JSON
            braceCount = 0;
            int finalBrace = -1;
            inString = false;
            escaped = false;
            for (int i = 0; i < extracted.length(); i++) {
                char c = extracted.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (c == '\\') {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    inString = !inString;
                    continue;
                }
                if (!inString) {
                    if (c == '{') {
                        braceCount++;
                    } else if (c == '}') {
                        braceCount--;
                        if (braceCount == 0) {
                            finalBrace = i;
                            break;
                        }
                    }
                }
            }
            
            if (finalBrace > 0) {
                extracted = extracted.substring(0, finalBrace + 1);
                logger.info("截取到第一个完整对象，长度: {}", extracted.length());
                
                // 再次尝试解析
                try {
                    objectMapper.readTree(extracted);
                    logger.debug("截取后的 JSON 解析成功");
                    return extracted;
                } catch (Exception e2) {
                    logger.warn("截取后的 JSON 仍然解析失败: {}", e2.getMessage());
                    // 如果仍然失败，返回原始提取结果（让上层处理）
        return text.substring(firstBrace, lastBrace + 1);
    }
            } else {
                logger.warn("无法找到完整的第一个对象，返回原始提取结果");
                return text.substring(firstBrace, lastBrace + 1);
            }
        }
    }

    /**
     * 查找第二个 JSON 对象的起始位置（第二个不在字符串中的 {）
     * 返回 -1 如果只有一个 JSON 对象
     * 
     * 这个方法会查找在第一个对象结束后（braceCount == 0）出现的第二个 {，
     * 注意：这个方法只在第一个对象完全结束后才查找第二个对象
     */
    private int findSecondJsonObjectStart(String json) {
        if (json == null || json.length() < 2) {
            return -1;
        }
        
        boolean inString = false;
        boolean escaped = false;
        int braceCount = 0;
        boolean foundFirstObjectEnd = false;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (escaped) {
                escaped = false;
                continue;
            }
            
            if (c == '\\') {
                escaped = true;
                continue;
            }
            
            if (c == '"') {
                inString = !inString;
                continue;
            }
            
            // 只在字符串外部计算括号
            if (!inString) {
                if (c == '{') {
                    braceCount++;
                    // 如果第一个对象已经结束（braceCount 从 0 变成 1），说明找到了第二个对象
                    if (foundFirstObjectEnd && braceCount == 1) {
                        return i;
                    }
                } else if (c == '}') {
                    braceCount--;
                    // 当 braceCount 回到 0 时，说明第一个对象结束了
                    if (braceCount == 0 && !foundFirstObjectEnd) {
                        foundFirstObjectEnd = true;
                    }
                }
            }
        }
        
        return -1; // 没有找到第二个对象
    }
    
    /**
     * 使用正则表达式修复JSON字符串中的未转义换行符
     * 在字符串值内部，将未转义的换行符转义为 \n
     */
    private String fixJsonWithRegex(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        
        // 使用更简单的方法：逐字符处理，但只在字符串值内部替换换行符
        // 这个方法与 cleanUnescapedNewlines 类似，但使用不同的转义策略
        StringBuilder result = new StringBuilder(json.length() + 1000);
        boolean inString = false;
        boolean escaped = false;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (escaped) {
                result.append(c);
                escaped = false;
                continue;
            }
            
            if (c == '\\') {
                result.append(c);
                escaped = true;
                continue;
            }
            
            if (c == '"') {
                inString = !inString;
                result.append(c);
                continue;
            }
            
            if (inString && (c == '\n' || c == '\r')) {
                // 在字符串值中，将未转义的换行符转义为 \n
                if (c == '\r' && i + 1 < json.length() && json.charAt(i + 1) == '\n') {
                    result.append("\\n");
                    i++; // 跳过 \n
                } else {
                    result.append("\\n");
                }
            } else {
                result.append(c);
            }
        }
        
        return result.toString();
    }
    
    /**
     * 清理JSON字符串中的未转义换行符
     * 在字符串值中，将未转义的换行符转义为 \n
     */
    private String cleanUnescapedNewlines(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        
        StringBuilder result = new StringBuilder(json.length() + 100);
        boolean inString = false;
        boolean escaped = false;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (escaped) {
                result.append(c);
                escaped = false;
                continue;
            }
            
            if (c == '\\') {
                result.append(c);
                escaped = true;
                continue;
            }
            
            if (c == '"') {
                inString = !inString;
                result.append(c);
                continue;
            }
            
            if (inString && (c == '\n' || c == '\r')) {
                // 在字符串值中，将未转义的换行符转义为 \n
                if (c == '\r' && i + 1 < json.length() && json.charAt(i + 1) == '\n') {
                    // \r\n 转义为 \n
                    result.append("\\n");
                    i++; // 跳过 \n
                } else if (c == '\r') {
                    // 单独的 \r 转义为 \n
                    result.append("\\n");
                } else {
                    // \n 转义为 \n
                    result.append("\\n");
                }
            } else {
                result.append(c);
            }
        }
        
        return result.toString();
    }
    
    /**
     * 尝试修复不完整的 JSON（补全缺失的括号和数组）
     */
    private String tryFixIncompleteJson(String json, Exception originalError) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        
        String errorMsg = originalError.getMessage();
        if (errorMsg == null) {
            return null;
        }
        
        // 处理括号缺失的错误
        if (errorMsg.contains("expected close marker")) {
            // 统计括号和数组括号（需要正确处理字符串中的括号）
            int openBraces = 0;
            int openBrackets = 0;
            boolean inString = false;
            boolean escaped = false;
            
            for (int i = 0; i < json.length(); i++) {
                char c = json.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (c == '\\') {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    inString = !inString;
                    continue;
                }
                if (!inString) {
                    if (c == '{') openBraces++;
                    else if (c == '}') openBraces--;
                    else if (c == '[') openBrackets++;
                    else if (c == ']') openBrackets--;
                }
            }
            
            // 补全缺失的括号（先补数组，再补对象）
            StringBuilder fixed = new StringBuilder(json);
            int addedBrackets = 0;
            int addedBraces = 0;
            
            while (openBrackets > 0) {
                fixed.append(']');
                openBrackets--;
                addedBrackets++;
            }
            while (openBraces > 0) {
                fixed.append('}');
                openBraces--;
                addedBraces++;
            }
            
            if (fixed.length() > json.length()) {
                logger.info("Fixed JSON by adding {} closing brackets and {} closing braces", 
                           addedBrackets, addedBraces);
                return fixed.toString();
            }
        }
        
        // 处理字符串被截断的错误（Unexpected character 或 was expecting）
        if (errorMsg.contains("Unexpected character") || errorMsg.contains("was expecting")) {
            // 尝试找到最后一个完整的字符串值，然后截断到那里
            String truncated = truncateToLastCompleteStringValue(json);
            if (truncated != null && !truncated.equals(json)) {
                logger.info("尝试截断到最后一个完整的字符串值");
                // 递归调用，尝试修复截断后的JSON
                try {
                    objectMapper.readTree(truncated);
                    return truncated;
                } catch (Exception e) {
                    // 如果截断后仍然失败，尝试补全括号
                    return tryFixIncompleteJson(truncated, e);
                }
            }
        }
        
        return null;
    }
    
    /**
     * 截断JSON到最后一个完整的字符串值
     * 用于处理字符串在中间被截断的情况
     */
    private String truncateToLastCompleteStringValue(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        
        boolean inString = false;
        boolean escaped = false;
        int lastCompleteStringEnd = -1;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                if (inString) {
                    // 字符串结束
                    lastCompleteStringEnd = i;
                }
                inString = !inString;
            }
        }
        
        // 如果字符串没有正确关闭，找到最后一个完整的字符串结束位置
        if (inString && lastCompleteStringEnd > 0) {
            // 找到这个字符串值后面的逗号或冒号，然后截断
            for (int i = lastCompleteStringEnd + 1; i < json.length(); i++) {
                char c = json.charAt(i);
                if (c == ',' || c == '}' || c == ']') {
                    // 截断到这里，然后补全括号
                    String truncated = json.substring(0, i);
                    // 补全括号
                    return tryFixIncompleteJson(truncated, new Exception("expected close marker"));
                }
            }
        }
        
        return null;
    }
    
    /**
     * 截断JSON到最后一个完整的persona对象
     * 用于处理persona_list数组中的最后一个persona被截断的情况
     */
    private String truncateToLastCompletePersona(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        
        // 查找 "persona_list" 数组
        int personaListStart = json.indexOf("\"persona_list\"");
        if (personaListStart == -1) {
            return null;
        }
        
        // 找到 persona_list 数组的开始位置 [
        int arrayStart = json.indexOf('[', personaListStart);
        if (arrayStart == -1) {
            return null;
        }
        
        // 找到最后一个完整的persona对象（以 } 结尾，后面跟着 ] 或 ,）
        int braceCount = 0;
        boolean inString = false;
        boolean escaped = false;
        int lastCompletePersonaEnd = -1;
        boolean inPersonaObject = false;
        
        for (int i = arrayStart + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (!inString) {
                if (c == '{') {
                    braceCount++;
                    inPersonaObject = true;
                } else if (c == '}') {
                    braceCount--;
                    if (braceCount == 0 && inPersonaObject) {
                        // 找到一个完整的persona对象
                        lastCompletePersonaEnd = i;
                        // 检查后面是否是逗号或数组结束
                        int nextNonWhitespace = i + 1;
                        while (nextNonWhitespace < json.length() && 
                               Character.isWhitespace(json.charAt(nextNonWhitespace))) {
                            nextNonWhitespace++;
                        }
                        if (nextNonWhitespace < json.length()) {
                            char nextChar = json.charAt(nextNonWhitespace);
                            if (nextChar == ',' || nextChar == ']') {
                                // 这是一个完整的persona，可以截断到这里
                                break;
                            }
                        }
                    }
                } else if (c == ']' && braceCount == 0) {
                    // 数组结束
                    break;
                }
            }
        }
        
        if (lastCompletePersonaEnd > 0) {
            // 截断到最后一个完整的persona，然后补全数组和对象
            String truncated = json.substring(0, lastCompletePersonaEnd + 1);
            
            // 统计括号，确定需要补全的内容
            int openBraces = 0;
            int openBrackets = 0;
            boolean rootInString = false;
            boolean rootEscaped = false;
            
            for (int i = 0; i < truncated.length(); i++) {
                char c = truncated.charAt(i);
                if (rootEscaped) {
                    rootEscaped = false;
                    continue;
                }
                if (c == '\\') {
                    rootEscaped = true;
                    continue;
                }
                if (c == '"') {
                    rootInString = !rootInString;
                    continue;
                }
                if (!rootInString) {
                    if (c == '{') openBraces++;
                    else if (c == '}') openBraces--;
                    else if (c == '[') openBrackets++;
                    else if (c == ']') openBrackets--;
                }
            }
            
            // 补全数组和对象
            StringBuilder fixed = new StringBuilder(truncated);
            while (openBrackets > 0) {
                fixed.append("\n    ]");
                openBrackets--;
            }
            while (openBraces > 0) {
                fixed.append("\n}");
                openBraces--;
            }
            
            logger.info("截断到最后一个完整的persona，新长度: {} (原长度: {})", 
                       fixed.length(), truncated.length());
            return fixed.toString();
        }
        
        return null;
    }

    /**
     * PersonaCard 内部类（用于解析，包含所有字段）
     */
    private static class PersonaCard {
        private String personaId;
        private String mbti;
        private String displayName;
        private String tagline;
        private List<String> traits;
        private String communicationStyle;
        private List<String> values;
        private List<String> conversationRules;
        private String roleTitle;
        private String identity;
        private String oneLineTagline;
        private List<String> signatureHabits;
        private List<String> strengths;
        private List<String> blindSpots;
        private List<String> triggers;
        private List<String> topics;
        
        // Getters and Setters
        public String getPersonaId() { return personaId; }
        public void setPersonaId(String personaId) { this.personaId = personaId; }
        public String getMbti() { return mbti; }
        public void setMbti(String mbti) { this.mbti = mbti; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getTagline() { return tagline; }
        public void setTagline(String tagline) { this.tagline = tagline; }
        public List<String> getTraits() { return traits; }
        public void setTraits(List<String> traits) { this.traits = traits; }
        public String getCommunicationStyle() { return communicationStyle; }
        public void setCommunicationStyle(String communicationStyle) { this.communicationStyle = communicationStyle; }
        public List<String> getValues() { return values; }
        public void setValues(List<String> values) { this.values = values; }
        public List<String> getConversationRules() { return conversationRules; }
        public void setConversationRules(List<String> conversationRules) { this.conversationRules = conversationRules; }
        public String getRoleTitle() { return roleTitle; }
        public void setRoleTitle(String roleTitle) { this.roleTitle = roleTitle; }
        public String getIdentity() { return identity; }
        public void setIdentity(String identity) { this.identity = identity; }
        public String getOneLineTagline() { return oneLineTagline; }
        public void setOneLineTagline(String oneLineTagline) { this.oneLineTagline = oneLineTagline; }
        public List<String> getSignatureHabits() { return signatureHabits; }
        public void setSignatureHabits(List<String> signatureHabits) { this.signatureHabits = signatureHabits; }
        public List<String> getStrengths() { return strengths; }
        public void setStrengths(List<String> strengths) { this.strengths = strengths; }
        public List<String> getBlindSpots() { return blindSpots; }
        public void setBlindSpots(List<String> blindSpots) { this.blindSpots = blindSpots; }
        public List<String> getTriggers() { return triggers; }
        public void setTriggers(List<String> triggers) { this.triggers = triggers; }
        public List<String> getTopics() { return topics; }
        public void setTopics(List<String> topics) { this.topics = topics; }
    }

    /**
     * 提取结果内部类
     */
    public static class PersonaExtractResult {
        private final String operation;
        private final String schemaVersion;
        private final Map<String, Object> coreProfile;
        private final List<JsonNode> personaList;

        public PersonaExtractResult(String operation, String schemaVersion, 
                                   Map<String, Object> coreProfile, List<JsonNode> personaList) {
            this.operation = operation;
            this.schemaVersion = schemaVersion;
            this.coreProfile = coreProfile;
            this.personaList = personaList;
        }
        
        // 向后兼容：保留旧的构造函数
        public PersonaExtractResult(String operation, String promptId, List<JsonNode> personaList) {
            this.operation = operation;
            this.schemaVersion = null;
            this.coreProfile = null;
            this.personaList = personaList;
        }

        public String getOperation() {
            return operation;
        }

        public String getSchemaVersion() {
            return schemaVersion;
        }
        
        public Map<String, Object> getCoreProfile() {
            return coreProfile;
        }
        
        // 向后兼容：保留 getPromptId
        public String getPromptId() {
            return schemaVersion; // 临时映射
        }

        public List<JsonNode> getPersonaList() {
            return personaList;
        }
    }
}

