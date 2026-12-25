package com.bifos.assistant.usage.responsetime.application.dto;

import com.bifos.assistant.usage.responsetime.domain.Percentiles;

/**
 * 묶음의 시간 하나를 관리자 화면에 내는 값이다. 뜻은 {@link Percentiles} 와 같다.
 *
 * @param median 중앙값(밀리초). 관측값이 없으면 null
 * @param p90 90번째 백분위(밀리초). 관측값이 없으면 null
 * @param count 관측값 수
 */
public record ResponseTimeMetric(Long median, Long p90, int count) {

    public static ResponseTimeMetric from(Percentiles percentiles) {
        return new ResponseTimeMetric(percentiles.median(), percentiles.p90(), percentiles.count());
    }
}
