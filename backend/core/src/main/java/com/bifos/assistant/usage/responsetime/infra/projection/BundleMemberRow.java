package com.bifos.assistant.usage.responsetime.infra.projection;

import com.bifos.assistant.shared.util.SqlInstants;
import java.time.Instant;

/** 묶음에 든 실행 하나의 응답 시간 칸이다. 순번은 고른 범위(전체 단계 또는 한 단계)의 순번이다. */
public interface BundleMemberRow {

    Long getId();


    Integer getSeq();


    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getStartedAtValue();


    Object getFirstDisplayAtValue();


    Object getFirstAnswerAtValue();


    Object getDoneAtValue();


    String getOutcome();


    String getPrepJson();


    /** 고른 범위의 왕복 집계 JSON 이다. 20번째 실행에만 마감 뒤 찬다. */
    String getModelCallsJson();


    default Instant getStartedAt() {
        return SqlInstants.of(getStartedAtValue());
    }


    default Instant getFirstDisplayAt() {
        return SqlInstants.of(getFirstDisplayAtValue());
    }


    default Instant getFirstAnswerAt() {
        return SqlInstants.of(getFirstAnswerAtValue());
    }


    default Instant getDoneAt() {
        return SqlInstants.of(getDoneAtValue());
    }
}
