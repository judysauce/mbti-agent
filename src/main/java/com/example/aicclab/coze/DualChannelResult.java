package com.example.aicclab.coze;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 双通道结果：display_text（给 UI）+ result_json（给程序）
 * 
 * @param displayText 给用户看的显示文本（可为空）
 * @param resultJson 结构化 JSON 数据（必须可解析）
 * @param rawText 原始 Coze 响应文本（用于调试）
 */
public record DualChannelResult(
    String displayText,
    JsonNode resultJson,
    String rawText
) {
    /**
     * 创建双通道结果
     */
    public static DualChannelResult of(String displayText, JsonNode resultJson, String rawText) {
        return new DualChannelResult(
            displayText != null ? displayText : "",
            resultJson,
            rawText != null ? rawText : ""
        );
    }
}

