package com.example.aicclab.coze;

import java.util.ArrayList;
import java.util.List;

/**
 * ChatResult POJO - 用于后续结构化输出预留扩展点
 * 后续接入 Init_16_Personas / Update_Core_Profile 时会用它提取结构化 JSON
 */
public class ChatResult {
    private String finalAnswerText;
    private String conversationId;
    private String chatId;
    private List<String> rawEventJsonLines;

    public ChatResult() {
        this.rawEventJsonLines = new ArrayList<>();
    }

    public ChatResult(String finalAnswerText) {
        this();
        this.finalAnswerText = finalAnswerText;
    }

    public String getFinalAnswerText() {
        return finalAnswerText;
    }

    public void setFinalAnswerText(String finalAnswerText) {
        this.finalAnswerText = finalAnswerText;
    }

    public String getConversationId() {
        return conversationId;
    }

    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }

    public String getChatId() {
        return chatId;
    }

    public void setChatId(String chatId) {
        this.chatId = chatId;
    }

    public List<String> getRawEventJsonLines() {
        return rawEventJsonLines;
    }

    public void setRawEventJsonLines(List<String> rawEventJsonLines) {
        this.rawEventJsonLines = rawEventJsonLines;
    }

    public void addRawEventJsonLine(String jsonLine) {
        if (this.rawEventJsonLines == null) {
            this.rawEventJsonLines = new ArrayList<>();
        }
        this.rawEventJsonLines.add(jsonLine);
    }
}

