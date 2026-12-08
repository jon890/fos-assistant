package com.bifos.assistant.task.application.port;

import java.time.Instant;
import java.util.Optional;

/**
 * 평가 시나리오가 한 예약 작업의 셸 사용 알림에만 넣는 시각이다(docs/features/admin/scenario-checks/design.md 의 "사람 없는 실행의 셸 알림과 조용한 시간").
 *
 * <p>품질 모듈이 구현한다. 시나리오가 지금 단계에 등록한 평가 작업 번호에만 값을 돌려주고 그 밖에는 비어 있어, 일반 사용자의 알림과 다른 작업의 알림은 실제
 * 시각을 쓴다. 이 값은 알림의 보낼 시각을 정할 때만 쓰고 발화 기록, 하루 실행 횟수, 실행 기록의 시각은 바꾸지 않는다.
 */
public interface EvaluationNoticeClock {

    /** 그 작업의 셸 사용 알림이 지금으로 볼 시각이다. 등록하지 않은 작업이면 비어 있다. */
    Optional<Instant> noticeNow(Long taskId);
}
