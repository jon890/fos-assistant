package com.bifos.assistant.connector.connection.application.dto;

/**
 * 연결을 마친 뒤 그 서비스를 쓸 에이전트에 저절로 붙인 결과다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 * 보통은 기본 비서이고, 독립 기능 플러그인이면 그 기능의 에이전트다.
 *
 * @param agentCode 붙인 에이전트의 번호. {@code ATTACHED} 가 아니면 null
 * @param agentName 붙인 에이전트의 이름. {@code ATTACHED} 가 아니면 null
 * @param reason 건너뛰거나 실패한 까닭. 건너뛰면 이 record 의 상수, 실패하면 오류 코드 이름이다. {@code ATTACHED} 면 null
 */
public record AutoSpecialistResult(Status status, String agentCode, String agentName, String reason) {


    /** 건너뛴 까닭이다. 연결이 준비되지 않았다. */
    public static final String NOT_READY = "NOT_READY";
    /** 건너뛴 까닭이다. 붙일 에이전트에 이미 붙었거나, 하나에만 붙는 연결이 다른 에이전트에 붙어 있다. */
    public static final String ALREADY_BOUND = "ALREADY_BOUND";
    /** 건너뛴 까닭이다. 사용자가 직접 떼어 붙은 곳이 없다. 다시 붙이는 것도 사용자가 한다. */
    public static final String DETACHED_BY_OWNER = "DETACHED_BY_OWNER";

    public enum Status {
        ATTACHED,
        SKIPPED,
        FAILED
    }


    public static AutoSpecialistResult attached(String agentCode, String agentName) {
        return new AutoSpecialistResult(Status.ATTACHED, agentCode, agentName, null);
    }


    public static AutoSpecialistResult skipped(String reason) {
        return new AutoSpecialistResult(Status.SKIPPED, null, null, reason);
    }


    public static AutoSpecialistResult failed(String reason) {
        return new AutoSpecialistResult(Status.FAILED, null, null, reason);
    }
}
