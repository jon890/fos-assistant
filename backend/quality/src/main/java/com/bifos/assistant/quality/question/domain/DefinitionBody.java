package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.shared.util.Sha256;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.math.BigDecimal;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 묶음이나 문항 하나의 글과 해시다. 칸을 이름순으로 두고 빈칸을 없앤 글로 만들어, 파일을 다시 정렬하거나 MySQL 이 JSON 의 모양을 바꿔도 같은 글이면 해시가 같다.
 *
 * <p>저장소의 {@code scripts/eval/definitions.ts} 가 같은 해시를 계산한다. 두 쪽의 테스트가 같은 예시
 * ({@code quality/definition-hash.json})를 읽는다. API 는 이 글을 JSON 그대로 받고 낸다.
 *
 * @param json 정리한 글
 * @param hash {@code json} 의 SHA-256
 */
public record DefinitionBody(String json, String hash) {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static DefinitionBody of(JsonNode node) {
        String json = JSON.writeValueAsString(canonical(node));
        return new DefinitionBody(json, Sha256.hex(json));
    }


    public static DefinitionBody read(String json) {
        return of(JSON.readTree(json));
    }


    /** 묶음과 문항의 글은 객체다. */
    public boolean isObject() {
        return json.startsWith("{");
    }


    /** 고쳐도 이 글이 바뀌지 않는 새 노드다. */
    @JsonValue
    public ObjectNode node() {
        return (ObjectNode)JSON.readTree(json);
    }


    /**
     * 참 거짓 칸이다. 없으면 거짓이다.
     *
     * @throws IllegalStateException 참 거짓이 아닌 값이 있으면
     */
    public boolean flag(String field) {
        JsonNode value = node().path(field);
        if (value.isMissingNode()) {
            return false;
        }
        if (!value.isBoolean()) {
            throw new IllegalStateException("must have a boolean " + field + " flag");
        }
        return value.asBoolean();
    }


    private static JsonNode canonical(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> fields = new TreeMap<>();
            node.properties().forEach(entry -> fields.put(entry.getKey(), canonical(entry.getValue())));
            ObjectNode sorted = JSON.createObjectNode();
            fields.forEach(sorted::set);
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode copied = JSON.createArrayNode();
            node.forEach(child -> copied.add(canonical(child)));
            return copied;
        }
        return node.isNumber() ? number(node.decimalValue()) : node;
    }


    /** 1.0 과 1 을 같은 글로 적는다. */
    private static JsonNode number(BigDecimal value) {
        BigDecimal plain = value.stripTrailingZeros();
        return plain.scale() <= 0 ? JSON.getNodeFactory().numberNode(plain.toBigInteger()) : JSON.getNodeFactory().numberNode(plain);
    }
}
