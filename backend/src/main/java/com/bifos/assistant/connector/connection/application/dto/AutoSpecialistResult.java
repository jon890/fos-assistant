package com.bifos.assistant.connector.connection.application.dto;

/**
 * 연결을 마친 뒤 전문 에이전트를 저절로 만들어 붙인 결과다(docs/features/connectors/connector/README.md 의 「연결 뒤 전문 에이전트에 붙이기」).
 *
 * @param agentCode 만든 에이전트의 번호. {@code ATTACHED} 가 아니면 null
 * @param agentName 만든 에이전트의 이름. {@code ATTACHED} 가 아니면 null
 * @param reason 건너뛰거나 실패한 까닭. 건너뛰면 {@code NOT_READY} 나 {@code ALREADY_BOUND}, 실패하면 오류 코드 이름이다. {@code ATTACHED}
 * 면 null
 */
public record AutoSpecialistResult(Status status, String agentCode, String agentName, String reason) {


    /** 건너뛴 까닭이다. 연결이 준비되지 않았다. */
    public static final String NOT_READY = "NOT_READY";
    /** 건너뛴 까닭이다. 그 연결이 이미 어느 에이전트에 붙었다. 기본 비서에만 붙은 배포 전 연결도 여기다. */
    public static final String ALREADY_BOUND = "ALREADY_BOUND";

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
