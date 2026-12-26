package com.bifos.assistant.usage.responsetime.infra.projection;

import com.bifos.assistant.shared.util.SqlInstants;
import java.time.Instant;

/**
 * 루트 turn 이 맡긴 결과 하나의 결과 쪽 상태다. 맡긴 실행, 깨울 Hermes 하위 에이전트, 일(하위 작업 묶음)이 같은 모양으로 읽힌다.
 */
public interface ResultRow {

    /** 맡긴 실행 번호, 하위 에이전트 등록 번호, 일 번호. 전달 묶음 항목의 결과 키와 같다. */
    Long getResultId();


    /** 결과가 전해지지 않게 끝난 시각. 맡긴 실행이 중지됐거나 일을 그만둔 때다. 아니면 비어 있다. */
    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getClosedAtValue();


    /** 결과 쪽에 전했다는 표시가 처음 적힌 시각. 자동 전달을 열 때, 도구로 받아 갈 때, 전달 없이 닫을 때 적힌다. */
    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getMarkedAtValue();


    /** 루트 turn 자신이 도구로 받아 갔으면 1 이상이다. */
    Long getReceivedByRoot();


    /** 다른 실행(사용자의 다음 turn 등)이 도구로 받아 갔으면 1 이상이다. */
    Long getReceivedByOther();


    default Instant getClosedAt() {
        return SqlInstants.of(getClosedAtValue());
    }


    default Instant getMarkedAt() {
        return SqlInstants.of(getMarkedAtValue());
    }
}
