package com.example.aicclab.controller;

import com.example.aicclab.dto.ChatHistoryResponse;
import com.example.aicclab.dto.ChatMultiRequest;
import com.example.aicclab.dto.ChatMultiResponse;
import com.example.aicclab.dto.ChatSendRequest;
import com.example.aicclab.dto.ChatSendResponse;
import com.example.aicclab.service.ChatService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
public class ChatController {
    private static final Logger logger = LoggerFactory.getLogger(ChatController.class);
    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 发送聊天消息
     * POST /api/chat/send
     */
    @PostMapping(value = "/send", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> sendMessage(@RequestBody ChatSendRequest request) {
        try {
            // 参数校验
            if (request.getUserId() == null || request.getUserId().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("USER_NOT_FOUND", "userId is required"));
            }

            if (request.getMessage() == null || request.getMessage().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "message is required"));
            }

            // 调用 service（支持 conversationId、mode、selectedPersonaIds）
            // 修复：返回的 response 包含 conversationId（如果创建了新会话）
            ChatSendResponse response = chatService.sendMessage(
                    request.getUserId(), 
                    request.getConversationId(), 
                    request.getMessage(),
                    request.getMode(),
                    request.getSelectedPersonaIds()
            );
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            // 用户不存在或其他参数错误
            String errorCode = e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (RuntimeException e) {
            // Coze 调用失败
            if (e.getMessage() != null && e.getMessage().startsWith("COZE_CALL_FAILED")) {
                logger.error("Coze API call failed", e);
                Map<String, Object> error = new HashMap<>();
                error.put("error", "COZE_CALL_FAILED");
                error.put("message", e.getMessage());
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error);
            }
            // 其他运行时异常
            logger.error("Unexpected error", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 发送群聊消息（SSE流式响应）
     * POST /api/chat/multi/stream
     * 每个persona完成后立即发送SSE事件
     */
    @PostMapping(value = "/multi/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendMultiMessageStream(@RequestBody ChatMultiRequest request) {
        // 参数校验
        if (request.getUserId() == null || request.getUserId().trim().isEmpty()) {
            SseEmitter emitter = new SseEmitter(5000L);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INVALID_REQUEST");
                errorData.put("message", "userId is required");
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data(objectMapper.writeValueAsString(errorData)));
                emitter.complete();
            } catch (Exception e) {
                logger.error("Failed to send error event", e);
                emitter.completeWithError(e);
            }
            return emitter;
        }

        if (request.getConversationId() == null || request.getConversationId().trim().isEmpty()) {
            SseEmitter emitter = new SseEmitter(5000L);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INVALID_REQUEST");
                errorData.put("message", "conversationId is required");
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data(objectMapper.writeValueAsString(errorData)));
                emitter.complete();
            } catch (Exception e) {
                logger.error("Failed to send error event", e);
                emitter.completeWithError(e);
            }
            return emitter;
        }

        if (request.getMessage() == null || request.getMessage().trim().isEmpty()) {
            SseEmitter emitter = new SseEmitter(5000L);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INVALID_REQUEST");
                errorData.put("message", "message is required");
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data(objectMapper.writeValueAsString(errorData)));
                emitter.complete();
            } catch (Exception e) {
                logger.error("Failed to send error event", e);
                emitter.completeWithError(e);
            }
            return emitter;
        }

        // 创建SSE Emitter，设置超时时间为5分钟
        SseEmitter emitter = new SseEmitter(300000L);
        
        // 设置完成和错误回调
        emitter.onCompletion(() -> {
            logger.info("SSE stream completed for userId={}, conversationId={}", 
                    request.getUserId(), request.getConversationId());
        });
        
        emitter.onError((ex) -> {
            logger.error("SSE stream error for userId={}, conversationId={}", 
                    request.getUserId(), request.getConversationId(), ex);
        });
        
        emitter.onTimeout(() -> {
            logger.warn("SSE stream timeout for userId={}, conversationId={}", 
                    request.getUserId(), request.getConversationId());
            emitter.complete();
        });

        // 调用service方法，异步处理
        try {
            chatService.sendGroupMessageStream(
                    request.getUserId(),
                    request.getConversationId(),
                    request.getMessage(),
                    request.getSelectedPersonaIds(),
                    emitter
            );
        } catch (Exception e) {
            logger.error("Failed to start group message stream", e);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INTERNAL_ERROR");
                errorData.put("message", e.getMessage());
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data(objectMapper.writeValueAsString(errorData)));
                emitter.complete();
            } catch (Exception ex) {
                logger.error("Failed to send error event", ex);
                emitter.completeWithError(ex);
            }
        }

        return emitter;
    }

    /**
     * 发送群聊消息（多个分身发言）
     * POST /api/chat/multi
     */
    @PostMapping(value = "/multi", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> sendMultiMessage(@RequestBody ChatMultiRequest request) {
        try {
            // 参数校验
            if (request.getUserId() == null || request.getUserId().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            if (request.getConversationId() == null || request.getConversationId().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "conversationId is required"));
            }

            if (request.getMessage() == null || request.getMessage().trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "message is required"));
            }

            // 调用 service
            ChatMultiResponse response = chatService.sendGroupMessage(
                    request.getUserId(),
                    request.getConversationId(),
                    request.getMessage(),
                    request.getSelectedPersonaIds()
            );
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
            logger.error("Failed to send multi message", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error sending multi message", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 获取历史消息
     * GET /api/chat/history?userId=...&conversationId=...&limit=100
     */
    @GetMapping(value = "/history", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getHistory(@RequestParam String userId,
                                        @RequestParam(required = false) String conversationId,
                                        @RequestParam(required = false, defaultValue = "100") Integer limit) {
        try {
            // 参数校验
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            // 调用 service（支持 conversationId）
            var messages = chatService.getHistory(userId, conversationId, limit);
            ChatHistoryResponse response = new ChatHistoryResponse(userId, messages);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            // 用户不存在
            String errorCode = e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error", e);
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

