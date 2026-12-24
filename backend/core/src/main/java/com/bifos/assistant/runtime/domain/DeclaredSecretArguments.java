package com.bifos.assistant.runtime.domain;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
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
 * 플러그인이 비밀이라고 선언한 도구 인자를 가린다(ADR-20261225 / plugin-secret-arguments).
 *
 * <p>실패한 호출은 모델이 인자의 모양을 틀렸을 수 있어 이름으로 비밀을 찾지 않는다. {@link #shapeOnly} 가 값을 모두 지우고 모양만 남긴다. 쓰기 도구의 작업 기록은
 * {@link #mask} 가 선언한 칸만 가린다.
 *
 * <p>{@link #mask} 는 이름이 같은 칸을 배열과 객체 안까지 찾아 값을 통째로 {@link ToolDetailRedactor#HIDDEN} 으로 바꾼다. 길이와 앞뒤 글자는 남기지 않는다. 작업 기록은 실행 전에 쓰여
 * 모델이 {@code approval_number} 처럼 틀리게 적은 호출도 담으므로 밑줄과 하이픈, 대소문자를 무시하고 견준다. 이름과 값을 따로 담는 쌍도 {@link ToolDetailRedactor}
 * 와 같은 칸 이름으로 찾아 값을 가린다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DeclaredSecretArguments {
    /** 문자열 안 JSON 을 다시 읽는 깊이 상한이다. 넘으면 이름이 든 글을 통째로 가린다. */
    private static final int NESTED_DEPTH_LIMIT = 4;

    /** 칸 이름에 숫자가 이보다 많으면 값이 이름 자리에 들어간 것으로 보고 가린다. {@code transactions[0].memo} 같은 순번은 남긴다. */
    private static final int KEY_DIGIT_LIMIT = 4;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final ObjectReader READER = MAPPER.readerFor(JsonNode.class)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);


    /**
     * 비밀 인자를 선언한 도구의 실패한 인자에서 값을 모두 {@link ToolDetailRedactor#HIDDEN} 으로 바꾸고 객체의 칸 이름과 배열의 모양만 남긴 JSON 글이다. JSON
     * 객체나 배열로 읽지 못하면 통째로 가린다.
     */
    static String shapeOnly(String argsJson) {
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


    /**
     * 선언한 칸을 가린 JSON 글이다. 선언이 없으면 받은 글 그대로다. JSON 객체나 배열로 읽지 못하면 어디까지가 비밀인지 모르므로 통째로 가린다.
     *
     * @param argsJson 도구 인자의 JSON 글. 없으면 null
     * @param declared 비밀로 선언한 인자 이름
     */
    static String mask(String argsJson, Set<String> declared) {
        if (argsJson == null || declared.isEmpty()) {
            return argsJson;
        }
        Set<String> names = declared.stream().map(DeclaredSecretArguments::normalized).collect(Collectors.toUnmodifiableSet());
        try {
            JsonNode node = READER.readValue(argsJson);
            return node != null && node.isContainer() ? MAPPER.writeValueAsString(mask(node, names, 0)) : ToolDetailRedactor.HIDDEN;
        } catch (JacksonException ex) {
            // 파싱 예외에는 원문 조각이 실릴 수 있어 기록하지 않는다.
            return ToolDetailRedactor.HIDDEN;
        }
    }


    private static JsonNode mask(JsonNode node, Set<String> names, int depth) {
        if (node.isObject()) {
            boolean secretPair = node.properties().stream()
                .anyMatch(entry -> ToolDetailRedactor.PAIR_NAME_KEYS.contains(entry.getKey().toLowerCase(Locale.ROOT))
                    && declares(entry.getValue(), names));
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                boolean hide = names.contains(normalized(entry.getKey()))
                    || secretPair && ToolDetailRedactor.PAIR_VALUE_KEYS.contains(entry.getKey().toLowerCase(Locale.ROOT));
                result.set(entry.getKey(), hide
                    ? MAPPER.getNodeFactory().stringNode(ToolDetailRedactor.HIDDEN)
                    : mask(entry.getValue(), names, depth));
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            if (node.size() == 2 && declares(node.get(0), names)) {
                // ["approvalNumber", "값"] 처럼 이름과 값을 배열 두 칸에 담은 쌍이다.
                return result.add(node.get(0)).add(ToolDetailRedactor.HIDDEN);
            }
            node.forEach(value -> result.add(mask(value, names, depth)));
            return result;
        }
        return node.isString() ? MAPPER.getNodeFactory().stringNode(maskText(node.asString(), names, depth)) : node;
    }


    /** 배열을 글로 잘못 넣은 인자처럼 문자열 안에 든 JSON 도 같은 규칙으로 가린다. JSON 이 아닌 글은 선언한 이름이 들어 있으면 통째로 가린다. */
    private static String maskText(String text, Set<String> names, int depth) {
        String stripped = text.strip();
        if (depth < NESTED_DEPTH_LIMIT && (stripped.startsWith("{") || stripped.startsWith("[") || stripped.startsWith("\""))) {
            try {
                JsonNode nested = READER.readValue(stripped);
                JsonNode masked = mask(nested, names, depth + 1);
                return masked.equals(nested) ? text : MAPPER.writeValueAsString(masked);
            } catch (JacksonException ex) {
                // JSON 이 아닌 글이다. 아래에서 글로 본다.
            }
        }
        String flat = normalized(text);
        return names.stream().anyMatch(flat::contains) ? ToolDetailRedactor.HIDDEN : text;
    }


    /** 이름을 담은 글이 선언한 이름인가. */
    private static boolean declares(JsonNode name, Set<String> names) {
        return name.isString() && names.contains(normalized(name.asString()));
    }


    private static String normalized(String name) {
        return name.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
    }
}
