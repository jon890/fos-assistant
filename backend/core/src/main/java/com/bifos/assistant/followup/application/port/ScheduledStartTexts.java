package com.bifos.assistant.followup.application.port;

import java.util.Optional;

/**
 * 예약 작업에 사용자가 저장해 둔 시작 글을 읽는 포트다. 구현은 {@code task} 다. {@code followup} 은 예약 작업을 모르므로 할 일을 만든 실행만 넘긴다
 * (docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」).
 */
public interface ScheduledStartTexts {

    /** 그 실행이 도는 예약 발화의 루트이고 그 작업에 풀 수 있는 시작 글이 있으면 그 글이다. */
    Optional<String> ofExecution(Long executionId);
}
