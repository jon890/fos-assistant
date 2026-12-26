package com.bifos.assistant.usage.responsetime.infra.projection;

import com.bifos.assistant.shared.util.SqlInstants;
import java.time.Instant;

/** 대화의 결과 전달 묶음 한 줄이다. 항목은 {@code items_json} 안에 있다. */
public interface DeliveryRow {

    String getItemsJson();


    String getLastAttemptStatus();


    /** 시각 값이다. {@link SqlInstants#of} 로 읽는다. */
    Object getLastAttemptFinishedAtValue();


    default Instant getLastAttemptFinishedAt() {
        return SqlInstants.of(getLastAttemptFinishedAtValue());
    }
}
