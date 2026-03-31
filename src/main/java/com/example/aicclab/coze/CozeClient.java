package com.example.aicclab.coze;

import com.example.aicclab.config.CozeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import io.netty.resolver.DefaultAddressResolverGroup;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Component
public class CozeClient {
    private static final Logger logger = LoggerFactory.getLogger(CozeClient.class);
    private final WebClient webClient;
    private final CozeProperties cozeProperties;
    private final ObjectMapper objectMapper;

    public CozeClient(CozeProperties cozeProperties) {
        this.cozeProperties = cozeProperties;
        this.objectMapper = new ObjectMapper();
        
        // 配置 HTTP 客户端，优化 DNS 解析和连接
        ConnectionProvider connectionProvider = ConnectionProvider.builder("coze-client")
                .maxConnections(50)
                .pendingAcquireTimeout(Duration.ofSeconds(30))
                .evictInBackground(Duration.ofSeconds(120))
                .build();
        
        HttpClient httpClient = HttpClient.create(connectionProvider)
                .resolver(DefaultAddressResolverGroup.INSTANCE) // 使用默认 DNS 解析器
                .responseTimeout(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()))
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 30000) // 连接超时 30 秒
                .doOnConnected(conn -> {
                    logger.debug("Connected to Coze API: {}", cozeProperties.getBaseUrl());
                });
        
        // 验证API密钥是否配置
        String apiKey = cozeProperties.getApiKey();
        if (apiKey == null || apiKey.trim().isEmpty() || apiKey.equals("your_api_key_here")) {
            logger.error("Coze API key is not configured! Please set COZE_API_KEY environment variable or configure it in application-prod.yml");
            throw new IllegalStateException("Coze API key is not configured. Please set COZE_API_KEY environment variable.");
        }
        
        // 记录API密钥配置状态（不输出完整密钥，只输出前4个和后4个字符）
        String apiKeyPreview = apiKey.length() > 8 
                ? apiKey.substring(0, 4) + "..." + apiKey.substring(apiKey.length() - 4)
                : "***";
        logger.info("CozeClient initialized with baseUrl: {}, apiKey configured: {}", 
                    cozeProperties.getBaseUrl(), apiKeyPreview);
        
        this.webClient = WebClient.builder()
                .baseUrl(cozeProperties.getBaseUrl())
                .clientConnector(new org.springframework.http.client.reactive.ReactorClientHttpConnector(httpClient))
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /**
     * 调用 Coze 工作流生成单个人格
     *
     * @param coreProfileJson core_profile 的 JSON 字符串
     * @param targetMbti 目标 MBTI 类型
     * @return Coze 返回的完整响应（包含 data 字段）
     * @throws CozeApiException 当 API 调用失败时抛出
     */
    public String runWorkflow(String coreProfileJson, String targetMbti) {
        try {
            // 构建请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("workflow_id", cozeProperties.getWorkflowId());
            
            Map<String, String> parameters = new HashMap<>();
            parameters.put("core_profile", coreProfileJson);
            parameters.put("target_mbti", targetMbti);
            requestBody.put("parameters", parameters);
            
            logger.debug("Calling Coze workflow: workflowId={}, targetMbti={}", 
                        cozeProperties.getWorkflowId(), targetMbti);
            
            // 发送 POST 请求到 /v1/workflow/run
            String response = webClient.post()
                    .uri("/v1/workflow/run")
                    .body(BodyInserters.fromValue(requestBody))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()));
            
            if (response == null || response.trim().isEmpty()) {
                throw new CozeApiException(0, "", "Empty response from Coze workflow API");
            }
            
            logger.debug("Coze workflow API response received, length: {}", response.length());
            
            // 解析响应，提取 data 字段
            JsonNode responseNode;
            try {
                responseNode = objectMapper.readTree(response);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new CozeApiException(0, response, "Failed to parse workflow API response JSON: " + e.getMessage(), e);
            }
            
            // 检查 code 字段
            if (responseNode.has("code")) {
                int code = responseNode.get("code").asInt();
                if (code != 0) {
                    String msg = responseNode.has("msg") ? responseNode.get("msg").asText() : "Unknown error";
                    throw new CozeApiException(code, response, "Coze workflow API returned error code: " + code + ", msg: " + msg);
                }
            }
            
            // 提取 data 字段（是 JSON 字符串）
            if (!responseNode.has("data")) {
                throw new CozeApiException(0, response, "Response does not contain 'data' field");
            }
            
            String dataStr = responseNode.get("data").asText();
            logger.debug("Extracted data field from workflow response, length: {}", dataStr.length());
            
            return dataStr;
            
        } catch (Exception e) {
            logger.error("Failed to call Coze workflow API: {}", e.getMessage(), e);
            if (e instanceof CozeApiException) {
                throw e;
            }
            throw new CozeApiException(0, "", "Failed to call Coze workflow API: " + e.getMessage(), e);
        }
    }

    /**
     * 调用 Coze 工作流生成头像
     *
     * @param personaCardJson persona_card 的 JSON 字符串
     * @param modelType 模型类型（如"通用"、"卡通"、"像素卡片"）
     * @param imageUrl 参考图片URL（可选，如果提供则参考该图片生成）
     * @return 头像图片URL
     * @throws CozeApiException 当 API 调用失败时抛出
     */
    public String generateAvatar(String personaCardJson, String modelType, String imageUrl) {
        try {
            // 构建请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("workflow_id", cozeProperties.getAvatarWorkflowId());
            
            Map<String, String> parameters = new HashMap<>();
            parameters.put("persona_card", personaCardJson);
            parameters.put("model_type", modelType != null ? modelType : "通用");
            // 如果提供了参考图URL，添加到参数中
            if (imageUrl != null && !imageUrl.trim().isEmpty()) {
                parameters.put("image_url", imageUrl.trim());
            }
            requestBody.put("parameters", parameters);
            
            logger.info("=== Coze Avatar Workflow API Call ===");
            logger.info("workflowId={}", cozeProperties.getAvatarWorkflowId());
            logger.info("model_type={}", modelType != null ? modelType : "通用");
            logger.info("image_url={}", imageUrl != null && !imageUrl.trim().isEmpty() ? imageUrl : "null");
            logger.info("persona_card length={} characters", personaCardJson.length());
            logger.debug("persona_card content: {}", personaCardJson);
            logger.debug("Full request body: {}", requestBody);
            
            // 发送 POST 请求到 /v1/workflow/run
            String response = webClient.post()
                    .uri("/v1/workflow/run")
                    .body(BodyInserters.fromValue(requestBody))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()));
            
            if (response == null || response.trim().isEmpty()) {
                throw new CozeApiException(0, "", "Empty response from Coze avatar workflow API");
            }
            
            logger.debug("Coze avatar workflow API response received, length: {}", response.length());
            
            // 解析响应，提取 data 字段
            JsonNode responseNode;
            try {
                responseNode = objectMapper.readTree(response);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new CozeApiException(0, response, "Failed to parse avatar workflow API response JSON: " + e.getMessage(), e);
            }
            
            // 检查 code 字段
            if (responseNode.has("code")) {
                int code = responseNode.get("code").asInt();
                if (code != 0) {
                    String msg = responseNode.has("msg") ? responseNode.get("msg").asText() : "Unknown error";
                    throw new CozeApiException(code, response, "Coze avatar workflow API returned error code: " + code + ", msg: " + msg);
                }
            }
            
            // 提取 data 字段（是 JSON 字符串）
            if (!responseNode.has("data")) {
                throw new CozeApiException(0, response, "Response does not contain 'data' field");
            }
            
            String dataStr = responseNode.get("data").asText();
            logger.debug("Extracted data field from avatar workflow response, length: {}", dataStr.length());
            
            // 解析 data 字段（是 JSON 字符串，包含 image_url）
            JsonNode dataNode;
            try {
                dataNode = objectMapper.readTree(dataStr);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new CozeApiException(0, response, "Failed to parse data JSON string: " + e.getMessage(), e);
            }
            
            // 提取 image_url
            if (!dataNode.has("image_url")) {
                throw new CozeApiException(0, response, "Response data does not contain 'image_url' field");
            }
            
            String generatedImageUrl = dataNode.get("image_url").asText();
            logger.info("Successfully extracted image_url from avatar workflow response: {}", generatedImageUrl);
            
            return generatedImageUrl;
            
        } catch (Exception e) {
            logger.error("Failed to call Coze avatar workflow API: {}", e.getMessage(), e);
            if (e instanceof CozeApiException) {
                throw e;
            }
            throw new CozeApiException(0, "", "Failed to call Coze avatar workflow API: " + e.getMessage(), e);
        }
    }

    /**
     * 发送聊天消息到 Coze API，处理流式响应并返回完整文本
     *
     * @param userId  用户ID
     * @param message 用户消息
     * @return Coze 返回的完整回复文本
     * @throws CozeApiException 当 API 调用失败时抛出
     */
    public String sendChat(String userId, String message) {
        return sendChat(userId, message, false);
    }

    /**
     * 发送聊天消息到 Coze API，处理流式响应并返回完整文本
     *
     * @param userId  用户ID
     * @param message 用户消息
     * @param returnFullResponse 如果为 true，返回完整响应（用于群聊等需要解析 JSON 的场景）
     * @return Coze 返回的完整回复文本
     * @throws CozeApiException 当 API 调用失败时抛出
     */
    public String sendChat(String userId, String message, boolean returnFullResponse) {
        try {
            // 构建请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("bot_id", cozeProperties.getBotId());
            requestBody.put("user_id", userId);

            Map<String, String> userMessage = new HashMap<>();
            userMessage.put("role", "user");
            userMessage.put("content", message);
            userMessage.put("content_type", "text");

            requestBody.put("additional_messages", new Object[]{userMessage});

            // 始终使用流式模式（stream=true），因为非流式模式只返回执行状态，不返回工作流输出
            requestBody.put("stream", true);
            
            logger.debug("Sending request to Coze API: botId={}, userId={}, stream=true, returnFullResponse={}",
                    cozeProperties.getBotId(), userId, returnFullResponse);

            // 流式模式：处理 SSE 格式响应
            // 使用覆盖式最终答案策略：只保留最完整的 answer
            String bestAnswer = "";

            // 使用 DataBuffer 接收流式数据，等待流完全结束后再处理
            // 改进：使用 StringBuilder 累积所有 DataBuffer，确保完整接收
            String fullResponse = webClient.post()
                    .uri("/v3/chat")
                    .body(BodyInserters.fromValue(requestBody))
                    .retrieve()
                    .onStatus(status -> status.isError(), response -> {
                        return response.bodyToMono(String.class)
                                .flatMap(body -> {
                                    logger.error("Coze API error response: status={}, body={}", response.statusCode(), body);
                                    return reactor.core.publisher.Mono.error(
                                            new CozeApiException(response.statusCode().value(), body, 
                                                    "Coze API returned error: " + response.statusCode()));
                                });
                    })
                    .bodyToFlux(DataBuffer.class)
                    .timeout(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()))
                    .reduce(new StringBuilder(), (sb, dataBuffer) -> {
                        // 累积每个 DataBuffer 的内容
                        byte[] bytes = new byte[dataBuffer.readableByteCount()];
                        dataBuffer.read(bytes);
                        DataBufferUtils.release(dataBuffer);
                        sb.append(new String(bytes, StandardCharsets.UTF_8));
                        return sb;
                    })
                    .map(StringBuilder::toString)
                    .block(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()));

            if (fullResponse == null || fullResponse.isEmpty()) {
                logger.warn("Empty response from Coze API");
                return "";
            }

            // 记录原始响应（用于调试，只记录前500字符）
            String preview = fullResponse.length() > 500 
                    ? fullResponse.substring(0, 500) + "..." 
                    : fullResponse;
            logger.info("Coze API streaming response preview: {}", preview);

            // 检查是否是错误响应（Coze API 错误响应格式：{"code":xxx,"msg":"..."}）
            try {
                JsonNode firstLineJson = objectMapper.readTree(fullResponse.split("\n")[0].trim());
                if (firstLineJson.has("code")) {
                    int code = firstLineJson.get("code").asInt();
                    String msg = firstLineJson.has("msg") ? firstLineJson.get("msg").asText() : "Unknown error";
                    logger.error("Coze API returned error: code={}, msg={}", code, msg);
                    throw new CozeApiException(400, fullResponse, "Coze API error: " + msg);
                }
            } catch (CozeApiException e) {
                throw e;
            } catch (Exception e) {
                // 如果不是 JSON 或解析失败，继续正常处理流程
                logger.trace("First line is not an error response, continuing normal processing");
            }

            // 按行处理响应
            String[] lines = fullResponse.split("\n");
            logger.debug("Total lines received: {}", lines.length);
            
            for (String line : lines) {
                // 空行忽略
                if (line == null || line.trim().isEmpty()) {
                    continue;
                }

                String trimmed = line.trim();
                
                // event: 开头的行忽略
                if (trimmed.startsWith("event:")) {
                    continue;
                }
                
                // 只处理 data: 开头的行
                if (!trimmed.startsWith("data:")) {
                    continue;
                }
                
                // 去掉 data: 前缀并 trim
                String jsonStr = trimmed.substring(5).trim();
                
                // 检查是否是错误响应
                try {
                    JsonNode errorCheck = objectMapper.readTree(jsonStr);
                    if (errorCheck.has("code")) {
                        int code = errorCheck.get("code").asInt();
                        String msg = errorCheck.has("msg") ? errorCheck.get("msg").asText() : "Unknown error";
                        logger.error("Coze API returned error in line: code={}, msg={}", code, msg);
                        throw new CozeApiException(400, fullResponse, "Coze API error: " + msg);
                    }
                } catch (CozeApiException e) {
                    throw e;
                } catch (Exception e) {
                    // JSON 解析失败，继续处理
                }
                
                // 解析外层 JSON
                JsonNode outer;
                try {
                    outer = objectMapper.readTree(jsonStr);
                } catch (Exception e) {
                    logger.debug("Failed to parse outer JSON: {}", jsonStr);
                    continue;
                }
                
                // 强过滤：必须满足 role == "assistant" 且 content_type == "text"
                if (!outer.has("role") || !"assistant".equals(outer.get("role").asText())) {
                    logger.debug("Skipped non-assistant role: {}", outer.has("role") ? outer.get("role").asText() : "missing");
                    continue;
                }
                
                if (!outer.has("content_type") || !"text".equals(outer.get("content_type").asText())) {
                    logger.debug("Skipped non-text content_type: {}", 
                            outer.has("content_type") ? outer.get("content_type").asText() : "missing");
                    continue;
                }
                
                // 获取 type 和 content
                String type = outer.has("type") ? outer.get("type").asText() : "";
                String content = outer.has("content") ? outer.get("content").asText() : "";
                
                logger.debug("Processing outer JSON: type={}, role={}, content_length={}", 
                        type, outer.get("role").asText(), content.length());
                
                // 只允许处理两种 outer.type：answer 或 final_answer（覆盖式策略）
                if ("answer".equals(type) || "final_answer".equals(type)) {
                    // type == "answer" 或 "final_answer"，采用覆盖式最终答案策略
                    if (content != null && !content.isEmpty()) {
                        String chunk = content;
                        String normChunk = normalize(chunk);
                        
                        // 若 normChunk.length() < 5 则忽略
                        if (normChunk.length() < 5) {
                            logger.debug("Skipped answer chunk (too short): length={}", normChunk.length());
                            continue;
                        }
                        
                        String normBest = normalize(bestAnswer);
                        
                        // 如果 normChunk.length() >= normBest.length()，用 chunk 覆盖 bestAnswer
                        if (normChunk.length() >= normBest.length()) {
                            logger.debug("Updating bestAnswer: old_length={}, new_length={}", 
                                    normBest.length(), normChunk.length());
                            bestAnswer = chunk; // 保留原 chunk（保留原标点与换行）
                        } else if (normBest.length() > 0 && (normChunk.contains(normBest) || normBest.startsWith(normChunk))) {
                            // 可选增强：如果 normChunk 包含 normBest 的大部分，或 normBest 以 normChunk 开头，也允许覆盖
                            // 这表示新 chunk 是更完整的版本
                            logger.debug("Updating bestAnswer (chunk contains best or best starts with chunk): old_length={}, new_length={}", 
                                    normBest.length(), normChunk.length());
                            bestAnswer = chunk;
                        } else {
                            logger.debug("Skipped answer chunk (shorter or not containing best): chunk_length={}, best_length={}", 
                                    normChunk.length(), normBest.length());
                        }
                    }
                } else if ("verbose".equals(type)) {
                    // type == "verbose"，解析内层 JSON
                    if (content != null && !content.isEmpty()) {
                        try {
                            JsonNode inner = objectMapper.readTree(content);
                            String msgType = inner.has("msg_type") ? inner.get("msg_type").asText() : "";
                            
                            if ("generate_answer_finish".equals(msgType)) {
                                logger.debug("Finish encountered, stop processing");
                                break; // 立刻停止处理，绝不拼接
                            }
                            // 其它 verbose 事件一律忽略，绝不拼接
                            logger.debug("Ignored verbose event: msg_type={}", msgType);
                        } catch (Exception e) {
                            logger.debug("Failed to parse inner JSON from verbose content: {}", content);
                            // 解析失败，忽略，绝不拼接
                        }
                    }
                } else {
                    // 其它任何 outer.type 都不得拼接到 reply
                    logger.debug("Ignored non-answer type: {}", type);
                }
            }

            // 如果 returnFullResponse 为 true，返回完整响应（用于人格生成等需要完整 JSON 的场景）
            if (returnFullResponse) {
                // 策略：累积所有 answer/final_answer 类型的 content，拼接成完整文本
                // 如果提取的内容为空或太短，返回原始响应（可能包含 JSON code block）
                StringBuilder fullAnswer = new StringBuilder();
                String[] responseLines = fullResponse.split("\n");
                
                logger.debug("Processing full response mode, total lines: {}", responseLines.length);
                
                for (String responseLine : responseLines) {
                    if (responseLine == null || responseLine.trim().isEmpty()) {
                        continue;
                    }
                    
                    String trimmed = responseLine.trim();
                    
                    // 跳过 event: 行
                    if (trimmed.startsWith("event:")) {
                        continue;
                    }
                    
                    // 只处理 data: 开头的行
                    if (!trimmed.startsWith("data:")) {
                        continue;
                    }
                    
                    // 去掉 data: 前缀
                    String jsonStr = trimmed.substring(5).trim();
                    if (jsonStr.isEmpty()) {
                        continue;
                    }
                    
                    try {
                        JsonNode outer = objectMapper.readTree(jsonStr);
                        
                        // 只处理 assistant role 和 text content_type
                        if (!"assistant".equals(outer.has("role") ? outer.get("role").asText() : null) ||
                            !"text".equals(outer.has("content_type") ? outer.get("content_type").asText() : null)) {
                            continue;
                        }
                        
                        String type = outer.has("type") ? outer.get("type").asText() : "";
                        String content = outer.has("content") ? outer.get("content").asText() : "";
                        
                        // 累积 answer 和 final_answer 类型的 content
                        if (("answer".equals(type) || "final_answer".equals(type)) && 
                            content != null && !content.isEmpty()) {
                            fullAnswer.append(content);
                        }
                    } catch (Exception e) {
                        // 忽略解析错误，继续处理下一行
                        logger.trace("Failed to parse line in full response mode: {}", trimmed.substring(0, Math.min(100, trimmed.length())));
                    }
                }
                
                String extractedContent = fullAnswer.toString();
                
                // 如果提取的内容为空或太短（小于100字符），返回原始响应（可能包含 JSON code block）
                // 这样 PersonaResultExtractor 可以从原始响应中提取 JSON
                if (extractedContent.isEmpty() || extractedContent.length() < 100) {
                    logger.info("No sufficient content extracted in full response mode (length: {}). Returning raw response for JSON extraction.", extractedContent.length());
                    return fullResponse;
                }
                
                logger.info("Coze API full response mode, extracted content length: {}", extractedContent.length());
                return extractedContent;
            }

            // 返回最佳答案（trim 后）
            String result = bestAnswer.trim();
            logger.info("Coze API response completed, total length: {}, best answer length: {}", 
                    fullResponse.length(), result.length());
            
            if (result.isEmpty()) {
                logger.warn("No content extracted from response. Full response: {}", fullResponse);
                // 如果 bestAnswer 为空，尝试返回完整响应（可能包含函数调用结果）
                return fullResponse;
            }
            
            return result;

        } catch (Exception e) {
            logger.error("Error calling Coze API", e);
            if (e instanceof CozeApiException) {
                throw e;
            }
            
            // 检查是否是 DNS 解析错误
            String errorMessage = e.getMessage();
            if (errorMessage != null && (errorMessage.contains("Failed to resolve") || 
                                         errorMessage.contains("Name resolution") ||
                                         errorMessage.contains("DNS"))) {
                String detailedError = String.format(
                    "DNS 解析失败，无法连接到 Coze API (%s)。请检查：\n" +
                    "1. 服务器网络连接是否正常\n" +
                    "2. DNS 服务器配置是否正确（可尝试使用 8.8.8.8 或 114.114.114.114）\n" +
                    "3. 防火墙是否允许访问 api.coze.cn:443\n" +
                    "4. 使用命令测试：ping api.coze.cn 或 nslookup api.coze.cn\n" +
                    "原始错误: %s",
                    cozeProperties.getBaseUrl(), errorMessage
                );
                logger.error(detailedError);
                throw new CozeApiException(0, "", detailedError, e);
            }
            
            throw new CozeApiException(0, "", "Failed to call Coze API: " + e.getMessage(), e);
        }
    }

    /**
     * 规范化字符串：trim + 将多个空白合并为单空格（用于比较）
     * 
     * @param s 原始字符串
     * @return 规范化后的字符串
     */
    private String normalize(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("\\s+", " ").trim();
    }

    /**
     * 发送聊天消息到 Coze API，返回流式响应（Flux<DataBuffer>）
     * 用于 SSE 转发，实时输出内容
     *
     * @param userId  用户ID
     * @param message 用户消息
     * @return 流式响应 Flux<DataBuffer>
     */
    public Flux<DataBuffer> sendChatStream(String userId, String message) {
        try {
            // 构建请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("bot_id", cozeProperties.getBotId());
            requestBody.put("user_id", userId);
            requestBody.put("stream", true);

            Map<String, String> userMessage = new HashMap<>();
            userMessage.put("role", "user");
            userMessage.put("content", message);
            userMessage.put("content_type", "text");

            requestBody.put("additional_messages", new Object[]{userMessage});

            logger.debug("Sending streaming request to Coze API: botId={}, userId={}, message={}",
                    cozeProperties.getBotId(), userId, message);

            // 返回流式响应，不等待完整响应
            return webClient.post()
                    .uri("/v3/chat")
                    .body(BodyInserters.fromValue(requestBody))
                    .retrieve()
                    .onStatus(status -> status.isError(), response -> {
                        return response.bodyToMono(String.class)
                                .flatMap(body -> {
                                    logger.error("Coze API error response: status={}, body={}", response.statusCode(), body);
                                    return reactor.core.publisher.Mono.error(
                                            new CozeApiException(response.statusCode().value(), body,
                                                    "Coze API returned error: " + response.statusCode()));
                                });
                    })
                    .bodyToFlux(DataBuffer.class)
                    .timeout(Duration.ofMinutes(cozeProperties.getTimeoutMinutes()));

        } catch (Exception e) {
            logger.error("Error calling Coze API stream", e);
            return Flux.error(new CozeApiException(0, "", "Failed to call Coze API stream: " + e.getMessage(), e));
        }
    }
}

