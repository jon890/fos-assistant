package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;

/** {@link StoredActionBody} 를 글자 하나 바꾸지 않고 왕복시킨다. 암호문을 풀거나 JSON 으로 읽지 않는다. */
@Converter
public class StoredActionBodyConverter extends JsonColumnConverter<StoredActionBody> {

    @Override
    protected String write(StoredActionBody value) {
        return value.text();
    }


    @Override
    protected StoredActionBody read(String column) {
        return new StoredActionBody(column);
    }
}
