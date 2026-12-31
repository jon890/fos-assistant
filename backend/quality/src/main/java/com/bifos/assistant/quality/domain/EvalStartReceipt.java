package com.bifos.assistant.quality.domain;

import java.util.UUID;

/** 관리자가 보낸 평가 시작 번호와 접수한 실행의 관계다. 실행과 같은 평가 DB 에 보관한다. */
public record EvalStartReceipt(Long groupId, Long adminId, UUID requestId, String fingerprint, Long runId) {

    /** 같은 번호를 다른 시작 요청에 쓰면 새로 실행하지 않는다. */
    public boolean matches(String expected) {
        return fingerprint.equals(expected);
    }
}
