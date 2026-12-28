package com.bifos.assistant.quality.expect.domain;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

/** 묶음 파일의 {@code expect} 를 {@link ExpectKeys} 의 칸대로 읽는다. 모르는 칸은 읽는 쪽 설정({@code FAIL_ON_UNKNOWN_PROPERTIES})대로 거절한다. */
class EvalExpectReader extends ValueDeserializer<EvalExpect> {

    @Override
    public EvalExpect deserialize(JsonParser parser, DeserializationContext context) {
        JsonNode node = context.readTree(parser);
        if (!node.isObject()) {
            return context.reportInputMismatch(this, "expect must be an object");
        }
        EvalExpect expect = EvalExpect.NONE;
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            ExpectKey<?> key = ExpectKeys.find(entry.getKey());
            if (key == null) {
                context.handleUnknownProperty(parser, this, EvalExpect.class, entry.getKey());
            } else if (!entry.getValue().isNull()) {
                expect = read(expect, key, entry.getValue(), context);
            }
        }
        return expect;
    }


    private <T> EvalExpect read(EvalExpect expect, ExpectKey<T> key, JsonNode node, DeserializationContext context) {
        T value;
        try {
            value = context.readTreeAsValue(node, context.constructType(key.type()));
        } catch (JacksonException ex) {
            // 나무에서 따로 읽어 칸의 이름이 자리에 없다
            throw ex.prependPath(expect, key.name());
        }
        if (value instanceof List<?> values && values.stream().anyMatch(Objects::isNull)) {
            return context.reportInputMismatch(this, "%s has a null item", key.name());
        }
        return expect.with(key, value);
    }


    @Override
    public Collection<Object> getKnownPropertyNames() {
        return List.copyOf(ExpectKeys.names());
    }
}
