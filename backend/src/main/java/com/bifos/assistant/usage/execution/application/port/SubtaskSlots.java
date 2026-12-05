package com.bifos.assistant.usage.execution.application.port;

/**
 * 한 사용자의 하위 작업 4자리가 찼는지 답한다. 위 패키지인 orchestration 이 구현한다(docs/features/agent/multi-task-card/design.md 의
 * 「차례 정하기」).
 *
 * <p>하위 작업 안에서 다시 맡긴 실행(손자)의 한도 판정이 사용자 잠금 안에서 묻는다. 차례 정하기도 같은 잠금 안에서 세므로 둘이 겹쳐 자리를 넘기지
 * 않는다.
 */
public interface SubtaskSlots {

    /**
     * 그 하위 작업 안에 실행 하나를 더하면 4자리를 넘는다. 하위 작업에 딸린 도는 실행과 시작하는 중인 하위 작업의 합이 4자리 이상이면 참이다. 그 하위 작업이
     * 시작하는 중이고 아래 도는 실행이 없으면 그 실행은 하위 작업이 쥔 자리를 쓰므로 거짓이다(손자 이어 가기,
     * docs/features/agent/delegated-ask/design.md 의 「손자의 질문」).
     */
    boolean full(Long userId, Long subtaskId);
}
