package com.bifos.assistant.chat.conversation.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 대화의 자리를 JSON 칸에 저장하고 읽는다. 읽지 못한 값은 호출자에게 저장 오류로 전한다.
 *
 * <p>자리에는 시각({@code Instant})이 든다. Hibernate 의 JSON 매핑은 Jackson 2 를 쓰는데 실행 classpath 에는 그 시각 모듈이 없어 저장이 실패하므로, 시각을 바로
 * 쓰는 Jackson 3 로 옮긴다.
 */
@Converter
public class EvaluationSessionJsonConverter implements AttributeConverter<EvaluationSession, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public String convertToDatabaseColumn(EvaluationSession session) {
        if (session == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(session);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write evaluation session", ex);
        }
    }


    @Override
    public EvaluationSession convertToEntityAttribute(String json) {
        if (json == null) {
            return null;
        }
        try {
            return JSON.readValue(json, EvaluationSession.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read evaluation session", ex);
        }
    }
}
