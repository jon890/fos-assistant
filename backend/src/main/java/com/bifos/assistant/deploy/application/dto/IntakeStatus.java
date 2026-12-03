package com.bifos.assistant.deploy.application.dto;

import java.time.Duration;
import java.util.Map;

/**
 * 운영 요청에 돌려주는 받지 않기 한 번의 상태다.
 *
 * @param state {@code WAITING}, {@code DRAINED}, {@code ABORTED}, {@code RELEASED} 가운데 하나
 * @param work 기다리는 중일 때 끊길 일의 종류별 수. 그 밖에는 비어 있다
 * @param remaining 기다리는 중일 때 접기까지 남은 시간. 그 밖에는 null
 */
public record IntakeStatus(Long pauseId, State state, Map<String, Integer> work, Duration remaining) {

    public enum State {
        WAITING,
        DRAINED,
        ABORTED,
        RELEASED
    }


    public static IntakeStatus of(Long pauseId, State state) {
        return new IntakeStatus(pauseId, state, Map.of(), null);
    }
}
