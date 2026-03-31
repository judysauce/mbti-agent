package com.example.aicclab.coze;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

/**
 * PersonaResultExtractor 单元测试
 * 测试新格式：{operation, schema_version, core_profile, persona_list}
 */
public class PersonaResultExtractorTest {
    private PersonaResultExtractor extractor;

    @BeforeEach
    void setUp() {
        extractor = new PersonaResultExtractor();
    }

    @Test
    void testExtractWithNewFormat() throws Exception {
        // 测试样例 JSON（core_profile.mbti=INFJ，persona_list 包含15个分身，不包含INFJ）
        String testJson = """
            {
                "operation": "init_16_personas",
                "schema_version": "1.0",
                "core_profile": {
                    "mbti": "INFJ",
                    "nickname": "测试用户",
                    "occupation": "软件工程师"
                },
                "persona_list": [
                    {"persona_id": "INTJ", "mbti": "INTJ", "traits": ["理性", "独立"], "communication_style": "直接"},
                    {"persona_id": "INTP", "mbti": "INTP", "traits": ["好奇", "分析"], "communication_style": "逻辑"},
                    {"persona_id": "ENTJ", "mbti": "ENTJ", "traits": ["果断", "领导"], "communication_style": "命令"},
                    {"persona_id": "ENTP", "mbti": "ENTP", "traits": ["创新", "辩论"], "communication_style": "挑战"},
                    {"persona_id": "INFP", "mbti": "INFP", "traits": ["理想", "敏感"], "communication_style": "温和"},
                    {"persona_id": "ENFJ", "mbti": "ENFJ", "traits": ["热情", "激励"], "communication_style": "鼓励"},
                    {"persona_id": "ENFP", "mbti": "ENFP", "traits": ["热情", "灵活"], "communication_style": "活泼"},
                    {"persona_id": "ISTJ", "mbti": "ISTJ", "traits": ["可靠", "传统"], "communication_style": "正式"},
                    {"persona_id": "ISFJ", "mbti": "ISFJ", "traits": ["细心", "关怀"], "communication_style": "友善"},
                    {"persona_id": "ESTJ", "mbti": "ESTJ", "traits": ["组织", "高效"], "communication_style": "直接"},
                    {"persona_id": "ESFJ", "mbti": "ESFJ", "traits": ["合作", "传统"], "communication_style": "友好"},
                    {"persona_id": "ISTP", "mbti": "ISTP", "traits": ["实用", "独立"], "communication_style": "简洁"},
                    {"persona_id": "ISFP", "mbti": "ISFP", "traits": ["艺术", "灵活"], "communication_style": "温和"},
                    {"persona_id": "ESTP", "mbti": "ESTP", "traits": ["行动", "冒险"], "communication_style": "直接"},
                    {"persona_id": "ESFP", "mbti": "ESFP", "traits": ["乐观", "社交"], "communication_style": "活泼"}
                ]
            }
            """;

        PersonaResultExtractor.PersonaExtractResult result = extractor.extract(testJson);

        // 断言：operation
        assertEquals("init_16_personas", result.getOperation());
        
        // 断言：schema_version
        assertEquals("1.0", result.getSchemaVersion());
        
        // 断言：core_profile.mbti == INFJ
        Map<String, Object> coreProfile = result.getCoreProfile();
        assertNotNull(coreProfile);
        assertEquals("INFJ", coreProfile.get("mbti"));
        
        // 断言：personas size == 15
        List<JsonNode> personas = result.getPersonaList();
        assertEquals(15, personas.size());
        
        // 断言：personas 不包含 INFJ
        boolean containsInfj = personas.stream()
            .anyMatch(p -> {
                String personaId = p.has("personaId") ? p.get("personaId").asText() : 
                                 (p.has("persona_id") ? p.get("persona_id").asText() : null);
                return "INFJ".equals(personaId);
            });
        assertFalse(containsInfj, "personas should not contain INFJ (core_profile.mbti)");
        
        // 断言：每个 persona_id == mbti
        for (JsonNode persona : personas) {
            String personaId = persona.has("personaId") ? persona.get("personaId").asText() : 
                              (persona.has("persona_id") ? persona.get("persona_id").asText() : null);
            String mbti = persona.has("mbti") ? persona.get("mbti").asText() : null;
            
            assertNotNull(personaId, "personaId should not be null");
            assertNotNull(mbti, "mbti should not be null");
            assertEquals(personaId, mbti, "persona_id should equal mbti");
        }
    }

    @Test
    void testExtractWithInvalidCoreMbti() {
        // 测试：core_profile.mbti 不是16枚举之一
        String testJson = """
            {
                "operation": "init_16_personas",
                "schema_version": "1.0",
                "core_profile": {
                    "mbti": "INVALID"
                },
                "persona_list": []
            }
            """;

        assertThrows(IllegalArgumentException.class, () -> {
            extractor.extract(testJson);
        }, "Should throw exception for invalid core_profile.mbti");
    }

    @Test
    void testExtractWithMissingCoreMbti() {
        // 测试：core_profile 缺少 mbti 字段
        String testJson = """
            {
                "operation": "init_16_personas",
                "schema_version": "1.0",
                "core_profile": {
                    "nickname": "测试用户"
                },
                "persona_list": []
            }
            """;

        assertThrows(IllegalArgumentException.class, () -> {
            extractor.extract(testJson);
        }, "Should throw exception for missing core_profile.mbti");
    }

    @Test
    void testExtractWithWrongPersonaCount() {
        // 测试：persona_list 不是15条（例如14条）
        String testJson = """
            {
                "operation": "init_16_personas",
                "schema_version": "1.0",
                "core_profile": {
                    "mbti": "INFJ"
                },
                "persona_list": [
                    {"persona_id": "INTJ", "mbti": "INTJ"},
                    {"persona_id": "INTP", "mbti": "INTP"}
                ]
            }
            """;

        assertThrows(IllegalArgumentException.class, () -> {
            extractor.extract(testJson);
        }, "Should throw exception for wrong persona count");
    }

    @Test
    void testExtractWithCoreMbtiInPersonaList() {
        // 测试：persona_list 包含 core_profile.mbti（应该被过滤掉）
        String testJson = """
            {
                "operation": "init_16_personas",
                "schema_version": "1.0",
                "core_profile": {
                    "mbti": "INFJ"
                },
                "persona_list": [
                    {"persona_id": "INTJ", "mbti": "INTJ"},
                    {"persona_id": "INTP", "mbti": "INTP"},
                    {"persona_id": "ENTJ", "mbti": "ENTJ"},
                    {"persona_id": "ENTP", "mbti": "ENTP"},
                    {"persona_id": "INFJ", "mbti": "INFJ"},
                    {"persona_id": "INFP", "mbti": "INFP"},
                    {"persona_id": "ENFJ", "mbti": "ENFJ"},
                    {"persona_id": "ENFP", "mbti": "ENFP"},
                    {"persona_id": "ISTJ", "mbti": "ISTJ"},
                    {"persona_id": "ISFJ", "mbti": "ISFJ"},
                    {"persona_id": "ESTJ", "mbti": "ESTJ"},
                    {"persona_id": "ESFJ", "mbti": "ESFJ"},
                    {"persona_id": "ISTP", "mbti": "ISTP"},
                    {"persona_id": "ISFP", "mbti": "ISFP"},
                    {"persona_id": "ESTP", "mbti": "ESTP"},
                    {"persona_id": "ESFP", "mbti": "ESFP"}
                ]
            }
            """;

        PersonaResultExtractor.PersonaExtractResult result = extractor.extract(testJson);
        
        // 断言：personas size == 15（INFJ 被过滤掉）
        List<JsonNode> personas = result.getPersonaList();
        assertEquals(15, personas.size());
        
        // 断言：不包含 INFJ
        boolean containsInfj = personas.stream()
            .anyMatch(p -> {
                String personaId = p.has("personaId") ? p.get("personaId").asText() : 
                                 (p.has("persona_id") ? p.get("persona_id").asText() : null);
                return "INFJ".equals(personaId);
            });
        assertFalse(containsInfj, "personas should not contain INFJ (filtered out)");
    }
}

