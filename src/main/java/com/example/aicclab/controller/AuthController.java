package com.example.aicclab.controller;

import com.example.aicclab.dto.AnonymousAuthResponse;
import com.example.aicclab.dto.AuthResponse;
import com.example.aicclab.dto.LoginRequest;
import com.example.aicclab.dto.RegisterRequest;
import com.example.aicclab.service.AuthService;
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
@RequestMapping("/api/auth")
public class AuthController {
    private static final Logger logger = LoggerFactory.getLogger(AuthController.class);
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }
    
    
    /**
     * 注册
     * POST /api/auth/register
     */
    @PostMapping(value = "/register", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AuthResponse> register(@RequestBody RegisterRequest request) {
        try {
            // 验证输入
            if (request.getUsername() == null || request.getUsername().trim().length() < 3) {
                return ResponseEntity.badRequest()
                    .body(AuthResponse.error("INVALID_REQUEST", "用户名至少3个字符"));
            }
            if (request.getPassword() == null || request.getPassword().length() < 6) {
                return ResponseEntity.badRequest()
                    .body(AuthResponse.error("INVALID_REQUEST", "密码至少6个字符"));
            }
            
            // 检查用户名是否已存在
            if (authService.existsByUsername(request.getUsername().trim())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(AuthResponse.error("USERNAME_EXISTS", "用户名已存在"));
            }
            
            // 注册用户
            authService.register(request.getUsername().trim(), request.getPassword());
            
            return ResponseEntity.ok(new AuthResponse(true));
        } catch (Exception e) {
            logger.error("Failed to register user", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(AuthResponse.error("REGISTER_FAILED", e.getMessage()));
        }
    }
    
    /**
     * 登录
     * POST /api/auth/login
     */
    @PostMapping(value = "/login", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AuthResponse> login(@RequestBody LoginRequest request, HttpSession session) {
        logger.info("POST /api/auth/login - username={}", request != null ? request.getUsername() : "null");
        try {
            // 验证输入
            if (request.getUsername() == null || request.getUsername().trim().isEmpty()) {
                logger.warn("POST /api/auth/login - Invalid request: username is empty");
                return ResponseEntity.badRequest()
                    .body(AuthResponse.error("INVALID_REQUEST", "用户名不能为空"));
            }
            if (request.getPassword() == null || request.getPassword().isEmpty()) {
                logger.warn("POST /api/auth/login - Invalid request: password is empty");
                return ResponseEntity.badRequest()
                    .body(AuthResponse.error("INVALID_REQUEST", "密码不能为空"));
            }
            
            // 验证用户名和密码
            com.example.aicclab.entity.User user = authService.login(
                request.getUsername().trim(), 
                request.getPassword()
            );
            
            if (user == null) {
                logger.warn("POST /api/auth/login - Invalid credentials: username={}", request.getUsername());
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthResponse.error("INVALID_CREDENTIALS", "用户名或密码错误"));
            }
            
            // 设置 session
            session.setAttribute("userId", user.getUserId());
            session.setAttribute("username", user.getUsername());
            
            logger.info("POST /api/auth/login - Success: userId={}, username={}, sessionId={}", 
                user.getUserId(), user.getUsername(), session.getId());
            
            return ResponseEntity.ok(new AuthResponse(true, user.getUserId(), user.getUsername()));
        } catch (Exception e) {
            logger.error("POST /api/auth/login - Failed: username={}", request != null ? request.getUsername() : "null", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(AuthResponse.error("LOGIN_FAILED", e.getMessage()));
        }
    }
    
    /**
     * 获取当前登录用户信息
     * GET /api/auth/me
     */
    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AuthResponse> getCurrentUser(HttpSession session) {
        String userId = (String) session.getAttribute("userId");
        String username = (String) session.getAttribute("username");
        
        logger.info("GET /api/auth/me - userId={}, username={}", userId, username);
        
        if (userId == null) {
            logger.warn("GET /api/auth/me - Unauthorized: no userId in session");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(AuthResponse.error("UNAUTHORIZED", "未登录"));
        }
        
        logger.info("GET /api/auth/me - Success: userId={}, username={}", userId, username);
        return ResponseEntity.ok(new AuthResponse(true, userId, username));
    }
    
    /**
     * 登出
     * POST /api/auth/logout
     */
    @PostMapping(value = "/logout", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AuthResponse> logout(HttpSession session) {
        try {
            session.invalidate();
            return ResponseEntity.ok(new AuthResponse(true));
        } catch (Exception e) {
            logger.error("Failed to logout", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(AuthResponse.error("LOGOUT_FAILED", e.getMessage()));
        }
    }

    /**
     * 创建匿名用户
     * POST /api/auth/anonymous
     */
    @PostMapping(value = "/anonymous", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> createAnonymousUser() {
        try {
            String userId = authService.createAnonymousUser();
            AnonymousAuthResponse response = new AnonymousAuthResponse(userId);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            logger.error("Failed to create anonymous user", e);
            Map<String, Object> error = new HashMap<>();
            error.put("error", "CREATE_USER_FAILED");
            error.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
        }
    }
}

