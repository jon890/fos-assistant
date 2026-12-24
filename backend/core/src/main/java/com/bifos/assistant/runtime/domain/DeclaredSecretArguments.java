package com.bifos.assistant.runtime.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 플러그인이 비밀 인자를 선언한 도구의 인자에서 값을 모두 지우고 모양만 남긴다(ADR-20261225 / plugin-secret-arguments).
 *
 * <p>선언한 이름의 칸만 찾아 가리지 않는다. 작업 기록은 도구가 인자를 검사하기 전에 쓰이고 실패한 호출은 모양이 틀렸을 수 있어, 모델이
 * {@code approvalNumbers} 처럼 이름을 틀리면 값이 남는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DeclaredSecretArguments {
    /** 칸 이름에 숫자가 이보다 많으면 값이 이름 자리에 들어간 것으로 보고 가린다. {@code transactions[0].memo} 같은 순번은 남긴다. */
    private static final int KEY_DIGIT_LIMIT = 4;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final ObjectReader READER = MAPPER.readerFor(JsonNode.class)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);


    /**
     * 값을 모두 {@link ToolDetailRedactor#HIDDEN} 으로 바꾸고 객체의 칸 이름과 배열의 모양만 남긴 JSON 글이다. JSON
     * 객체나 배열로 읽지 못하면 통째로 가린다.
     *
     * @param argsJson 도구 인자의 JSON 글. 없으면 null
     */
    static String shapeOnly(String argsJson) {
        if (argsJson == null) {
            return null;
        }
        try {
            JsonNode node = READER.readValue(argsJson);
            return node != null && node.isContainer() ? MAPPER.writeValueAsString(shapeOnly(node)) : ToolDetailRedactor.HIDDEN;
        } catch (JacksonException ex) {
            // 파싱 예외에는 원문 조각이 실릴 수 있어 기록하지 않는다.
            return ToolDetailRedactor.HIDDEN;
        }
    }


    private static JsonNode shapeOnly(JsonNode node) {
        if (node.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> result.set(holdsNumber(entry.getKey()) ? ToolDetailRedactor.HIDDEN : entry.getKey(),
                shapeOnly(entry.getValue())));
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            node.forEach(value -> result.add(shapeOnly(value)));
            return result;
        }
        return MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN);
    }


    /** 칸 이름 자리에 번호가 들어갔는가. {@code 0011-2233} 처럼 나눠 적은 번호도 보도록 이어진 숫자가 아니라 이름 전체의 숫자를 센다. */
    private static boolean holdsNumber(String key) {
        return key.codePoints().filter(Character::isDigit).count() > KEY_DIGIT_LIMIT;
    }
}
