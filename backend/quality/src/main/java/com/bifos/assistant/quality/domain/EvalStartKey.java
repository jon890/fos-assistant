package com.bifos.assistant.quality.domain;

import java.util.UUID;

/** 요청의 관리자가 정해진 뒤 붙이는 시작 식별자다. 본문에서 사용자나 그룹을 받지 않는다. */
public record EvalStartKey(Long groupId, Long adminId, UUID requestId, String fingerprint) {

    public EvalStartReceipt received(Long runId) {
        return new EvalStartReceipt(groupId, adminId, requestId, fingerprint, runId);
    }
}
