package com.bifos.assistant.crypto.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;

/**
 * 서버 비밀값의 비밀이 아닌 부가 값을 {@code server_secret.meta_json} 에 왕복시킨다. 이름마다 넣는 칸이 달라 이름과 값의 묶음으로 둔다.
 *
 * <p>빈 묶음은 {@code NULL} 로 쓰고 {@code NULL} 은 빈 묶음으로 읽는다. 읽지 못하면 빈 묶음이다. 부가 값이 깨져도 비밀값은 읽어야 한다. 감싼 값과 앞부분은
 * 이 변환기를 거치지 않는다.
 */
@Slf4j
@Converter
public class ServerSecretMetaConverter extends JsonColumnConverter<Map<String, Object>> {

    private static final TypeReference<Map<String, Object>> META = new TypeReference<>() {
    };


    @Override
    protected String write(Map<String, Object> meta) {
        return meta.isEmpty() ? null : super.write(meta);
    }


    @Override
    protected Map<String, Object> read(String column) {
        try {
            return JSON.readValue(column, META);
        } catch (JacksonException ex) {
            log.warn("server_secret.meta_json 을 읽지 못해 빈 값으로 읽는다 kind={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    @Override
    protected Map<String, Object> absent() {
        return Map.of();
    }
}
