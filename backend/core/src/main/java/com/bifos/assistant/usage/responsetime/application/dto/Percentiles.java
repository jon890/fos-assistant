package com.bifos.assistant.usage.responsetime.application.dto;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 관측값만 모아 중앙값과 느린 쪽(90번째 백분위)을 구한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」).
 *
 * <p>중앙값은 짝수면 가운데 둘의 평균이고, 90번째는 올림 순위(값 n 개 가운데 {@code ceil(0.9 n)} 번째)다. 값이 없으면 둘 다 null 이다.
 *
 * @param median 중앙값(밀리초)
 * @param p90 90번째 백분위(밀리초)
 * @param count 관측값 수
 */
public record Percentiles(Long median, Long p90, int count) {


    public static final Percentiles EMPTY = new Percentiles(null, null, 0);

    public static Percentiles of(Collection<Long> values) {
        List<Long> sorted = new ArrayList<>(values.stream().filter(value -> value != null).toList());
        if (sorted.isEmpty()) {
            return EMPTY;
        }
        sorted.sort(Long::compare);
        int n = sorted.size();
        long median = n % 2 == 1 ? sorted.get(n / 2) : Math.round((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0);
        int rank = (int)Math.ceil(0.9 * n);
        return new Percentiles(median, sorted.get(Math.max(1, rank) - 1), n);
    }
}
