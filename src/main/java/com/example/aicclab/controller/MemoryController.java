package com.example.aicclab.controller;

import com.example.aicclab.entity.ConversationSummary;
import com.example.aicclab.entity.MemoryUpdateLog;
import com.example.aicclab.service.MemoryEvolutionService;
import com.example.aicclab.service.SummaryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 记忆管理 API（会话摘要 + 记忆进化）
 */
@RestController
@RequestMapping("/api/memory")
public class MemoryController {
    private static final Logger logger = LoggerFactory.getLogger(MemoryController.class);
    private final SummaryService summaryService;
    private final MemoryEvolutionService memoryEvolutionService;

    public MemoryController(SummaryService summaryService, MemoryEvolutionService memoryEvolutionService) {
        this.summaryService = summaryService;
        this.memoryEvolutionService = memoryEvolutionService;
    }

    /**
     * 获取会话摘要
     * GET /api/memory/summary?userId=...&conversationId=...
     */
    @GetMapping(value = "/summary", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getSummary(@RequestParam String userId, 
                                       @RequestParam String conversationId) {
        try {
            ConversationSummary summary = summaryService.getSummary(userId, conversationId);
            
            if (summary == null) {
                Map<String, Object> response = new HashMap<>();
                response.put("userId", userId);
                response.put("conversationId", conversationId);
                response.put("summaryText", null);
                response.put("summaryJson", null);
                response.put("updatedAt", null);
                response.put("message", "No summary found");
                return ResponseEntity.ok(response);
            }

            Map<String, Object> response = new HashMap<>();
            response.put("userId", summary.getUserId());
            response.put("conversationId", summary.getConversationId());
            response.put("summaryText", summary.getSummaryText());
            response.put("summaryJson", summary.getSummaryJson());
            response.put("updatedAt", summary.getUpdatedAt());
            response.put("messageCountAtSummarize", summary.getMessageCountAtSummarize());
            response.put("lastSummarizedMessageId", summary.getLastSummarizedMessageId());

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("Failed to get summary: userId={}, conversationId={}", userId, conversationId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 强制重建会话摘要
     * POST /api/memory/summary/rebuild
     */
    @PostMapping(value = "/summary/rebuild", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> rebuildSummary(@RequestBody Map<String, String> request) {
        try {
            String userId = request.get("userId");
            String conversationId = request.get("conversationId");

            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            if (conversationId == null || conversationId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "conversationId is required"));
            }

            logger.info("Rebuilding summary: userId={}, conversationId={}", userId, conversationId);

            // 强制更新摘要
            summaryService.updateSummary(userId, conversationId, true);

            // 获取更新后的摘要
            ConversationSummary summary = summaryService.getSummary(userId, conversationId);

            Map<String, Object> response = new HashMap<>();
            response.put("userId", userId);
            response.put("conversationId", conversationId);
            response.put("success", true);
            if (summary != null) {
                response.put("summaryText", summary.getSummaryText());
                response.put("summaryJson", summary.getSummaryJson());
                response.put("updatedAt", summary.getUpdatedAt());
            } else {
                response.put("message", "Summary update completed but no summary found");
            }

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("Failed to rebuild summary", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 查看记忆更新日志
     * GET /api/memory/evolution/logs?userId=...&conversationId=...
     */
    @GetMapping(value = "/evolution/logs", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getEvolutionLogs(@RequestParam String userId,
                                              @RequestParam(required = false) String conversationId) {
        try {
            List<MemoryUpdateLog> logs;
            if (conversationId != null && !conversationId.trim().isEmpty()) {
                logs = memoryEvolutionService.getLogs(userId, conversationId);
            } else {
                logs = memoryEvolutionService.getLogs(userId);
            }

            Map<String, Object> response = new HashMap<>();
            response.put("userId", userId);
            if (conversationId != null) {
                response.put("conversationId", conversationId);
            }
            response.put("logs", logs);
            response.put("count", logs.size());

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("Failed to get evolution logs: userId={}, conversationId={}", userId, conversationId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 手动触发记忆更新应用
     * POST /api/memory/evolution/apply
     */
    @PostMapping(value = "/evolution/apply", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> applyEvolution(@RequestBody Map<String, String> request) {
        try {
            String userId = request.get("userId");
            String conversationId = request.get("conversationId");
            String updateType = request.get("updateType");
            String targetPersonaId = request.get("targetPersonaId");

            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            if (conversationId == null || conversationId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "conversationId is required"));
            }

            if (updateType == null || (!"CORE_PROFILE".equals(updateType) && !"PERSONA".equals(updateType))) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "updateType must be CORE_PROFILE or PERSONA"));
            }

            if ("PERSONA".equals(updateType) && (targetPersonaId == null || targetPersonaId.trim().isEmpty())) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "targetPersonaId is required for PERSONA update"));
            }

            logger.info("Manual evolution apply: userId={}, conversationId={}, updateType={}, targetPersonaId={}", 
                    userId, conversationId, updateType, targetPersonaId);

            // 手动触发应用
            memoryEvolutionService.manualApply(userId, conversationId, updateType, targetPersonaId);

            Map<String, Object> response = new HashMap<>();
            response.put("userId", userId);
            response.put("conversationId", conversationId);
            response.put("updateType", updateType);
            response.put("targetPersonaId", targetPersonaId);
            response.put("success", true);
            response.put("message", "Evolution applied successfully");

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("Failed to apply evolution", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    private Map<String, Object> createErrorResponse(String error, String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("error", error);
        response.put("message", message);
        return response;
    }
}

