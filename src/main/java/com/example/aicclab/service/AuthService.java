package com.example.aicclab.service;

import com.example.aicclab.entity.User;
import com.example.aicclab.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AuthService {
    private static final Logger logger = LoggerFactory.getLogger(AuthService.class);
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public String createAnonymousUser() {
        String userId = UUID.randomUUID().toString();
        User user = new User(userId);
        user = userRepository.save(user);
        
        logger.info("Created anonymous user: userId={}, id={}", userId, user.getId());
        return userId;
    }
    
    /**
     * 检查用户名是否存在
     */
    public boolean existsByUsername(String username) {
        return userRepository.existsByUsername(username);
    }
    
    /**
     * 注册用户
     */
    @Transactional
    public void register(String username, String password) {
        // 生成 userId（UUID）
        String userId = UUID.randomUUID().toString();
        
        // 加密密码
        String passwordHash = passwordEncoder.encode(password);
        
        // 创建用户
        User user = new User(userId);
        user.setUsername(username);
        user.setPasswordHash(passwordHash);
        user = userRepository.save(user);
        
        logger.info("Registered user: userId={}, username={}", userId, username);
    }
    
    /**
     * 登录验证
     * @return 验证成功返回 User，失败返回 null
     */
    public User login(String username, String password) {
        // 查找用户
        var userOpt = userRepository.findByUsername(username);
        if (userOpt.isEmpty()) {
            logger.warn("Login failed: user not found, username={}", username);
            return null;
        }
        
        User user = userOpt.get();
        
        // 验证密码
        if (user.getPasswordHash() == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            logger.warn("Login failed: invalid password, username={}", username);
            return null;
        }
        
        logger.info("Login successful: userId={}, username={}", user.getUserId(), username);
        return user;
    }
}

