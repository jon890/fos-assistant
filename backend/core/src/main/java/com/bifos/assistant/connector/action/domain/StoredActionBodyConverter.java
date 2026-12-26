package com.bifos.assistant.connector.action.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** {@link StoredActionBody} 를 글자 하나 바꾸지 않고 왕복시킨다. 이 칸은 암호문이 들고 해시로 대조하는 글이라 JSON 매핑을 쓰지 않는다. */
@Converter
public class StoredActionBodyConverter implements AttributeConverter<StoredActionBody, String> {

    @Override
    public String convertToDatabaseColumn(StoredActionBody value) {
        return value == null ? null : value.text();
    }


    @Override
    public StoredActionBody convertToEntityAttribute(String column) {
        return StoredActionBody.of(column);
    }
}
