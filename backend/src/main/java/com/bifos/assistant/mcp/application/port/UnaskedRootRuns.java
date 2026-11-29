package com.bifos.assistant.mcp.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 기억 바로 저장 판정의 조건 5(그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행이 없다)에서 예약 작업 turn 을 빼고 묻는 port 다
 * (single-chat-ui 스펙 DECISION52, 설계 DECISION26).
 *
 * <p>예약 발화의 실행은 {@code task_run} 이 갖고 {@code task} 는 {@code mcp} 보다 위층이라, {@code task} 가 이 port 를 구현한다. 구현이
 * 없으면 부르는 쪽은 예약 turn 도 센다. 아침 브리핑 루트는 부르는 쪽이 살펴보기 줄로 따로 뺀다.
 */
public interface UnaskedRootRuns {

    /** 그 루트 실행 번호들 가운데 예약 발화의 실행인 것이다. */
    Set<Long> scheduledAmong(Collection<Long> rootIds);
}
