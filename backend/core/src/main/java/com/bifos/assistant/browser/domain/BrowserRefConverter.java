package com.bifos.assistant.browser.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** {@link BrowserRef} 를 {@code user_browser} 의 번호 칸 둘에 원문 그대로 왕복시킨다. */
@Converter
public class BrowserRefConverter implements AttributeConverter<BrowserRef, String> {

    @Override
    public String convertToDatabaseColumn(BrowserRef browser) {
        return browser == null ? null : browser.value();
    }


    @Override
    public BrowserRef convertToEntityAttribute(String value) {
        return value == null ? null : new BrowserRef(value);
    }
}
