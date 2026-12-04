package com.bifos.assistant.usage.execution.application.port;

/**
 * 한 사용자의 하위 작업 4자리가 찼는지 답한다. 위 패키지인 orchestration 이 구현한다(docs/features/agent/multi-task-card/design.md 의
 * 「차례 정하기」).
 *
 * <p>하위 작업 안에서 다시 맡긴 실행(손자)의 한도 판정이 사용자 잠금 안에서 묻는다. 차례 정하기도 같은 잠금 안에서 세므로 둘이 겹쳐 자리를 넘기지
 * 않는다.
 */
public interface SubtaskSlots {

    /** 하위 작업에 딸린 도는 실행과 시작하는 중인 하위 작업의 합이 4자리 이상이다. */
    boolean full(Long userId);
}
