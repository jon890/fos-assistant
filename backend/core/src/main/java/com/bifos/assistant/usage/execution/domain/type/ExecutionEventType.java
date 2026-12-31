package com.bifos.assistant.usage.execution.domain.type;

/**
 * 실행 하나가 도는 동안 일어난 일을 우리 이름으로 적은 것이다.
 *
 * <p>Hermes 의 원래 사건 이름을 화면이 읽지 않게 하려고 둔 값이다. 근거는 ADR-013 에 있다.
 */
public enum ExecutionEventType {
    RUN_STARTED,
    RUN_COMPLETED,
    RUN_CANCELLED,
    RUN_FAILED,
    TOOL_STARTED,
    TOOL_COMPLETED,
    SUBAGENT_STARTED,
    SUBAGENT_COMPLETED,
    /**
     * 앞 provider 가 막혀 이 실행이 다음 모델로 다시 시도된 것이다.
     *
     * <p>{@code detail} 에 넘어간 곳의 provider 와 모델을 적는다. 막힌 쪽의 오류 글은 적지 않는다.
     * 상류가 보낸 문장이라 무엇이 들어올지 모른다.
     */
    PROVIDER_SWITCHED,
    /**
     * 답 중 보낸 글을 판단한 결과다. 판단 실행 줄에 하나 적는다. {@code detail} 은 판단한 대기 글 번호, 모델이 낸 값, 실제로 한 것, 실패 사유, 걸린 시간의
     * JSON 이고 사용자 글을 넣지 않는다(mid-turn-message 설계 「판단 기록」).
     */
    INTENT_JUDGED,
    /**
     * profile 플러그인이 보낸 성공한 모델 왕복 하나다(docs/features/admin/response-time-trends/design.md).
     *
     * <p>실행 중에 늦게 도착할 수 있어 실시간 사건과 겹치지 않는 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리의 사건 목록에는 넣지 않는다.
     * 실행 트리는 관리자에게만 {@code modelCalls} 로 따로 싣는다.
     */
    MODEL_CALL,
    /** 같은 session 과 턴의 모델 왕복이 끝났다는 표식이다. 그 턴의 고유 응답 수를 함께 적는다. */
    MODEL_TURN_END,
    /**
     * 그 실행이 넘긴 로그인에서 서버가 로그인 상태 유지를 켠 사이트 하나다(docs/features/browser/login-keep/design.md 「켠 사실의 기록」).
     * {@code detail} 은 {@code {"site":"<등록 도메인>"}} 이고 사용자 값을 넣지 않는다.
     *
     * <p>실행 중에 적을 수 있어 모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    LOGIN_KEPT,
    /**
     * 그 실행이 런타임에 실제로 보낸 지침 전체의 지문과 절별 글자 수다. {@code detail} 은 지문, 글자 수, 코드가 정한 절 이름의 JSON 이고 지침 본문을 넣지
     * 않는다. {@code detail} 길이를 넘으면 여러 줄로 나눈다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    INSTRUCTIONS_SENT,
    /**
     * 질문 없이 앞 실행을 이어 연 실행이다. 맡긴 일의 결과를 전하던 답에서 로그인 카드를 마친 뒤 이어 간 실행이 그렇다. {@code detail} 은 앞 실행 번호다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    CONTINUED_FROM,
    /**
     * 사용자가 카드에서 일을 그만둔 뒤 마무리 답을 쓰는 실행이다. {@code detail} 은 그 카드를 띄운 실행 번호다. 일을 이어 가는 것이 아니라서 {@link #CONTINUED_FROM} 과
     * 나눈다. 시작한 할 일을 끝낼 권한이 없다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    STOPPED_FROM,
    /**
     * 앞 turn 에 들어가지 못하고 넘어와 이 실행을 함께 연 사용자 말풍선 하나다. {@code detail} 은 그 메시지 번호다. 질문으로 이은 말풍선은
     * {@code question_message_id} 가 가지므로 적지 않는다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    CARRIED_MESSAGE,
    /**
     * 연결 준비를 기다리던 일을 안내받은 실행이다. 이 답을 늦게 멈추려 한 글이면 기다리던 일도 그만둔 것으로 본다. {@code detail} 은 비어 있다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    WAITING_TOLD,
    /**
     * 이 답이 도는 동안 사용자가 답은 두고 맡긴 일 하나만 그만둔 글이다. {@code detail} 은 그 메시지 번호다. 답을 멈춘 글과 말풍선 상태가 같아 따로 적는다.
     *
     * <p>모델 왕복 줄처럼 음수 {@code sequence} 를 쓴다. 작업 과정과 실행 트리 응답에는 넣지 않는다.
     */
    WORK_STOPPED,
    /** 답을 저장할 때 확정할 일반 할 일이다. 음수 순번을 쓰고 작업 과정과 실행 트리에는 내지 않는다. */
    FOLLOW_UP_FINISH;


    /** 도구 호출 사건인가. 도구 이름을 채울 사건을 고를 때 쓴다. */
    public boolean isTool() {
        return this == TOOL_STARTED || this == TOOL_COMPLETED;
    }


    /** 하위 에이전트 사건인가. 하위 에이전트 이름을 채울 사건을 고를 때 쓴다. */
    public boolean isSubagent() {
        return this == SUBAGENT_STARTED || this == SUBAGENT_COMPLETED;
    }
}
