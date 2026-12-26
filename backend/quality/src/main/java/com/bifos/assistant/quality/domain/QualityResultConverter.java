package com.bifos.assistant.quality.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link QualityResult} 를 {@code quality_run.result_json} 에 원문 그대로 왕복시킨다. JSON 을 읽지 않는다.
 *
 * <p>Hibernate 의 JSON 매핑을 쓰지 않는 까닭은 결과의 모양을 같은 줄의 {@code kind} 가 정해 칸의 타입만으로 읽을 수 없기 때문이다.
 */
@Converter
public class QualityResultConverter implements AttributeConverter<QualityResult, String> {

    @Override
    public String convertToDatabaseColumn(QualityResult value) {
        return value == null ? null : value.json();
    }


    @Override
    public QualityResult convertToEntityAttribute(String column) {
        return column == null ? QualityResult.NONE : new QualityResult(column);
    }
}
