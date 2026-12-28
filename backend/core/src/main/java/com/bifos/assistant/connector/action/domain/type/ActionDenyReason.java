package com.bifos.assistant.connector.action.domain.type;

/**
 * 커넥터 도구 호출을 거절한 까닭이다(ADR-049). DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다.
 *
 * <p>어느 조건을 어떤 순서로 보는지는 {@code ToolPolicyDecision.decide} 가 갖는다.
 */
public enum ActionDenyReason {
    /** 카탈로그를 읽지 못했거나 카탈로그에 그 커넥터가 없어 정책을 알 수 없다 */
    POLICY_UNAVAILABLE,
    /** 연결이나 그 바인딩이 {@code READY} 가 아니다 */
    NOT_READY,
    /** 그 커넥터의 MCP 서버가 낸 도구가 아니거나, 도구를 선언하는 manifest 에 그 도구의 선언이 없다 */
    UNDECLARED,
    /**
     * 위험도가 {@code FINANCIAL} 이나 {@code PURCHASE} 다. 돈이 나가는 도구라 직접 호출로는 열지 않는다. {@code DESTRUCTIVE} 는 이 까닭으로
     * 거절하지 않고 일반 쓰기처럼 승인 카드 없이 실행한다
     */
    RISK_NOT_OPEN,
    /** 사람이 연 대화에서만 부르라고 선언한 도구를 사람이 없는 실행(먼저 살펴보기, 예약 작업)이 불렀다 */
    ATTENDED_ONLY,
    /** 인자 글이 승인 줄에 원문으로 둘 수 있는 상한({@code ToolPolicyDecision.MAX_ARGS_BYTES})을 넘는다 */
    ARGS_TOO_LARGE,
    /** 플러그인이 {@code formula_free} 로 가리킨 인자에 {@code =} 로 시작하는 글이 있거나 그 인자를 읽지 못했다 */
    FORMULA_REFUSED,
    /**
     * 사람이 시작하지 않아 바깥 서비스를 보기만 하는 실행(먼저 살펴보기, 예약 작업과 그것이 맡긴 실행)인데 위험도가 {@code READ} 가 아니다. 또는 먼저 살펴보기 트리 안의
     * 호출인데 승인 방식이 {@code none} 이 아니다(ADR-080)
     */
    READ_ONLY_RUN
}
