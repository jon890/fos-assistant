package com.bifos.assistant.proactive.check.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 짚은 멈춘 일을 JSON 칸에 저장하고 읽는다. 읽지 못한 값은 호출자에게 저장 오류로 전한다. */
@Converter
public class ResumeItemsJsonConverter implements AttributeConverter<ResumeItems, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public String convertToDatabaseColumn(ResumeItems items) {
        if (items == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(items);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write resume items", ex);
        }
    }


    @Override
    public ResumeItems convertToEntityAttribute(String json) {
        if (json == null) {
            return null;
        }
        try {
            return JSON.readValue(json, ResumeItems.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read resume items", ex);
        }
    }
}
