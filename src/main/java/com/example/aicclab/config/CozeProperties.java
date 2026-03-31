package com.example.aicclab.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "coze")
public class CozeProperties {
    private String apiKey;
    private String botId;
    private String baseUrl;
    private String workflowId; // 工作流ID，用于生成单个人格
    private String avatarWorkflowId; // 工作流ID，用于生成头像
    private int timeoutMinutes = 10; // 默认 10 分钟超时

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getBotId() {
        return botId;
    }

    public void setBotId(String botId) {
        this.botId = botId;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getTimeoutMinutes() {
        return timeoutMinutes;
    }

    public void setTimeoutMinutes(int timeoutMinutes) {
        this.timeoutMinutes = timeoutMinutes;
    }

    public String getWorkflowId() {
        return workflowId;
    }

    public void setWorkflowId(String workflowId) {
        this.workflowId = workflowId;
    }

    public String getAvatarWorkflowId() {
        return avatarWorkflowId;
    }

    public void setAvatarWorkflowId(String avatarWorkflowId) {
        this.avatarWorkflowId = avatarWorkflowId;
    }
}

