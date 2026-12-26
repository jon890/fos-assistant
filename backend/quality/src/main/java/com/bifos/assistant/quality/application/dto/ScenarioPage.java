package com.bifos.assistant.quality.application.dto;

import java.util.List;

/**
 * 시나리오 실행 목록 한 쪽이다. 최근 순이다.
 *
 * @param nextCursor 다음 쪽을 읽을 값. 마지막 쪽이면 null
 */
public record ScenarioPage(List<ScenarioRunView> items, String nextCursor) {

    public ScenarioPage {
        items = List.copyOf(items);
    }
}
