package com.example.aicclab.controller;

import com.example.aicclab.dto.PersonaGenerateRequest;
import com.example.aicclab.dto.PersonaGenerateResponse;
import com.example.aicclab.dto.PersonaInitRequest;
import com.example.aicclab.dto.PersonaResponse;
import com.example.aicclab.service.PersonaService;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/personas")
public class PersonaController {
    private static final Logger logger = LoggerFactory.getLogger(PersonaController.class);
    private final PersonaService personaService;

    public PersonaController(PersonaService personaService) {
        this.personaService = personaService;
    }

    /**
     * Step 4.2: 获取用户的所有 personas（返回 PersonaCardDto，只返回DB里存的15条）
     * GET /api/personas
     * 从 session 获取 userId
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getPersonas(HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 使用 getPersonasByUserIdLegacy 方法，它已经包含了所有字段的完整映射
            List<com.example.aicclab.dto.PersonaDTO> personaDTOs = personaService.getPersonasByUserIdLegacy(userId);
            
            PersonaResponse response = new PersonaResponse(userId, personaDTOs);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            logger.error("Failed to get personas", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 生成 personas（调用 Coze Init_16_Personas Flow）
     * POST /api/personas/generate
     * 从 session 获取 userId
     */
    @PostMapping(value = "/generate", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> generatePersonas(@RequestBody(required = false) PersonaGenerateRequest request, HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 如果 request 为 null，创建空对象
            if (request == null) {
                request = new PersonaGenerateRequest();
            }
            
            // 从 request 获取 profilePatch（可选）
            Map<String, Object> profilePatch = request.getProfilePatch();

            logger.info("Generating personas for userId={}", userId);

            Map<String, Object> result = personaService.generatePersonas(
                    userId, 
                    profilePatch
            );

            @SuppressWarnings("unchecked")
            Map<String, Object> profile = (Map<String, Object>) result.get("profile");
            @SuppressWarnings("unchecked")
            List<com.example.aicclab.dto.PersonaDTO> personas = (List<com.example.aicclab.dto.PersonaDTO>) result.get("personas");

            PersonaGenerateResponse response = new PersonaGenerateResponse(
                    userId,
                    profile,
                    personas.size(),
                    personas
            );

            logger.info("Successfully generated {} personas for userId={}", personas.size(), userId);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (RuntimeException e) {
            String errorCode = "GENERATE_FAILED";
            if (e.getMessage() != null && e.getMessage().startsWith("COZE_CALL_FAILED")) {
                errorCode = "COZE_CALL_FAILED";
            } else if (e.getMessage() != null && e.getMessage().startsWith("EXTRACT_FAILED")) {
                errorCode = "EXTRACT_FAILED";
            }
            logger.error("Failed to generate personas", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error generating personas", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 初始化 personas（保留用于调试）
     * POST /api/personas/init
     */
    @PostMapping(value = "/init", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> initPersonas(@RequestBody PersonaInitRequest request) {
        try {
            if (request.getUserId() == null || request.getUserId().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            if (request.getPersonas() == null || request.getPersonas().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "personas is required"));
            }

            personaService.initPersonas(request.getUserId(), request.getPersonas());

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("message", "Personas initialized successfully");
            response.put("count", request.getPersonas().size());

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            logger.error("Failed to init personas", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 生成人格头像
     * POST /api/personas/{personaId}/avatar
     * 从 session 获取 userId
     * 
     * 请求参数：
     * - style: 风格（"通用"、"卡通"、"像素卡片"或其他自定义风格）
     * - additionalRequirement: 补充要求（可选）
     * - referenceImageUrl: 参考图片URL（可选）
     */
    @PostMapping(value = "/{personaId}/avatar", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> generateAvatar(
            @PathVariable String personaId,
            @RequestParam(required = false, defaultValue = "通用") String style,
            @RequestParam(required = false) String additionalRequirement,
            @RequestParam(required = false) String referenceImageUrl,
            HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            logger.info("Generating avatar for userId={}, personaId={}, style={}, hasAdditionalRequirement={}, hasReferenceImage={}", 
                       userId, personaId, style, 
                       additionalRequirement != null && !additionalRequirement.trim().isEmpty(),
                       referenceImageUrl != null && !referenceImageUrl.trim().isEmpty());

            String imageUrl = personaService.generateAvatar(
                    userId, 
                    personaId.toUpperCase(), 
                    style,
                    additionalRequirement,
                    referenceImageUrl
            );

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("personaId", personaId.toUpperCase());
            response.put("imageUrl", imageUrl);
            response.put("message", "头像生成成功");

            logger.info("Successfully generated avatar for userId={}, personaId={}, imageUrl={}", userId, personaId, imageUrl);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = "INVALID_REQUEST";
            if (e.getMessage() != null && e.getMessage().startsWith("USER_NOT_FOUND")) {
                errorCode = "USER_NOT_FOUND";
            } else if (e.getMessage() != null && e.getMessage().startsWith("PERSONA_NOT_FOUND")) {
                errorCode = "PERSONA_NOT_FOUND";
            } else if (e.getMessage() != null && e.getMessage().startsWith("PERSONA_CARD_EMPTY")) {
                errorCode = "PERSONA_CARD_EMPTY";
            } else if (e.getMessage() != null && e.getMessage().startsWith("PERSONA_CARD_INVALID")) {
                errorCode = "PERSONA_CARD_INVALID";
            }
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (RuntimeException e) {
            String errorCode = "AVATAR_GENERATION_FAILED";
            logger.error("Failed to generate avatar", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error generating avatar", e);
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

