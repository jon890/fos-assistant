package com.bifos.assistant.quality.domain;

import java.util.List;

/**
 * {@code quality_run.result_json} 에 저장한 결과의 원문이다. 모양이 실행 종류마다 달라 {@link QualityRun} 이 종류를 확인한 뒤 맞는 타입으로 꺼낸다.
 *
 * <p>변환기는 줄의 종류를 모르므로 읽을 때 타입을 고르지 못한다. 원문을 쥐면 결과를 고치지 않는 저장이 옛 기록의 칸을 지우지도 않는다.
 *
 * @param json 저장된 글. 결과를 적기 전이면 null 이다
 */
public record QualityResult(String json) {

    static final QualityResult NONE = new QualityResult(null);


    static QualityResult of(List<FeatureResult> features) {
        return new QualityResult(FeatureResultsConverter.write(features));
    }


    static QualityResult of(EvalResult eval) {
        return new QualityResult(EvalResult.write(eval));
    }


    static QualityResult of(ScenarioResult scenario) {
        return new QualityResult(ScenarioResult.write(scenario));
    }


    List<FeatureResult> features() {
        return FeatureResultsConverter.read(json);
    }


    EvalResult eval() {
        return EvalResult.read(json);
    }


    ScenarioResult scenario() {
        return ScenarioResult.read(json);
    }
}
