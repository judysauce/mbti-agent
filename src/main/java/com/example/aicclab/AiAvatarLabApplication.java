package com.example.aicclab;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

@SpringBootApplication
public class AiAvatarLabApplication {
    private static final Logger logger = LoggerFactory.getLogger(AiAvatarLabApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(AiAvatarLabApplication.class, args);
    }
    
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        logger.info("=== Application Ready - Logging System Test ===");
        logger.info("Current working directory: {}", System.getProperty("user.dir"));
        logger.info("Log file location (from system property): {}", System.getProperty("logging.file.name"));
        logger.info("Active profile: {}", System.getProperty("spring.profiles.active", "default"));
        logger.info("=== Logging test completed - If you see this, logging is working ===");
    }
}

