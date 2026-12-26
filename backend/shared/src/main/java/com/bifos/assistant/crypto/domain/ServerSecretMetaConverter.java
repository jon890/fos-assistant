package com.bifos.assistant.crypto.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 서버 비밀값의 비밀이 아닌 부가 값을 {@code server_secret.meta_json} 에 왕복시킨다. 이름마다 넣는 칸이 달라 이름과 값의 묶음으로 둔다.
 *
 * <p>빈 묶음은 {@code NULL} 로 쓰고 {@code NULL} 은 빈 묶음으로 읽는다. 부가 값은 모두 글자로 쓴다. 저장된 글에 글자가 아닌 값이 있으면 없는 것으로
 * 보고, JSON 객체가 아니면 빈 묶음이다. 부가 값이 깨져도 비밀값은 읽어야 한다. 감싼 값과 앞부분은 이 변환기를 거치지 않는다.
 * Hibernate 의 JSON 매핑은 읽지 못한 칸 하나로 줄 전체를 읽지 못하게 해서 쓰지 않는다.
 */
@Slf4j
@Converter
public class ServerSecretMetaConverter implements AttributeConverter<Map<String, String>, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public String convertToDatabaseColumn(Map<String, String> meta) {
        return meta == null || meta.isEmpty() ? null : JSON.writeValueAsString(meta);
    }


    @Override
    public Map<String, String> convertToEntityAttribute(String column) {
        if (column == null) {
            return Map.of();
        }
        JsonNode stored;
        try {
            stored = JSON.readTree(column);
        } catch (JacksonException ex) {
            stored = null;
        }
        if (stored == null || !stored.isObject()) {
            log.warn("server_secret.meta_json 이 JSON 객체가 아니라 빈 값으로 읽는다");
            return Map.of();
        }
        Map<String, String> meta = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> field : stored.properties()) {
            if (field.getValue().isString()) {
                meta.put(field.getKey(), field.getValue().stringValue());
            }
        }
        return meta;
    }
}
