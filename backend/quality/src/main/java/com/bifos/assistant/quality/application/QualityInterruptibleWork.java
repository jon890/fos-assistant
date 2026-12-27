package com.bifos.assistant.quality.application;

import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.shared.error.ApiException;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 진행 중인 배포 뒤 확인과 평가를 끊길 일로 센다(무중단 배포 스펙 REQ3).
 *
 * <p>두 실행은 시작 요청에 곧바로 답하고 문항을 따로 돈다. 문항 사이에는 실행 줄도 turn 도 없는 순간이 있어, 이 수가 없으면 끊길 일이 없다고
 * 잘못 답한다. 평가 DB 에 접속할 때 {@code EvalStartup} 이 남은 {@code RUNNING} 줄을 닫으므로 세어도 배포가 늘 접히지 않는다.
 */
@Component
@RequiredArgsConstructor
class QualityInterruptibleWork implements InterruptibleWork {
    private final EvalDatabase database;
    private final EvalRunStore runs;


    @Override
    public Map<String, Integer> count() {
        return Map.of("RUNNING_QUALITY_RUNS", running());
    }


    /** 평가 DB 에 닿지 못하면 도는 평가도 결과를 적지 못하고 곧 멈추므로 0 이다. 평가 DB 때문에 배포를 막지 않는다. */
    private int running() {
        try {
            return database.open() ? runs.countRunning() : 0;
        } catch (ApiException ignored) {
            return 0;
        }
    }
}
