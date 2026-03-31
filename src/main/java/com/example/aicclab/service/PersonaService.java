package com.example.aicclab.service;

import com.example.aicclab.coze.CozeClient;
import com.example.aicclab.coze.PersonaResultExtractor;
import com.example.aicclab.dto.PersonaCardDto;
import com.example.aicclab.dto.PersonaDTO;
import com.example.aicclab.dto.PersonaInitRequest;
import com.example.aicclab.entity.CoreProfile;
import com.example.aicclab.entity.Persona;
import com.example.aicclab.repository.CoreProfileRepository;
import com.example.aicclab.repository.PersonaRepository;
import com.example.aicclab.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Service
public class PersonaService {
    private static final Logger logger = LoggerFactory.getLogger(PersonaService.class);
    private final PersonaRepository personaRepository;
    private final CoreProfileRepository coreProfileRepository;
    private final UserRepository userRepository;
    private final CozeClient cozeClient;
    private final PersonaResultExtractor extractor;
    private final ObjectMapper objectMapper;
    
    // Step 4.2: 16个MBTI类型（固定顺序）
    private static final List<String> MBTI_TYPES = Arrays.asList(
        "INTJ", "INTP", "ENTJ", "ENTP",
        "INFJ", "INFP", "ENFJ", "ENFP",
        "ISTJ", "ISFJ", "ESTJ", "ESFJ",
        "ISTP", "ISFP", "ESTP", "ESFP"
    );

    public PersonaService(PersonaRepository personaRepository, CoreProfileRepository coreProfileRepository,
                         UserRepository userRepository, CozeClient cozeClient, PersonaResultExtractor extractor) {
        this.personaRepository = personaRepository;
        this.coreProfileRepository = coreProfileRepository;
        this.userRepository = userRepository;
        this.cozeClient = cozeClient;
        this.extractor = extractor;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * Step 4.2: 获取用户的所有 personas（返回 PersonaCardDto，只返回DB里存的15条）
     */
    public List<PersonaCardDto> getPersonasByUserId(String userId) {
        List<Persona> dbPersonas = personaRepository.findByUserId(userId);
        
        // 转换为 PersonaCardDto（只返回DB里存的，不再做隐藏逻辑）
        List<PersonaCardDto> result = new ArrayList<>();
        for (Persona p : dbPersonas) {
            PersonaCardDto dto = convertToPersonaCardDto(p);
            if (dto != null && MBTI_TYPES.contains(dto.getPersonaId())) {
                result.add(dto);
            }
        }
        
        logger.info("Retrieved {} personas from database for userId={} (expected 15)", result.size(), userId);
        return result;
    }
    
    /**
     * Step 4.2: 将 Persona 实体转换为 PersonaCardDto
     */
    private PersonaCardDto convertToPersonaCardDto(Persona persona) {
        PersonaCardDto dto = new PersonaCardDto();
        dto.setPersonaId(persona.getPersonaId());
        dto.setUpdatedAt(persona.getUpdatedAt());
        dto.setAvatarUrl(persona.getAvatarUrl()); // 设置头像URL
        
        // 从 personaJson 中提取字段
        try {
            JsonNode jsonNode = null;
            if (persona.getPersonaJson() != null) {
                jsonNode = objectMapper.readTree(persona.getPersonaJson());
            }
            
            if (jsonNode != null) {
                // 必填字段
                dto.setMbti(extractJsonField(jsonNode, "mbti", "persona_id", "personaId"));
                if (dto.getMbti() == null) {
                    dto.setMbti(persona.getPersonaId()); // 兜底
                }
                
                dto.setTraits(extractJsonArray(jsonNode, "traits"));
                dto.setCommunicationStyle(extractJsonField(jsonNode, "communicationStyle", "communication_style", "style"));
                dto.setValues(extractJsonArray(jsonNode, "values"));
                dto.setConversationRules(extractJsonArray(jsonNode, "conversationRules", "conversation_rules"));
                
                // 强烈建议输出字段
                dto.setRoleTitle(extractJsonField(jsonNode, "roleTitle", "role_title", "role"));
                dto.setIdentity(extractJsonField(jsonNode, "identity"));
                dto.setOneLineTagline(extractJsonField(jsonNode, "oneLineTagline", "one_line_tagline", "tagline"));
                dto.setSignatureHabits(extractJsonArray(jsonNode, "signatureHabits", "signature_habits", "habits"));
                dto.setStrengths(extractJsonArray(jsonNode, "strengths", "strength"));
                dto.setBlindSpots(extractJsonArray(jsonNode, "blindSpots", "blind_spots", "blindspots"));
                dto.setTriggers(extractJsonArray(jsonNode, "triggers", "trigger"));
                dto.setTopics(extractJsonArray(jsonNode, "topics"));
                
                // 兼容字段（向后兼容）
                // displayName：优先使用 identity，其次 role_title，最后 personaId
                String displayName = dto.getIdentity();
                if (displayName == null || displayName.isEmpty()) {
                    displayName = dto.getRoleTitle();
                }
                if (displayName == null || displayName.isEmpty()) {
                    displayName = extractJsonField(jsonNode, "displayName", "display_name", "name");
                }
                if (displayName == null || displayName.isEmpty()) {
                    displayName = persona.getPersonaId(); // 兜底
                }
                dto.setDisplayName(displayName);
                
                // tagline：优先使用 one_line_tagline，其次 tagline
                String tagline = dto.getOneLineTagline();
                if (tagline == null || tagline.isEmpty()) {
                    tagline = extractJsonField(jsonNode, "tagline", "description", "desc");
                }
                dto.setTagline(tagline);
            } else {
                // JSON 解析失败，使用默认值
                dto.setMbti(persona.getPersonaId());
                dto.setDisplayName(persona.getPersonaId());
            }
        } catch (Exception e) {
            logger.warn("Failed to parse personaJson for personaId={}: {}", persona.getPersonaId(), e.getMessage());
            dto.setDisplayName(persona.getPersonaId());
        }
        
        return dto;
    }
    
    /**
     * 从 JsonNode 中提取字段（支持多个别名）
     */
    private String extractJsonField(JsonNode node, String... fieldNames) {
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
     * 从 JsonNode 中提取字段（支持多个别名，用于 generatePersonas）
     */
    private String extractFieldFromNode(JsonNode node, String... fieldNames) {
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
     * 从 JsonNode 中提取数组字段（支持多个别名）
     */
    private List<String> extractJsonArray(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
        if (node.has(fieldName) && node.get(fieldName).isArray()) {
            List<String> list = new ArrayList<>();
            for (JsonNode item : node.get(fieldName)) {
                if (item.isTextual()) {
                        String value = item.asText().trim();
                        if (!value.isEmpty()) {
                            list.add(value);
                }
            }
                }
                if (!list.isEmpty()) {
                    return list;
                }
            }
        }
        return null;
    }
    
    /**
     * Step 4.2: 创建兜底 PersonaCardDto
     */
    private PersonaCardDto createFallbackPersonaCardDto(String mbti) {
        PersonaCardDto dto = new PersonaCardDto();
        dto.setPersonaId(mbti);
        dto.setDisplayName(mbti);
        dto.setTagline("风格待完善");
        dto.setTraits(null);
        dto.setCommunicationStyle(null);
        dto.setTopics(null);
        dto.setUpdatedAt(LocalDateTime.now());
        return dto;
    }
    
    /**
     * 获取用户的所有 personas（兼容旧接口，返回 PersonaDTO）
     */
    public List<PersonaDTO> getPersonasByUserIdLegacy(String userId) {
        List<PersonaCardDto> cardDtos = getPersonasByUserId(userId);
        return cardDtos.stream()
                .map(dto -> {
                    // 构建完整的 personaJson（包含所有字段）
                    Map<String, Object> personaJson = new HashMap<>();
                    // 必填字段
                    personaJson.put("personaId", dto.getPersonaId());
                    personaJson.put("persona_id", dto.getPersonaId()); // 兼容字段
                    if (dto.getMbti() != null) {
                        personaJson.put("mbti", dto.getMbti());
                    }
                    if (dto.getTraits() != null) {
                        personaJson.put("traits", dto.getTraits());
                    }
                    if (dto.getCommunicationStyle() != null) {
                        personaJson.put("communicationStyle", dto.getCommunicationStyle());
                        personaJson.put("communication_style", dto.getCommunicationStyle()); // 兼容字段
                    }
                    if (dto.getValues() != null) {
                        personaJson.put("values", dto.getValues());
                    }
                    if (dto.getConversationRules() != null) {
                        personaJson.put("conversationRules", dto.getConversationRules());
                        personaJson.put("conversation_rules", dto.getConversationRules()); // 兼容字段
                    }
                    // 强烈建议输出字段
                    if (dto.getRoleTitle() != null) {
                        personaJson.put("roleTitle", dto.getRoleTitle());
                        personaJson.put("role_title", dto.getRoleTitle()); // 兼容字段
                    }
                    if (dto.getIdentity() != null) {
                        personaJson.put("identity", dto.getIdentity());
                    }
                    if (dto.getOneLineTagline() != null) {
                        personaJson.put("oneLineTagline", dto.getOneLineTagline());
                        personaJson.put("one_line_tagline", dto.getOneLineTagline()); // 兼容字段
                    }
                    if (dto.getSignatureHabits() != null) {
                        personaJson.put("signatureHabits", dto.getSignatureHabits());
                        personaJson.put("signature_habits", dto.getSignatureHabits()); // 兼容字段
                    }
                    if (dto.getStrengths() != null) {
                        personaJson.put("strengths", dto.getStrengths());
                    }
                    if (dto.getBlindSpots() != null) {
                        personaJson.put("blindSpots", dto.getBlindSpots());
                        personaJson.put("blind_spots", dto.getBlindSpots()); // 兼容字段
                    }
                    if (dto.getTriggers() != null) {
                        personaJson.put("triggers", dto.getTriggers());
                    }
                    if (dto.getTopics() != null) {
                        personaJson.put("topics", dto.getTopics());
                    }
                    // 兼容字段
                    if (dto.getDisplayName() != null) {
                        personaJson.put("displayName", dto.getDisplayName());
                        personaJson.put("display_name", dto.getDisplayName()); // 兼容字段
                    }
                    if (dto.getTagline() != null) {
                        personaJson.put("tagline", dto.getTagline());
                    }
                    // 添加 avatarUrl 到 personaJson 中，确保前端可以读取
                    if (dto.getAvatarUrl() != null && !dto.getAvatarUrl().trim().isEmpty()) {
                        personaJson.put("avatarUrl", dto.getAvatarUrl());
                        personaJson.put("avatar_url", dto.getAvatarUrl()); // 兼容字段
                    }
                    
                    PersonaDTO personaDTO = new PersonaDTO(dto.getPersonaId(), dto.getMbti() != null ? dto.getMbti() : dto.getPersonaId(), personaJson);
                    return personaDTO;
                })
                .collect(Collectors.toList());
    }

    /**
     * 获取用户的所有 personaIds
     */
    public List<String> getPersonaIdsByUserId(String userId) {
        List<Persona> personas = personaRepository.findByUserId(userId);
        return personas.stream()
                .map(Persona::getPersonaId)
                .collect(Collectors.toList());
    }

    /**
     * 根据 personaIds 获取对应的 Persona 实体列表
     */
    public List<Persona> getPersonasByPersonaIds(String userId, List<String> personaIds) {
        List<Persona> allPersonas = personaRepository.findByUserId(userId);
        return allPersonas.stream()
                .filter(p -> personaIds.contains(p.getPersonaId()))
                .collect(Collectors.toList());
    }

    /**
     * 初始化 personas（会覆盖现有的）
     */
    @Transactional
    public void initPersonas(String userId, List<PersonaInitRequest.PersonaData> personasData) {
        // 删除现有的 personas
        List<Persona> existing = personaRepository.findByUserId(userId);
        personaRepository.deleteAll(existing);
        logger.info("Deleted {} existing personas for userId={}", existing.size(), userId);

        // 保存新的 personas
        for (PersonaInitRequest.PersonaData data : personasData) {
            String personaJsonStr = data.getPersonaJson();
            if (personaJsonStr == null) {
                personaJsonStr = "{}";
            } else if (!personaJsonStr.startsWith("{")) {
                // 如果不是 JSON 字符串，尝试转换为 JSON
                try {
                    personaJsonStr = objectMapper.writeValueAsString(personaJsonStr);
                } catch (Exception e) {
                    personaJsonStr = "{}";
                }
            }

            Persona persona = new Persona(userId, data.getPersonaId(), data.getMbti(), personaJsonStr);
            personaRepository.save(persona);
        }

        logger.info("Initialized {} personas for userId={}", personasData.size(), userId);
    }

    /**
     * 生成 personas（调用 Coze Init_16_Personas Flow）
     * 新版本：并行调用 15 次，每次生成 1 个 persona
     * 返回：{ userId, profile: core_profile, personas: persona_list }
     */
    @Transactional
    public Map<String, Object> generatePersonas(String userId, Map<String, Object> profilePatch) {
        // D: 校验 userId 存在
        userRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("USER_NOT_FOUND: User with userId=" + userId + " does not exist"));

        // Step 1: 从 profilePatch 获取用户本体 MBTI（必须由前端传入）
        String coreMbti = getUserCoreMbti(profilePatch);
        logger.info("User core MBTI from profilePatch: {}", coreMbti);
        
        // Step 2: 从 profilePatch 构建 core_profile（必须由前端传入）
        Map<String, Object> coreProfile = buildCoreProfileFromPatch(profilePatch, coreMbti);
        logger.info("Built core_profile from profilePatch");
        
        // Step 3: 确定要生成的 15 个 target_mbti（排除用户本体）
        List<String> targetMbtiList = getTargetMbtiList(coreMbti);
        logger.info("Target MBTI list ({} personas to generate): {}", targetMbtiList.size(), targetMbtiList);
        
        // Step 4: 构建 user_profile（用于所有调用）
        Map<String, Object> userProfile = buildUserProfile(profilePatch);
        
        // Step 5: 并行调用工作流 API 生成 personas（工作流API支持并行调用）
        // 策略：工作流API是独立的REST API，没有会话上下文，可以安全地并行调用
        List<JsonNode> allPersonaNodes = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = createPersonaGenerationExecutor(targetMbtiList.size());
        
        try {
            List<CompletableFuture<PersonaGenerationResult>> futures = new ArrayList<>();
            
            for (String targetMbti : targetMbtiList) {
                final String finalTargetMbti = targetMbti;
                // 工作流API不需要userId，但为了日志追踪，仍然生成一个标识
                final String requestId = userId + "_" + finalTargetMbti + "_" + System.currentTimeMillis();
                
                CompletableFuture<PersonaGenerationResult> future = CompletableFuture.supplyAsync(() -> {
                    try {
                        logger.info("Starting workflow API call for targetMbti={}, requestId={}", finalTargetMbti, requestId);
                        // 工作流API调用，不需要userId参数
                        return generateSinglePersona(null, userProfile, finalTargetMbti);
                    } catch (Exception e) {
                        logger.error("Failed to generate persona for targetMbti={}: {}", finalTargetMbti, e.getMessage(), e);
                        return null; // 返回 null 表示失败
                    }
                }, executor)
                .orTimeout(60, TimeUnit.SECONDS) // 单次调用超时 60 秒
                .exceptionally(throwable -> {
                    if (throwable instanceof TimeoutException) {
                        logger.error("Timeout generating persona for targetMbti={}", finalTargetMbti);
                    } else {
                        logger.error("Exception generating persona for targetMbti={}: {}", finalTargetMbti, throwable.getMessage());
                    }
                    return null;
                });
                
                futures.add(future);
            }
            
            // 等待所有任务完成（使用超时避免无限等待）
            // 总超时时间：180秒（15个任务，每个最多60秒，加上一些缓冲时间）
            try {
                CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                    .get(180, TimeUnit.SECONDS);
                logger.info("All persona generation tasks completed successfully");
            } catch (TimeoutException e) {
                logger.warn("Some persona generation tasks did not complete within timeout (180s), collecting partial results");
            } catch (Exception e) {
                logger.error("Error waiting for persona generation tasks: {}", e.getMessage());
            }
            
            // 收集结果
            int successCount = 0;
            int failureCount = 0;
            List<String> failedMbtis = new ArrayList<>();
            
            for (int i = 0; i < futures.size(); i++) {
                CompletableFuture<PersonaGenerationResult> future = futures.get(i);
                String targetMbti = targetMbtiList.get(i);
                try {
                    if (future.isDone()) {
                        PersonaGenerationResult result = future.get(); // 不设置超时，因为已经完成
                        if (result != null && result.getPersonaNode() != null) {
                            allPersonaNodes.add(result.getPersonaNode());
                            successCount++;
                            logger.info("✓ Collected persona for targetMbti={}", targetMbti);
                        } else {
                            failureCount++;
                            failedMbtis.add(targetMbti);
                            logger.error("✗ Persona generation failed for targetMbti={} (result is null)", targetMbti);
                        }
                    } else {
                        failureCount++;
                        failedMbtis.add(targetMbti);
                        logger.error("✗ Persona generation task for targetMbti={} is not yet completed (timeout or still running)", targetMbti);
                    }
                } catch (Exception e) {
                    failureCount++;
                    failedMbtis.add(targetMbti);
                    logger.error("✗ Error collecting persona for targetMbti={}: {}", targetMbti, e.getMessage(), e);
                }
            }
            
            logger.info("Completed parallel persona generation: {} successful, {} failed, {} total expected", 
                       successCount, failureCount, targetMbtiList.size());
            
            if (failureCount > 0) {
                logger.error("Failed MBTI types: {}", String.join(", ", failedMbtis));
            }
            
        } catch (Exception e) {
            logger.error("Error during parallel persona generation", e);
            throw new RuntimeException("PARALLEL_GENERATION_FAILED: " + e.getMessage(), e);
        } finally {
            shutdownExecutor(executor, "persona generation");
        }
        
        // Step 6: 校验结果
        if (allPersonaNodes.size() < 14) {
            String errorMsg = String.format(
                "EXTRACT_FAILED: Expected at least 14 personas, but got %d. Some persona generation calls may have failed.",
                allPersonaNodes.size()
            );
            logger.error(errorMsg);
            throw new RuntimeException(errorMsg);
        }
        
        logger.info("Successfully generated {} personas (expected 15, minimum 14)", allPersonaNodes.size());
        
        // Step 7: 保存 core_profile（从前端传入的）
        saveCoreProfile(userId, coreProfile);
        
        // Step 8: 保存所有 personas（15个，排除用户本体）
        List<PersonaDTO> personaDTOs = savePersonas(userId, allPersonaNodes);
        
        // Step 9: 返回结果给前端（包含15个人格分身）
        Map<String, Object> result = new HashMap<>();
        result.put("userId", userId);
        result.put("profile", coreProfile);
        result.put("personas", personaDTOs);
        
        return result;
    }
    
    /**
     * 获取用户本体 MBTI（必须由前端通过 profilePatch 传入）
     */
    private String getUserCoreMbti(Map<String, Object> profilePatch) {
        if (profilePatch == null || !profilePatch.containsKey("mbti")) {
            throw new IllegalArgumentException("CORE_MBTI_REQUIRED: User core MBTI must be provided in profilePatch.mbti");
        }
        
        Object mbtiObj = profilePatch.get("mbti");
        if (mbtiObj == null) {
            throw new IllegalArgumentException("CORE_MBTI_REQUIRED: profilePatch.mbti cannot be null");
        }
        
        String mbti = mbtiObj.toString().trim().toUpperCase();
        if (mbti.isEmpty()) {
            throw new IllegalArgumentException("CORE_MBTI_REQUIRED: profilePatch.mbti cannot be empty");
        }
        
        if (!MBTI_TYPES.contains(mbti)) {
            throw new IllegalArgumentException(String.format(
                "INVALID_MBTI: profilePatch.mbti='%s' is not a valid MBTI type. Valid types: %s",
                mbti, MBTI_TYPES
            ));
        }
        
        logger.info("Using MBTI from profilePatch: {}", mbti);
        return mbti;
    }
    
    /**
     * 从 profilePatch 构建 core_profile（必须由前端传入）
     */
    private Map<String, Object> buildCoreProfileFromPatch(Map<String, Object> profilePatch, String coreMbti) {
        Map<String, Object> coreProfile = new HashMap<>();
        
        // 必填字段：mbti
        coreProfile.put("mbti", coreMbti);
        
        // 从 profilePatch 提取其他字段
        if (profilePatch != null) {
            // age
            if (profilePatch.containsKey("age")) {
                coreProfile.put("age", profilePatch.get("age"));
            } else {
                coreProfile.put("age", "");
            }
            
            // occupation
            if (profilePatch.containsKey("occupation")) {
                coreProfile.put("occupation", profilePatch.get("occupation"));
            } else {
                coreProfile.put("occupation", "");
            }
            
            // hobbies
            if (profilePatch.containsKey("hobbies")) {
                Object hobbiesObj = profilePatch.get("hobbies");
                if (hobbiesObj instanceof List) {
                    coreProfile.put("hobbies", hobbiesObj);
                } else if (hobbiesObj instanceof String) {
                    // 如果是字符串，尝试分割为数组
                    String hobbiesStr = (String) hobbiesObj;
                    List<String> hobbiesList = Arrays.stream(hobbiesStr.split("[,\n]"))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .collect(Collectors.toList());
                    coreProfile.put("hobbies", hobbiesList);
                } else {
                    coreProfile.put("hobbies", new ArrayList<>());
                }
            } else {
                coreProfile.put("hobbies", new ArrayList<>());
            }
            
            // description（优先使用 user_profile，其次 description）
            String description = null;
            if (profilePatch.containsKey("user_profile")) {
                description = profilePatch.get("user_profile").toString();
            } else if (profilePatch.containsKey("description")) {
                description = profilePatch.get("description").toString();
            }
            if (description == null || description.trim().isEmpty()) {
                description = "";
            }
            coreProfile.put("description", description);
        } else {
            // 如果没有 profilePatch，使用默认值
            coreProfile.put("age", "");
            coreProfile.put("occupation", "");
            coreProfile.put("hobbies", new ArrayList<>());
            coreProfile.put("description", "");
        }
        
        logger.info("Built core_profile: mbti={}, age={}, occupation={}, hobbies={}, description length={}", 
                   coreProfile.get("mbti"), coreProfile.get("age"), coreProfile.get("occupation"),
                   ((List<?>) coreProfile.get("hobbies")).size(), 
                   ((String) coreProfile.get("description")).length());
        
        return coreProfile;
    }
    
    /**
     * 获取要生成的 15 个 target_mbti（排除用户本体）
     */
    private List<String> getTargetMbtiList(String coreMbti) {
        List<String> targetList = new ArrayList<>();
        for (String mbti : MBTI_TYPES) {
            if (!mbti.equals(coreMbti)) {
                targetList.add(mbti);
            }
        }
        if (targetList.size() != 15) {
            throw new RuntimeException(String.format(
                "TARGET_MBTI_LIST_ERROR: Expected 15 target MBTI types (excluding core MBTI %s), but got %d",
                coreMbti, targetList.size()
            ));
        }
        return targetList;
    }
    
    /**
     * 构建 user_profile 对象
     */
    private Map<String, Object> buildUserProfile(Map<String, Object> profilePatch) {
        Map<String, Object> userProfile = new HashMap<>();
        if (profilePatch != null && !profilePatch.isEmpty()) {
            // 如果 profilePatch 中有 user_profile 字段，直接使用它作为描述
            if (profilePatch.containsKey("user_profile")) {
                userProfile.put("description", profilePatch.get("user_profile"));
            }
            // 合并其他字段
            for (Map.Entry<String, Object> entry : profilePatch.entrySet()) {
                if (!entry.getKey().equals("user_profile")) {
                    userProfile.put(entry.getKey(), entry.getValue());
                }
            }
        }
        // 确保有默认值
        if (!userProfile.containsKey("mbti")) {
            userProfile.put("mbti", "");
        }
        if (!userProfile.containsKey("age")) {
            userProfile.put("age", "");
        }
        if (!userProfile.containsKey("occupation")) {
            userProfile.put("occupation", "");
        }
        if (!userProfile.containsKey("hobbies")) {
            userProfile.put("hobbies", new ArrayList<>());
        }
        if (!userProfile.containsKey("description")) {
            userProfile.put("description", "");
        }
        return userProfile;
    }
    
    /**
     * 生成单个 target_mbti 的 persona（调用 Coze 工作流 API）
     * 返回 PersonaGenerationResult，包含 persona_node
     */
    private PersonaGenerationResult generateSinglePersona(String userId, Map<String, Object> userProfile, String targetMbti) {
        // 将 userProfile 转换为 JSON 字符串（作为 core_profile 参数）
        String coreProfileJson;
        try {
            coreProfileJson = objectMapper.writeValueAsString(userProfile);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize core_profile JSON for targetMbti=" + targetMbti, e);
        }

        logger.info("Calling Coze workflow API for targetMbti={}, coreProfile length: {}", targetMbti, coreProfileJson.length());

        // 调用 Coze 工作流 API
        String workflowResponse;
        try {
            workflowResponse = cozeClient.runWorkflow(coreProfileJson, targetMbti);
            logger.debug("Coze workflow API call successful for targetMbti={}, response length: {}", targetMbti, workflowResponse.length());
        } catch (Exception e) {
            logger.error("Coze workflow API call failed for targetMbti={}", targetMbti, e);
            throw new RuntimeException("COZE_WORKFLOW_CALL_FAILED for targetMbti=" + targetMbti + ": " + e.getMessage(), e);
        }

        // 解析响应（工作流返回格式：data 字段是 JSON 字符串，包含 output 字段）
        PersonaResultExtractor.PersonaExtractResult extractResult;
        try {
            // 工作流返回的 data 字段是 JSON 字符串，需要解析
            // 格式：data = "{\"output\":\"{...}\"}"
            // extractor 会处理这种格式
            extractResult = extractor.extract(workflowResponse, targetMbti);
        } catch (Exception e) {
            logger.error("Failed to extract persona_card from workflow response for targetMbti={}", targetMbti, e);
            throw new RuntimeException("EXTRACT_FAILED for targetMbti=" + targetMbti + ": " + e.getMessage(), e);
        }

        // 获取 persona_list（应该只包含 1 个 persona）
        List<JsonNode> personaNodes = extractResult.getPersonaList();
        if (personaNodes.isEmpty()) {
            throw new RuntimeException("EXTRACT_FAILED: persona_list is empty for targetMbti=" + targetMbti);
        }
        
        if (personaNodes.size() > 1) {
            logger.warn("Warning: Expected 1 persona for targetMbti={}, but got {}. Using the first one.", targetMbti, personaNodes.size());
        }
        
        JsonNode personaNode = personaNodes.get(0);
        
        // 注意：core_profile 不再从 Coze 响应中提取，而是从前端传入
        // 但为了保持兼容性，仍然检查 core_profile 是否存在（用于验证）
        Map<String, Object> coreProfileFromCoze = extractResult.getCoreProfile();
        if (coreProfileFromCoze != null) {
            logger.debug("Coze response contains core_profile (not used, using frontend-provided core_profile instead)");
        }
        
        // 验证 persona_id 是否匹配 target_mbti
        String personaId = null;
        if (personaNode.has("persona_id")) {
            personaId = personaNode.get("persona_id").asText().trim().toUpperCase();
        } else if (personaNode.has("personaId")) {
            personaId = personaNode.get("personaId").asText().trim().toUpperCase();
        } else if (personaNode.has("mbti")) {
            personaId = personaNode.get("mbti").asText().trim().toUpperCase();
        }
        
        if (personaId == null || !personaId.equals(targetMbti)) {
            logger.warn("Warning: persona_id ({}) does not match target_mbti ({})", personaId, targetMbti);
        }
        
        logger.info("Successfully generated persona for targetMbti={}, personaId={}", targetMbti, personaId);
        
        // 返回结果：coreProfile 设为 null（因为不再使用），只返回 personaNode
        return new PersonaGenerationResult(null, personaNode);
    }
    
    /**
     * 创建用于人格生成的线程池
     */
    private ExecutorService createPersonaGenerationExecutor(int personaCount) {
        int corePoolSize = Math.min(8, personaCount);
        int maximumPoolSize = personaCount;
        int queueCapacity = personaCount * 2;
        
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                corePoolSize,
                maximumPoolSize,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity),
                r -> {
                    Thread thread = new Thread(r);
                    thread.setName("persona-gen-" + System.currentTimeMillis());
                    thread.setDaemon(false);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy() // 拒绝策略：调用者运行
        );
        
        logger.info("Created persona generation executor: corePoolSize={}, maxPoolSize={}, queueCapacity={}", 
                   corePoolSize, maximumPoolSize, queueCapacity);
        return executor;
    }
    
    /**
     * 关闭线程池
     */
    private void shutdownExecutor(ExecutorService executor, String context) {
        if (executor == null) {
            return;
        }
        
        executor.shutdown();
        try {
            // 等待更长时间，确保所有任务完成（最多等待180秒）
            if (!executor.awaitTermination(180, TimeUnit.SECONDS)) {
                logger.warn("Executor did not terminate gracefully in {} context after 180s, forcing shutdown", context);
                executor.shutdownNow();
                // 再等待30秒，让中断的任务有时间清理
                if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                    logger.error("Executor did not terminate in {} context even after shutdownNow()", context);
                }
            }
        } catch (InterruptedException e) {
            logger.error("Interrupted while waiting for executor termination in {} context", context);
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * 保存 core_profile
     */
    private void saveCoreProfile(String userId, Map<String, Object> coreProfile) {
        try {
            String coreProfileJson = objectMapper.writeValueAsString(coreProfile);
            var existingProfileOpt = coreProfileRepository.findLatestByUserId(userId);
            CoreProfile coreProfileEntity;
            if (existingProfileOpt.isPresent()) {
                coreProfileEntity = existingProfileOpt.get();
                coreProfileEntity.setProfileJson(coreProfileJson);
                coreProfileEntity.setUpdatedAt(LocalDateTime.now());
                logger.info("Updated existing CoreProfile for userId={}", userId);
            } else {
                coreProfileEntity = new CoreProfile(userId, coreProfileJson);
                logger.info("Created new CoreProfile for userId={}", userId);
            }
            coreProfileRepository.save(coreProfileEntity);
            logger.info("Successfully saved core_profile to database for userId={}", userId);
        } catch (Exception e) {
            logger.error("Failed to save core_profile to database", e);
            throw new RuntimeException("SAVE_CORE_PROFILE_FAILED: " + e.getMessage(), e);
        }
    }
    
    /**
     * 保存所有 personas
     */
    private List<PersonaDTO> savePersonas(String userId, List<JsonNode> personaNodes) {
        // 删除旧 personas
        List<Persona> existing = personaRepository.findByUserId(userId);
        if (!existing.isEmpty()) {
            logger.info("Found {} existing personas for userId={}, deleting...", existing.size(), userId);
            for (Persona p : existing) {
                personaRepository.delete(p);
            }
            personaRepository.flush();
            logger.info("Deleted {} existing personas for userId={}", existing.size(), userId);
        }

        // 使用 Set 去重，避免重复插入相同的 personaId
        Set<String> processedPersonaIds = new HashSet<>();
        List<PersonaDTO> personaDTOs = new ArrayList<>();
        
        for (JsonNode personaNode : personaNodes) {
            // 提取 personaId
            String personaId = null;
            if (personaNode.has("personaId")) {
                personaId = personaNode.get("personaId").asText().trim().toUpperCase();
            } else if (personaNode.has("persona_id")) {
                personaId = personaNode.get("persona_id").asText().trim().toUpperCase();
            } else if (personaNode.has("mbti")) {
                personaId = personaNode.get("mbti").asText().trim().toUpperCase();
            }

            // 校验 personaId
            if (personaId == null || personaId.isEmpty() || !MBTI_TYPES.contains(personaId)) {
                logger.warn("Invalid personaId extracted: {}, skipping", personaId);
                continue;
            }
            
            // 去重
            if (processedPersonaIds.contains(personaId)) {
                logger.warn("Duplicate personaId detected: {}, skipping duplicate", personaId);
                continue;
            }
            processedPersonaIds.add(personaId);

            String mbti = personaId;

            // 构建完整的 personaJson（复用原有逻辑）
            Map<String, Object> personaJsonMap = buildPersonaJsonMap(personaNode, personaId, mbti);

            // 序列化 personaJson
            String personaJsonStr;
            try {
                personaJsonStr = objectMapper.writeValueAsString(personaJsonMap);
            } catch (Exception e) {
                logger.warn("Failed to serialize persona JSON, using minimal object", e);
                personaJsonStr = String.format("{\"personaId\":\"%s\",\"mbti\":\"%s\",\"displayName\":\"%s\"}", 
                                               personaId, mbti, personaId);
            }

            // 保存到数据库
            Optional<Persona> existingPersonaOpt = personaRepository.findByUserIdAndPersonaId(userId, personaId);
            Persona persona;
            if (existingPersonaOpt.isPresent()) {
                persona = existingPersonaOpt.get();
                persona.setMbti(mbti);
                persona.setPersonaJson(personaJsonStr);
                persona.setUpdatedAt(LocalDateTime.now());
                logger.debug("Updating existing persona: userId={}, personaId={}", userId, personaId);
            } else {
                persona = new Persona(userId, personaId, mbti, personaJsonStr);
                logger.debug("Creating new persona: userId={}, personaId={}", userId, personaId);
            }
            persona = personaRepository.save(persona);

            // 转换为 DTO
            personaDTOs.add(new PersonaDTO(personaId, mbti, personaJsonMap));
        }

        logger.info("Generated and saved {} personas for userId={} (expected 15)", personaDTOs.size(), userId);
        
        if (personaDTOs.size() < 14) {
            logger.warn("Warning: Expected at least 14 personas, but only {} were generated and saved", personaDTOs.size());
        }
        
        return personaDTOs;
    }
    
    /**
     * 构建 personaJsonMap（从原有逻辑提取）
     */
    private Map<String, Object> buildPersonaJsonMap(JsonNode personaNode, String personaId, String mbti) {
        Map<String, Object> personaJsonMap = new HashMap<>();
        
        // 必填字段
        personaJsonMap.put("personaId", personaId);
        personaJsonMap.put("persona_id", personaId);
        personaJsonMap.put("mbti", mbti);
        
        // 必填：traits
            if (personaNode.has("traits") && personaNode.get("traits").isArray()) {
                List<String> traits = new ArrayList<>();
                for (JsonNode trait : personaNode.get("traits")) {
                    if (trait.isTextual()) {
                    String value = trait.asText().trim();
                    if (!value.isEmpty()) {
                        traits.add(value);
                    }
                    }
                }
                if (!traits.isEmpty()) {
                    personaJsonMap.put("traits", traits);
                }
            }
            
        // 必填：communication_style
        String communicationStyle = extractFieldFromNode(personaNode, "communicationStyle", "communication_style", "style");
        if (communicationStyle != null && !communicationStyle.isEmpty()) {
            personaJsonMap.put("communicationStyle", communicationStyle);
            personaJsonMap.put("communication_style", communicationStyle);
        }
        
        // 必填：values
        if (personaNode.has("values") && personaNode.get("values").isArray()) {
            List<String> values = new ArrayList<>();
            for (JsonNode value : personaNode.get("values")) {
                if (value.isTextual()) {
                    String v = value.asText().trim();
                    if (!v.isEmpty()) {
                        values.add(v);
                    }
                }
            }
            if (!values.isEmpty()) {
                personaJsonMap.put("values", values);
            }
        }
        
        // 必填：conversation_rules
        if (personaNode.has("conversation_rules") && personaNode.get("conversation_rules").isArray()) {
            List<String> rules = new ArrayList<>();
            for (JsonNode rule : personaNode.get("conversation_rules")) {
                if (rule.isTextual()) {
                    String r = rule.asText().trim();
                    if (!r.isEmpty()) {
                        rules.add(r);
                    }
                }
            }
            if (!rules.isEmpty()) {
                personaJsonMap.put("conversationRules", rules);
                personaJsonMap.put("conversation_rules", rules);
            }
        } else if (personaNode.has("conversationRules") && personaNode.get("conversationRules").isArray()) {
            List<String> rules = new ArrayList<>();
            for (JsonNode rule : personaNode.get("conversationRules")) {
                if (rule.isTextual()) {
                    String r = rule.asText().trim();
                    if (!r.isEmpty()) {
                        rules.add(r);
                    }
                }
            }
            if (!rules.isEmpty()) {
                personaJsonMap.put("conversationRules", rules);
                personaJsonMap.put("conversation_rules", rules);
            }
        }
        
        // 强烈建议输出字段：role_title
        String roleTitle = extractFieldFromNode(personaNode, "roleTitle", "role_title", "role");
        if (roleTitle != null && !roleTitle.isEmpty()) {
            personaJsonMap.put("roleTitle", roleTitle);
            personaJsonMap.put("role_title", roleTitle);
        }
        
        // 强烈建议输出字段：identity
        String identity = extractFieldFromNode(personaNode, "identity");
        if (identity != null && !identity.isEmpty()) {
            personaJsonMap.put("identity", identity);
        }
        
        // 强烈建议输出字段：one_line_tagline
        String oneLineTagline = extractFieldFromNode(personaNode, "oneLineTagline", "one_line_tagline", "tagline");
        if (oneLineTagline != null && !oneLineTagline.isEmpty()) {
            personaJsonMap.put("oneLineTagline", oneLineTagline);
            personaJsonMap.put("one_line_tagline", oneLineTagline);
        }
        
        // 强烈建议输出字段：signature_habits
        if (personaNode.has("signature_habits") && personaNode.get("signature_habits").isArray()) {
            List<String> habits = new ArrayList<>();
            for (JsonNode habit : personaNode.get("signature_habits")) {
                if (habit.isTextual()) {
                    String h = habit.asText().trim();
                    if (!h.isEmpty()) {
                        habits.add(h);
                    }
                }
            }
            if (!habits.isEmpty()) {
                personaJsonMap.put("signatureHabits", habits);
                personaJsonMap.put("signature_habits", habits);
            }
        } else if (personaNode.has("signatureHabits") && personaNode.get("signatureHabits").isArray()) {
            List<String> habits = new ArrayList<>();
            for (JsonNode habit : personaNode.get("signatureHabits")) {
                if (habit.isTextual()) {
                    String h = habit.asText().trim();
                    if (!h.isEmpty()) {
                        habits.add(h);
                    }
                }
            }
            if (!habits.isEmpty()) {
                personaJsonMap.put("signatureHabits", habits);
                personaJsonMap.put("signature_habits", habits);
            }
        }
        
        // 强烈建议输出字段：strengths
        if (personaNode.has("strengths") && personaNode.get("strengths").isArray()) {
            List<String> strengths = new ArrayList<>();
            for (JsonNode strength : personaNode.get("strengths")) {
                if (strength.isTextual()) {
                    String s = strength.asText().trim();
                    if (!s.isEmpty()) {
                        strengths.add(s);
                    }
                }
            }
            if (!strengths.isEmpty()) {
                personaJsonMap.put("strengths", strengths);
            }
        }
        
        // 强烈建议输出字段：blind_spots
        if (personaNode.has("blind_spots") && personaNode.get("blind_spots").isArray()) {
            List<String> blindSpots = new ArrayList<>();
            for (JsonNode spot : personaNode.get("blind_spots")) {
                if (spot.isTextual()) {
                    String s = spot.asText().trim();
                    if (!s.isEmpty()) {
                        blindSpots.add(s);
                    }
                }
            }
            if (!blindSpots.isEmpty()) {
                personaJsonMap.put("blindSpots", blindSpots);
                personaJsonMap.put("blind_spots", blindSpots);
            }
        } else if (personaNode.has("blindSpots") && personaNode.get("blindSpots").isArray()) {
            List<String> blindSpots = new ArrayList<>();
            for (JsonNode spot : personaNode.get("blindSpots")) {
                if (spot.isTextual()) {
                    String s = spot.asText().trim();
                    if (!s.isEmpty()) {
                        blindSpots.add(s);
                    }
                }
            }
            if (!blindSpots.isEmpty()) {
                personaJsonMap.put("blindSpots", blindSpots);
                personaJsonMap.put("blind_spots", blindSpots);
            }
        }
        
        // 强烈建议输出字段：triggers
        if (personaNode.has("triggers") && personaNode.get("triggers").isArray()) {
            List<String> triggers = new ArrayList<>();
            for (JsonNode trigger : personaNode.get("triggers")) {
                if (trigger.isTextual()) {
                    String t = trigger.asText().trim();
                    if (!t.isEmpty()) {
                        triggers.add(t);
                    }
                }
            }
            if (!triggers.isEmpty()) {
                personaJsonMap.put("triggers", triggers);
            }
        }
        
        // 强烈建议输出字段：topics
            if (personaNode.has("topics") && personaNode.get("topics").isArray()) {
                List<String> topics = new ArrayList<>();
                for (JsonNode topic : personaNode.get("topics")) {
                    if (topic.isTextual()) {
                    String t = topic.asText().trim();
                    if (!t.isEmpty()) {
                        topics.add(t);
                    }
                    }
                }
                if (!topics.isEmpty()) {
                    personaJsonMap.put("topics", topics);
                }
            }

        // 兼容字段：displayName
        String displayName = identity;
        if (displayName == null || displayName.isEmpty()) {
            displayName = roleTitle;
        }
        if (displayName == null || displayName.isEmpty()) {
            displayName = extractFieldFromNode(personaNode, "displayName", "display_name", "name");
        }
        if (displayName == null || displayName.isEmpty()) {
            displayName = personaId;
        }
        personaJsonMap.put("displayName", displayName);
        
        // 兼容字段：tagline
        String tagline = oneLineTagline;
        if (tagline == null || tagline.isEmpty()) {
            tagline = extractFieldFromNode(personaNode, "tagline", "description", "desc");
        }
        if (tagline != null && !tagline.isEmpty() && !tagline.equals("风格待完善")) {
            personaJsonMap.put("tagline", tagline);
        }
        
        return personaJsonMap;
    }
    
    /**
     * 生成人格头像
     * 
     * @param userId 用户ID
     * @param personaId 人格ID
     * @param style 风格（"通用"、"卡通"、"像素卡片"或其他自定义风格）
     * @param additionalRequirement 补充要求（可选，会加入persona_card）
     * @param referenceImageUrl 参考图片URL（可选，如果提供则参考该图片生成）
     * @return 头像URL
     */
    @Transactional
    public String generateAvatar(String userId, String personaId, String style, String additionalRequirement, String referenceImageUrl) {
        // 校验 userId 存在
        userRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("USER_NOT_FOUND: User with userId=" + userId + " does not exist"));
        
        // 从数据库读取 persona
        Persona persona = personaRepository.findByUserIdAndPersonaId(userId, personaId)
                .orElseThrow(() -> new IllegalArgumentException("PERSONA_NOT_FOUND: Persona with userId=" + userId + ", personaId=" + personaId + " does not exist"));
        
        // 获取 persona_card（personaJson）
        String personaCardJson = persona.getPersonaJson();
        if (personaCardJson == null || personaCardJson.trim().isEmpty()) {
            throw new IllegalArgumentException("PERSONA_CARD_EMPTY: Persona card is empty for personaId=" + personaId);
        }
        
        // 解析 persona_card JSON，添加补充要求
        Map<String, Object> personaCardMap;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsedMap = objectMapper.readValue(personaCardJson, Map.class);
            personaCardMap = parsedMap;
            } catch (Exception e) {
            logger.error("Failed to parse persona_card JSON for personaId={}", personaId, e);
            throw new IllegalArgumentException("PERSONA_CARD_INVALID: Failed to parse persona card JSON for personaId=" + personaId);
        }
        
        // 如果提供了补充要求，添加到 persona_card
        if (additionalRequirement != null && !additionalRequirement.trim().isEmpty()) {
            personaCardMap.put("补充要求", additionalRequirement.trim());
            logger.debug("Added additional requirement to persona_card: {}", additionalRequirement);
        }
        
        // 如果风格是"其他"或不在预设列表中，将风格信息加入 persona_card，model_type 使用"通用"
        String modelType = "通用";
        List<String> presetStyles = Arrays.asList("通用", "卡通", "像素卡片");
        if (style != null && !style.trim().isEmpty()) {
            if (presetStyles.contains(style)) {
                // 预设风格，直接使用作为 model_type
                modelType = style;
            } else {
                // 自定义风格，加入 persona_card，model_type 使用"通用"
                personaCardMap.put("头像风格", style.trim());
                modelType = "通用";
                logger.debug("Custom style added to persona_card: {}, model_type set to 通用", style);
            }
        }
        
        // 重新序列化 persona_card
        String enhancedPersonaCardJson;
        try {
            enhancedPersonaCardJson = objectMapper.writeValueAsString(personaCardMap);
        } catch (Exception e) {
            logger.error("Failed to serialize enhanced persona_card JSON for personaId={}", personaId, e);
            throw new RuntimeException("Failed to serialize enhanced persona card JSON: " + e.getMessage(), e);
        }
        
        logger.info("=== Avatar Generation Request ===");
        logger.info("userId={}, personaId={}", userId, personaId);
        logger.info("style={}, modelType={}", style, modelType);
        logger.info("additionalRequirement={}", additionalRequirement != null ? additionalRequirement : "null");
        logger.info("referenceImageUrl={}", referenceImageUrl != null && !referenceImageUrl.trim().isEmpty() ? referenceImageUrl : "null");
        logger.info("enhancedPersonaCard length={} characters", enhancedPersonaCardJson.length());
        logger.debug("enhancedPersonaCard content: {}", enhancedPersonaCardJson);
        
        // 调用 Coze 工作流生成头像
        String imageUrl;
        try {
            imageUrl = cozeClient.generateAvatar(enhancedPersonaCardJson, modelType, referenceImageUrl);
            logger.info("=== Avatar Generation Success ===");
            logger.info("personaId={}, generatedImageUrl={}", personaId, imageUrl);
        } catch (Exception e) {
            logger.error("Failed to generate avatar for personaId={}", personaId, e);
            throw new RuntimeException("AVATAR_GENERATION_FAILED for personaId=" + personaId + ": " + e.getMessage(), e);
        }
        
        // 更新数据库中的 avatarUrl
        persona.setAvatarUrl(imageUrl);
        persona.setUpdatedAt(LocalDateTime.now());
        Persona savedPersona = personaRepository.save(persona);
        
        // 验证保存是否成功
        Persona verifyPersona = personaRepository.findByUserIdAndPersonaId(userId, personaId)
                .orElseThrow(() -> new RuntimeException("Failed to verify saved persona"));
        
        logger.info("=== Avatar Saved to Database ===");
        logger.info("personaId={}, savedAvatarUrl={}, verifiedAvatarUrl={}", 
                   personaId, savedPersona.getAvatarUrl(), verifyPersona.getAvatarUrl());
        
        if (verifyPersona.getAvatarUrl() == null || !verifyPersona.getAvatarUrl().equals(imageUrl)) {
            logger.error("Avatar URL was not saved correctly! Expected: {}, Actual: {}", 
                        imageUrl, verifyPersona.getAvatarUrl());
            throw new RuntimeException("Failed to save avatar URL to database");
        }
        
        return imageUrl;
    }
    
    /**
     * 单次人格生成的结果
     */
    private static class PersonaGenerationResult {
        private final Map<String, Object> coreProfile;
        private final JsonNode personaNode;
        
        public PersonaGenerationResult(Map<String, Object> coreProfile, JsonNode personaNode) {
            this.coreProfile = coreProfile;
            this.personaNode = personaNode;
        }
        
        public Map<String, Object> getCoreProfile() {
            return coreProfile;
        }
        
        public JsonNode getPersonaNode() {
            return personaNode;
        }
    }
}

