package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.infra.repository.ExecutionProgressRepository;
import com.bifos.assistant.shared.util.SqlInstants;
import java.time.Instant;

/** {@link ExecutionProgressRepository#countCompletedTools} 가 읽는 하위 작업 하나의 마친 도구 호출 수와 마지막으로 마친 시각이다. */
public interface SubtaskStepCountRow {

    Long getSubtaskId();


    Long getSteps();


    /** 시각 값이다. native 조회는 DB 마다 다른 시각 타입을 돌려주어 {@link SqlInstants#of} 로 읽는다. */
    Object getLastAtValue();


    default Instant getLastAt() {
        return SqlInstants.of(getLastAtValue());
    }
}
