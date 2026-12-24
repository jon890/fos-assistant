package com.bifos.assistant.usage.execution.domain;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델 왕복 줄의 {@code detail} 에 적는 수치다. 따로 된 칸이 없는 측정값만 담고 대화 내용은 담지 않는다. 그래서 대화를 지워도 남긴다.
 *
 * @param reasoningTokens 출력 토큰 가운데 추론에 쓴 토큰. 모르면 null
 * @param cacheWriteTokens 입력 토큰 가운데 캐시에 새로 쓴 토큰. 모르면 null
 * @param describeCalls 이 왕복의 응답이 부른 도구 설명 읽기({@link ExecutionEvent#DESCRIBE_TOOL}) 수. 모르면 null
 */
public record ModelCallExtras(Long reasoningTokens, Long cacheWriteTokens, Integer describeCalls) {


    public static final ModelCallExtras UNKNOWN = new ModelCallExtras(null, null, null);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public String json() {
        return "{\"reasoningTokens\":" + reasoningTokens + ",\"cacheWriteTokens\":" + cacheWriteTokens + ",\"describeCalls\":" + describeCalls + "}";
    }


    /** 이 값을 남기기 전의 줄은 비어 있어 모두 모름이다. */
    static ModelCallExtras parse(String json) {
        if (json == null) {
            return UNKNOWN;
        }
        JsonNode node = JSON.readTree(json);
        Long describes = number(node, "describeCalls");
        return new ModelCallExtras(number(node, "reasoningTokens"), number(node, "cacheWriteTokens"), describes == null ? null : describes.intValue());
    }


    private static Long number(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.asLong();
    }
}
