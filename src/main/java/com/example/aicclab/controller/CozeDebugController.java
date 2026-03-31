package com.example.aicclab.controller;

import com.example.aicclab.coze.CozeApiException;
import com.example.aicclab.coze.CozeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/debug")
public class CozeDebugController {
    private static final Logger logger = LoggerFactory.getLogger(CozeDebugController.class);
    private final CozeClient cozeClient;

    public CozeDebugController(CozeClient cozeClient) {
        this.cozeClient = cozeClient;
    }

    @PostMapping(value = "/coze", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> debugCoze(@RequestBody Map<String, String> request) {
        try {
            String userId = request.get("userId");
            String message = request.get("message");

            if (userId == null || userId.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("userId is required"));
            }

            if (message == null || message.trim().isEmpty()) {
                return ResponseEntity.badRequest()
                        .body(createErrorResponse("message is required"));
            }

            logger.info("Debug Coze API call: userId={}, message={}", userId, message);

            String reply = cozeClient.sendChat(userId, message);

            Map<String, Object> response = new HashMap<>();
            response.put("reply", reply);

            return ResponseEntity.ok(response);

        } catch (CozeApiException e) {
            logger.error("Coze API error: status={}, body={}", e.getHttpStatus(), e.getResponseBody(), e);
            HttpStatus status = e.getHttpStatus() > 0 
                    ? HttpStatus.valueOf(e.getHttpStatus()) 
                    : HttpStatus.INTERNAL_SERVER_ERROR;
            return ResponseEntity.status(status)
                    .body(createErrorResponse("Coze API error: " + e.getMessage()));
        } catch (Exception e) {
            logger.error("Unexpected error in debug Coze endpoint", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse("Internal server error: " + e.getMessage()));
        }
    }

    private Map<String, Object> createErrorResponse(String message) {
        Map<String, Object> error = new HashMap<>();
        error.put("error", "error");
        error.put("message", message);
        return error;
    }
}

