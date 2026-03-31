package com.example.aicclab.controller;

import com.example.aicclab.entity.CoreProfile;
import com.example.aicclab.repository.CoreProfileRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {
    private static final Logger logger = LoggerFactory.getLogger(ProfileController.class);
    private final CoreProfileRepository coreProfileRepository;
    private final ObjectMapper objectMapper;

    public ProfileController(CoreProfileRepository coreProfileRepository, ObjectMapper objectMapper) {
        this.coreProfileRepository = coreProfileRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * 获取当前用户的 Core Profile
     * GET /api/profile
     * 从 session 获取 userId
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getProfile(HttpSession session) {
        logger.info("GET /api/profile - Request received");
        try {
            String userId = (String) session.getAttribute("userId");
            logger.info("GET /api/profile - userId from session: {}", userId);
            if (userId == null || userId.trim().isEmpty()) {
                logger.warn("GET /api/profile - Unauthorized: no userId in session");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            var profileOpt = coreProfileRepository.findLatestByUserId(userId);
            
            if (profileOpt.isEmpty()) {
                logger.info("GET /api/profile - No profile found for userId={}, returning empty profile", userId);
                // 返回空对象
                Map<String, Object> emptyProfile = new HashMap<>();
                return ResponseEntity.ok(emptyProfile);
            }

            CoreProfile profile = profileOpt.get();
            logger.info("GET /api/profile - Profile found for userId={}", userId);
            
            // 解析 profileJson，返回包含 mbti/职业/爱好等字段的格式
            try {
                JsonNode profileJson = objectMapper.readTree(profile.getProfileJson());
                // 将 profileJson 的所有字段直接展开到 result 中，便于前端读取
                Map<String, Object> result = objectMapper.convertValue(profileJson, Map.class);
                result.put("updatedAt", profile.getUpdatedAt().toString());
                logger.info("GET /api/profile - Success: userId={}, profile keys={}", userId, result.keySet());
                return ResponseEntity.ok(result);
            } catch (Exception e) {
                logger.warn("Failed to parse profileJson for userId={}", userId, e);
                // 返回原始 JSON 字符串（兜底）
                Map<String, Object> result = new HashMap<>();
                result.put("profileJson", profile.getProfileJson());
                result.put("updatedAt", profile.getUpdatedAt().toString());
                return ResponseEntity.ok(result);
            }

        } catch (Exception e) {
            logger.error("Failed to get profile", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 更新当前用户的 Core Profile
     * PUT /api/profile
     * 从 session 获取 userId，从请求体获取 profile 数据
     */
    @PutMapping(produces = MediaType.APPLICATION_JSON_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> updateProfile(@RequestBody Map<String, Object> profileData, HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 验证必填字段
            if (!profileData.containsKey("mbti") || profileData.get("mbti") == null || 
                profileData.get("mbti").toString().trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(createErrorResponse("BAD_REQUEST", "MBTI 是必填项"));
            }

            // 将 profileData 转换为 JSON 字符串
            String profileJson = objectMapper.writeValueAsString(profileData);

            // 查找或创建 CoreProfile
            var profileOpt = coreProfileRepository.findLatestByUserId(userId);
            CoreProfile profile = profileOpt.orElse(new CoreProfile(userId, "{}"));
            
            // 更新 profileJson
            profile.setProfileJson(profileJson);
            profile.setUpdatedAt(java.time.LocalDateTime.now());
            
            // 保存到数据库
            profile = coreProfileRepository.save(profile);
            
            logger.info("Profile updated successfully: userId={}, mbti={}", userId, profileData.get("mbti"));

            // 返回更新后的 profile（与 GET 接口格式一致）
            try {
                JsonNode profileJsonNode = objectMapper.readTree(profile.getProfileJson());
                Map<String, Object> result = objectMapper.convertValue(profileJsonNode, Map.class);
                result.put("updatedAt", profile.getUpdatedAt().toString());
                return ResponseEntity.ok(result);
            } catch (Exception e) {
                logger.warn("Failed to parse profileJson after update for userId={}", userId, e);
                Map<String, Object> result = new HashMap<>();
                result.put("profileJson", profile.getProfileJson());
                result.put("updatedAt", profile.getUpdatedAt().toString());
                return ResponseEntity.ok(result);
            }

        } catch (Exception e) {
            logger.error("Failed to update profile", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    private Map<String, Object> createErrorResponse(String error, String message) {
        Map<String, Object> errorResponse = new HashMap<>();
        errorResponse.put("error", error);
        errorResponse.put("message", message);
        return errorResponse;
    }
}

