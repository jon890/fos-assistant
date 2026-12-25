package com.bifos.assistant.runtime.domain;

import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 사용자가 승인하기 전에 읽는 도구 인자를 가린다. 공통 규칙에, 커넥터가 식별자로 선언한 칸을 길이 규칙에서 빼는 예외(ADR-089)를 더한다. UUID 는 바꾸지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ApprovalArgumentsRedactor {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 식별자로 선언한 칸에서 길이 규칙을 면제받는 값의 모양이다(ADR-089). */
    private static final Pattern IDENTIFIER_VALUE = Pattern.compile("[A-Za-z0-9_-]{1,256}");


    /** 승인 카드의 인자를 가린다. 식별자 선언은 맨 위 객체의 칸에만 쓴다. */
    static String redactArgumentsContent(String argsJson, Set<String> declared) {
        if (declared.isEmpty()) {
            return SecretContentRedactor.redactContent(argsJson, SecretTokenShapes.KEEP_IDENTIFIERS);
        }
        String stripped = argsJson.stripLeading();
        if (!stripped.startsWith("{")) {
            return SecretContentRedactor.redactContent(argsJson, SecretTokenShapes.KEEP_IDENTIFIERS);
        }
        try {
            JsonNode node = MAPPER.readTree(argsJson);
            if (!node.isObject()) {
                return SecretContentRedactor.redactContent(argsJson, SecretTokenShapes.KEEP_IDENTIFIERS);
            }
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                String key = entry.getKey();
                JsonNode value = entry.getValue();
                JsonNode redacted = declared.contains(key) && !SecretKeyNames.isSecretKey(key) && identifierValue(value)
                    ? redactIdentifier(value)
                    : SecretKeyNames.isSecretKey(key)
                        ? MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN)
                        : SecretContentRedactor.redactJson(value, SecretTokenShapes.KEEP_IDENTIFIERS);
                result.set(SecretTokenShapes.redactText(key, SecretTokenShapes.KEEP_IDENTIFIERS), redacted);
            });
            return MAPPER.writeValueAsString(result);
        } catch (JacksonException ex) {
            // 손상된 JSON은 값 전체를 가린다. 파싱 예외와 원문은 저장하거나 기록하지 않는다.
            return ToolDetailRedactor.HIDDEN;
        }
    }


    /** 가린 글이 원문을 다시 직렬화한 글과 다른가. JSON 으로 읽히지 않으면 통째로 가리므로 참이다. */
    static boolean hides(String argsJson, Set<String> identifiers) {
        String redacted = redactArgumentsContent(argsJson, identifiers);
        String stripped = argsJson.stripLeading();
        if (!stripped.startsWith("{") && !stripped.startsWith("[")) {
            return !argsJson.equals(redacted);
        }
        try {
            return !MAPPER.writeValueAsString(MAPPER.readTree(argsJson)).equals(redacted);
        } catch (JacksonException ex) {
            return true;
        }
    }


    /** 식별자 칸의 값이 면제받는 모양인가. 문자열이거나, 비지 않은 문자열 배열이고 문자열마다 식별자 모양이다. */
    private static boolean identifierValue(JsonNode value) {
        if (value.isString()) {
            return IDENTIFIER_VALUE.matcher(value.asString()).matches();
        }
        if (!value.isArray() || value.isEmpty()) {
            return false;
        }
        for (JsonNode item : value) {
            if (!item.isString() || !IDENTIFIER_VALUE.matcher(item.asString()).matches()) {
                return false;
            }
        }
        return true;
    }


    /** 식별자 모양의 값에서 알려진 접두사의 key 만 가린다. */
    private static JsonNode redactIdentifier(JsonNode value) {
        if (value.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            value.forEach(item -> result.add(redactIdentifier(item)));
            return result;
        }
        return SecretTokenShapes.PREFIXED.matcher(value.asString()).find()
            ? MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN)
            : value;
    }
}
