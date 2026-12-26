package com.bifos.assistant.quality.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;

/** {@link QualityResult} 를 {@code quality_run.result_json} 에 원문 그대로 왕복시킨다. */
@Converter
public class QualityResultConverter extends JsonColumnConverter<QualityResult> {

    @Override
    protected String write(QualityResult value) {
        return value.json();
    }


    @Override
    protected QualityResult read(String column) {
        return new QualityResult(column);
    }


    @Override
    protected QualityResult absent() {
        return QualityResult.NONE;
    }
}
