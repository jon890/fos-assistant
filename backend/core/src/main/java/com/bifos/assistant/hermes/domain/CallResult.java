package com.bifos.assistant.hermes.domain;

import tools.jackson.databind.JsonNode;

/**
 * 커넥터 도구를 한 번 부른 결과다. 성공 결과와 공통 어휘 가운데 하나만 있다.
 *
 * @param result 도구가 돌려준 JSON. 실패하면 null
 * @param error 실패한 까닭. 성공하면 null
 * @param detail 승인한 실행이 실패했을 때 커넥터가 선언한 오류 코드와 복구 계약(ADR-092). 없으면 null
 * @param readOnly 승인한 실행이 부르기 직전에 받은 그 도구의 {@code readOnlyHint} 가 참인가(ADR-20261101 /
 * plugin-without-assistant-json). 대시보드가 그 칸을 내지 않았거나 실행 경로가 아니면 null
 */
public record CallResult(JsonNode result, ConnectorCallError error, ConnectorErrorDetail detail, Boolean readOnly) {

    public CallResult(JsonNode result, ConnectorCallError error, ConnectorErrorDetail detail) {
        this(result, error, detail, null);
    }


    public static CallResult success(JsonNode result) {
        return new CallResult(result, null, null);
    }


    public static CallResult failure(ConnectorCallError error) {
        return new CallResult(null, error, null);
    }


    public static CallResult failure(ConnectorCallError error, ConnectorErrorDetail detail) {
        return new CallResult(null, error, detail);
    }


    /** 같은 결과에 읽기 표시를 더한다. */
    public CallResult withReadOnly(Boolean marked) {
        return new CallResult(result, error, detail, marked);
    }


    public boolean ok() {
        return error == null;
    }


    /**
     * 오류는 아니지만 연결 칸, 로그인, 보안문자처럼 사람이 할 일에서 멈춰 끝나지 않은 결과인가(ADR-20261111 / connector-handoff). fos-ctx 의 도구
     * 기록이 보내는 {@code handed_off} 와 같은 기준이다.
     */
    public boolean handedOff() {
        return result != null && result.isObject()
            && ("HUMAN_ACTION_REQUIRED".equals(result.path("status").asString("")) || result.path("handoff").isObject());
    }
}
