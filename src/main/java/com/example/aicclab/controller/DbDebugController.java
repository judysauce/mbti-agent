package com.example.aicclab.controller;

import com.example.aicclab.entity.Message;
import com.example.aicclab.entity.User;
import com.example.aicclab.repository.MessageRepository;
import com.example.aicclab.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/debug/db")
public class DbDebugController {
    private static final Logger logger = LoggerFactory.getLogger(DbDebugController.class);
    private final UserRepository userRepository;
    private final MessageRepository messageRepository;

    public DbDebugController(UserRepository userRepository, MessageRepository messageRepository) {
        this.userRepository = userRepository;
        this.messageRepository = messageRepository;
    }

    /**
     * 创建一个 user（UUID），落库，返回 userId
     */
    @PostMapping(value = "/user", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createUser() {
        String userId = UUID.randomUUID().toString();
        User user = new User(userId);
        user = userRepository.save(user);
        
        logger.info("Created user: userId={}, id={}", userId, user.getId());
        
        Map<String, Object> response = new HashMap<>();
        response.put("userId", userId);
        response.put("id", user.getId());
        response.put("createdAt", user.getCreatedAt());
        
        return ResponseEntity.ok(response);
    }

    /**
     * 落库一条 message，返回 message id
     * Body: { "userId": "...", "role": "user", "content": "hi" }
     */
    @PostMapping(value = "/message", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createMessage(@RequestBody Map<String, String> request) {
        String userId = request.get("userId");
        String role = request.get("role");
        String content = request.get("content");
        String personaId = request.get("personaId"); // 可选

        if (userId == null || userId.trim().isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(createErrorResponse("userId is required"));
        }

        if (role == null || role.trim().isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(createErrorResponse("role is required"));
        }

        if (content == null || content.trim().isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(createErrorResponse("content is required"));
        }

        Message message = new Message(userId, null, personaId, role, content);
        message = messageRepository.save(message);

        logger.info("Created message: id={}, userId={}, role={}, content_length={}", 
                message.getId(), userId, role, content.length());

        Map<String, Object> response = new HashMap<>();
        response.put("id", message.getId());
        response.put("userId", message.getUserId());
        response.put("personaId", message.getPersonaId());
        response.put("role", message.getRole());
        response.put("content", message.getContent());
        response.put("createdAt", message.getCreatedAt());

        return ResponseEntity.ok(response);
    }

    /**
     * 列出当前数据库中所有用户
     * GET /api/debug/db/users
     */
    @GetMapping(value = "/users", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> getAllUsers() {
        List<User> users = userRepository.findAll();

        logger.info("Retrieved all users, count={}", users.size());

        List<Map<String, Object>> userList = users.stream()
                .map(user -> {
                    Map<String, Object> userMap = new HashMap<>();
                    userMap.put("userId", user.getUserId());
                    userMap.put("createdAt", user.getCreatedAt());
                    return userMap;
                })
                .toList();

        Map<String, Object> response = new HashMap<>();
        response.put("users", userList);

        return ResponseEntity.ok(response);
    }

    /**
     * 返回该 user 的消息列表（按 createdAt 升序）
     * GET /api/debug/db/messages?userId=...
     */
    @GetMapping(value = "/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> getMessages(@RequestParam String userId) {
        List<Message> messages = messageRepository.findByUserIdOrderByCreatedAtAsc(userId);

        logger.info("Retrieved messages for userId={}, count={}", userId, messages.size());

        Map<String, Object> response = new HashMap<>();
        response.put("userId", userId);
        response.put("count", messages.size());
        response.put("messages", messages);

        return ResponseEntity.ok(response);
    }

    private Map<String, Object> createErrorResponse(String message) {
        Map<String, Object> error = new HashMap<>();
        error.put("error", "error");
        error.put("message", message);
        return error;
    }
}

