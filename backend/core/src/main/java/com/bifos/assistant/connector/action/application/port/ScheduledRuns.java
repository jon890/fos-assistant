package com.bifos.assistant.connector.action.application.port;

import com.bifos.assistant.connector.action.application.dto.ScheduledRunRef;
import java.util.Optional;

/** 발화 번호로 그 예약 작업과 주인을 읽는다. {@code connector} 가 {@code task} 보다 아래층이라 port 로 두고 {@code task} 가 구현한다. */
public interface ScheduledRuns {

    /** 그 번호의 발화가 없으면 빈 값이다. */
    Optional<ScheduledRunRef> find(Long runId);
}
