package com.bifos.assistant.feedback.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/** 정비 사건의 근거를 JSON 칸에 왕복시킨다. 저장 오류를 침묵으로 바꾸지 않는다. */
@Converter
public class MaintenanceDetailConverter implements AttributeConverter<MaintenanceDetail, String> {

    /** 모르는 모드가 저장돼 있어도 사건 줄을 읽는다. 그 모드는 null 이고 저장된 글은 바뀌지 않는다. */
    private static final JsonMapper JSON = JsonMapper.builder().enable(EnumFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL).build();


    @Override
    public String convertToDatabaseColumn(MaintenanceDetail value) {
        return value == null ? null : JSON.writeValueAsString(value);
    }


    @Override
    public MaintenanceDetail convertToEntityAttribute(String value) {
        return value == null ? null : JSON.readValue(value, MaintenanceDetail.class);
    }
}
