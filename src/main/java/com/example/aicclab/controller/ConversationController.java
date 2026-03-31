package com.example.aicclab.controller;

import com.example.aicclab.dto.ConversationCreateRequest;
import com.example.aicclab.dto.ConversationDTO;
import com.example.aicclab.service.ConversationService;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.PathVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {
    private static final Logger logger = LoggerFactory.getLogger(ConversationController.class);
    private final ConversationService conversationService;
    private final com.example.aicclab.service.ChatService chatService;

    public ConversationController(ConversationService conversationService, 
                                 com.example.aicclab.service.ChatService chatService) {
        this.conversationService = conversationService;
        this.chatService = chatService;
    }

    /**
     * 创建新会话
     * POST /api/conversations
     * 从 session 获取 userId
     */
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> createConversation(@RequestBody ConversationCreateRequest request, HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 从 request 获取 type 和 personaIds
            String type = request.getType();
            List<String> personaIds = request.getPersonaIds();

            var conversation = conversationService.createConversation(userId, type, personaIds);
            
            // 返回简化的响应，只包含 conversationId
            Map<String, Object> response = new HashMap<>();
            response.put("conversationId", conversation.getConversationId());
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error creating conversation", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 获取会话列表
     * GET /api/conversations
     * 从 session 获取 userId
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getConversations(HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            List<ConversationDTO> conversations = conversationService.getConversationsByUserId(userId);
            // 直接返回数组，不包装在 ConversationListResponse 中
            return ResponseEntity.ok(conversations);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error getting conversations", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 获取单个会话信息
     * GET /api/conversations/{id}
     * 从 session 获取 userId
     */
    @GetMapping(value = "/{conversationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getConversation(@PathVariable String conversationId, HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 获取会话（会校验 userId 匹配）
            var conversation = conversationService.getConversation(userId, conversationId);
            
            // 构建响应，包含 type 和 personaIds
            String type = conversation.getType();
            List<String> personaIds = null;
            
            if (conversation.getPersonaIds() != null && !conversation.getPersonaIds().isEmpty()) {
                String idsStr = conversation.getPersonaIds();
                if (idsStr.startsWith("[")) {
                    try {
                        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                        @SuppressWarnings("unchecked")
                        List<String> parsedIds = mapper.readValue(idsStr, java.util.List.class);
                        personaIds = parsedIds;
                    } catch (Exception e) {
                        personaIds = java.util.Arrays.asList(idsStr.split(","));
                    }
                } else {
                    personaIds = java.util.Arrays.asList(idsStr.split(","));
                }
            }
            
            // 如果从 Session 获取更准确的信息
            var singleSessionOpt = conversationService.getSingleChatSession(userId, conversationId);
            if (singleSessionOpt.isPresent()) {
                type = "single";
                personaIds = List.of(singleSessionOpt.get().getLockedPersonaId());
            } else {
                var groupSessionOpt = conversationService.getGroupChatSession(userId, conversationId);
                if (groupSessionOpt.isPresent()) {
                    type = "group";
                    String lockedIds = groupSessionOpt.get().getLockedPersonaIds();
                    if (lockedIds != null && !lockedIds.isEmpty()) {
                        if (lockedIds.startsWith("[")) {
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                @SuppressWarnings("unchecked")
                                List<String> parsedIds = mapper.readValue(lockedIds, java.util.List.class);
                                personaIds = parsedIds;
                            } catch (Exception e) {
                                personaIds = java.util.Arrays.asList(lockedIds.split(","));
                            }
                        } else {
                            personaIds = java.util.Arrays.asList(lockedIds.split(","));
                        }
                    }
                }
            }
            
            Map<String, Object> response = new HashMap<>();
            response.put("conversationId", conversation.getConversationId());
            response.put("type", type);
            response.put("title", conversation.getTitle());
            response.put("personaIds", personaIds != null ? personaIds : java.util.Collections.emptyList());
            
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND") 
                    ? "CONVERSATION_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error getting conversation", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 获取会话的消息列表
     * GET /api/conversations/{id}/messages
     * 从 session 获取 userId
     */
    @GetMapping(value = "/{conversationId}/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getConversationMessages(@PathVariable String conversationId, HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            // 校验会话存在且属于该用户
            conversationService.getConversation(userId, conversationId);
            
            // 获取消息列表
            var messages = conversationService.getConversationMessages(userId, conversationId);
            
            return ResponseEntity.ok(messages);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND") 
                    ? "CONVERSATION_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error getting conversation messages", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 发送消息到会话
     * POST /api/conversations/{id}/send
     * 从 session 获取 userId，根据会话 type 调用单聊或群聊
     */
    @PostMapping(value = "/{conversationId}/send", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> sendMessageToConversation(
            @PathVariable String conversationId,
            @RequestBody Map<String, String> request,
            HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(createErrorResponse("UNAUTHORIZED", "未登录"));
            }

            String message = request.get("message");
            if (message == null || message.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "message is required"));
            }

            // 获取会话信息（会校验 userId 匹配）
            var conversation = conversationService.getConversation(userId, conversationId);
            String type = conversation.getType();
            
            // 获取 personaIds（从 conversation 或 session）
            List<String> personaIds = null;
            if (conversation.getPersonaIds() != null && !conversation.getPersonaIds().isEmpty()) {
                String idsStr = conversation.getPersonaIds();
                if (idsStr.startsWith("[")) {
                    try {
                        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                        @SuppressWarnings("unchecked")
                        List<String> parsedIds = mapper.readValue(idsStr, java.util.List.class);
                        personaIds = parsedIds;
                    } catch (Exception e) {
                        personaIds = java.util.Arrays.asList(idsStr.split(","));
                    }
                } else {
                    personaIds = java.util.Arrays.asList(idsStr.split(","));
                }
            }
            
            // 如果从 Session 获取更准确的信息
            var singleSessionOpt = conversationService.getSingleChatSession(userId, conversationId);
            if (singleSessionOpt.isPresent()) {
                type = "single";
                personaIds = List.of(singleSessionOpt.get().getLockedPersonaId());
            } else {
                var groupSessionOpt = conversationService.getGroupChatSession(userId, conversationId);
                if (groupSessionOpt.isPresent()) {
                    type = "group";
                    String lockedIds = groupSessionOpt.get().getLockedPersonaIds();
                    if (lockedIds != null && !lockedIds.isEmpty()) {
                        if (lockedIds.startsWith("[")) {
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                                @SuppressWarnings("unchecked")
                                List<String> parsedIds = mapper.readValue(lockedIds, java.util.List.class);
                                personaIds = parsedIds;
                            } catch (Exception e) {
                                personaIds = java.util.Arrays.asList(lockedIds.split(","));
                            }
                        } else {
                            personaIds = java.util.Arrays.asList(lockedIds.split(","));
                        }
                    }
                }
            }

            // 根据 type 调用不同的服务
            Map<String, Object> response = new HashMap<>();
            
            if ("single".equals(type) && personaIds != null && personaIds.size() == 1) {
                // 单聊
                var sendResponse = chatService.sendMessage(
                    userId, conversationId, message, "single", personaIds
                );
                
                response.put("type", "single");
                List<Map<String, Object>> messages = new java.util.ArrayList<>();
                Map<String, Object> msg = new HashMap<>();
                msg.put("role", "assistant");
                msg.put("personaId", personaIds.get(0));
                msg.put("content", sendResponse.getReply());
                msg.put("timestamp", sendResponse.getTimestamp() != null ? sendResponse.getTimestamp().toString() : java.time.LocalDateTime.now().toString());
                messages.add(msg);
                response.put("messages", messages);
            } else if ("group".equals(type) && personaIds != null && personaIds.size() >= 2) {
                // 群聊
                var multiResponse = chatService.sendGroupMessage(
                    userId, conversationId, message, personaIds
                );
                
                response.put("type", "group");
                List<Map<String, Object>> messages = new java.util.ArrayList<>();
                if (multiResponse.getReplies() != null) {
                    for (var reply : multiResponse.getReplies()) {
                        Map<String, Object> msg = new HashMap<>();
                        msg.put("role", "assistant");
                        msg.put("personaId", reply.getPersonaId());
                        msg.put("content", reply.getContent());
                        msg.put("timestamp", reply.getTimestamp() != null ? reply.getTimestamp().toString() : java.time.LocalDateTime.now().toString());
                        messages.add(msg);
                    }
                }
                response.put("messages", messages);
            } else {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_CONVERSATION_TYPE", "会话类型无效或 personaIds 缺失"));
            }
            
            // 更新 conversation.updatedAt
            conversationService.updateLastMessageAt(userId, conversationId);
            
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage() != null && e.getMessage().contains("CONVERSATION_NOT_FOUND") 
                    ? "CONVERSATION_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error sending message", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    /**
     * 流式发送消息到会话（SSE）
     * POST /api/conversations/{id}/send/stream
     * 从 session 获取 userId，根据会话 type 调用单聊或群聊
     */
    @PostMapping(value = "/{conversationId}/send/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendMessageStream(
            @PathVariable String conversationId,
            @RequestBody Map<String, String> request,
            HttpSession session) {
        try {
            String userId = (String) session.getAttribute("userId");
            if (userId == null || userId.trim().isEmpty()) {
                SseEmitter emitter = new SseEmitter(1000L);
                try {
                    Map<String, Object> errorData = new HashMap<>();
                    errorData.put("error", "UNAUTHORIZED");
                    errorData.put("message", "未登录");
                    emitter.send(SseEmitter.event().name("error").data(errorData));
                } catch (Exception e) {
                    logger.error("Failed to send error event", e);
                }
                emitter.complete();
                return emitter;
            }

            String message = request.get("message");
            if (message == null || message.trim().isEmpty()) {
                SseEmitter emitter = new SseEmitter(1000L);
                try {
                    Map<String, Object> errorData = new HashMap<>();
                    errorData.put("error", "INVALID_REQUEST");
                    errorData.put("message", "message is required");
                    emitter.send(SseEmitter.event().name("error").data(errorData));
                } catch (Exception e) {
                    logger.error("Failed to send error event", e);
                }
                emitter.complete();
                return emitter;
            }

            // 创建 SSE Emitter（超时时间 10 分钟）
            SseEmitter emitter = new SseEmitter(TimeUnit.MINUTES.toMillis(10));
            
            // 设置完成和超时回调
            emitter.onCompletion(() -> logger.debug("SSE stream completed: userId={}, conversationId={}", userId, conversationId));
            emitter.onTimeout(() -> {
                logger.warn("SSE stream timeout: userId={}, conversationId={}", userId, conversationId);
                emitter.complete();
            });
            emitter.onError((ex) -> {
                logger.error("SSE stream error: userId={}, conversationId={}", userId, conversationId, ex);
                emitter.completeWithError(ex);
            });

            // 调用流式服务
            chatService.sendMessageStream(userId, conversationId, message, emitter);
            
            return emitter;

        } catch (Exception e) {
            logger.error("Unexpected error creating SSE stream", e);
            SseEmitter emitter = new SseEmitter(1000L);
            try {
                Map<String, Object> errorData = new HashMap<>();
                errorData.put("error", "INTERNAL_ERROR");
                errorData.put("message", e.getMessage());
                emitter.send(SseEmitter.event().name("error").data(errorData));
            } catch (Exception ex) {
                logger.error("Failed to send error event", ex);
            }
            emitter.complete();
            return emitter;
        }
    }

    /**
     * 删除会话
     * DELETE /api/conversations?userId=...&conversationId=...
     */
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> deleteConversation(@RequestParam String userId, @RequestParam String conversationId) {
        try {
            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "userId is required"));
            }

            if (conversationId == null || conversationId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("INVALID_REQUEST", "conversationId is required"));
            }

            conversationService.deleteConversation(userId, conversationId);
            
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("message", "Conversation deleted successfully");
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            String errorCode = e.getMessage().startsWith("CONVERSATION_NOT_FOUND") ? "CONVERSATION_NOT_FOUND" : 
                              e.getMessage().startsWith("USER_NOT_FOUND") ? "USER_NOT_FOUND" : "INVALID_REQUEST";
            logger.warn("Invalid request: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(createErrorResponse(errorCode, e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error deleting conversation", e);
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

