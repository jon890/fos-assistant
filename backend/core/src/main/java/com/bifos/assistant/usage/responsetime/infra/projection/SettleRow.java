package com.bifos.assistant.usage.responsetime.infra.projection;

import com.bifos.assistant.shared.util.SqlInstants;
import java.time.Instant;

/** 응답 시간을 묶음에 넣을 때 읽는 실행 줄의 칸이다. */
public interface SettleRow {

    Long getUserId();


    Long getConversationId();


    String getStatus();


    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getFinishedAtValue();


    String getModelTier();


    /** {@code CHAT}, {@code EVAL}. 비면 재지 않은 실행이다. */
    String getScope();


    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getAnsweredAtValue();


    String getKind();


    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getDoneAtValue();


    default Instant getFinishedAt() {
        return SqlInstants.of(getFinishedAtValue());
    }


    default Instant getAnsweredAt() {
        return SqlInstants.of(getAnsweredAtValue());
    }


    default Instant getDoneAt() {
        return SqlInstants.of(getDoneAtValue());
    }
}
