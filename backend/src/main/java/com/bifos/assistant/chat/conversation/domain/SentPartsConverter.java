package com.bifos.assistant.chat.conversation.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** {@link SentParts} 를 {@code chat_message.sent_parts} 문자열 칸에 왕복시킨다. 읽지 못한 값은 칸이 없는 것으로 읽는다. */
@Converter
public class SentPartsConverter implements AttributeConverter<SentParts, String> {

    @Override
    public String convertToDatabaseColumn(SentParts value) {
        return value == null ? null : value.encode();
    }


    @Override
    public SentParts convertToEntityAttribute(String value) {
        return SentParts.decode(value);
    }
}
